import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.github.maplesukid.tts.local"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

/**
 * sherpa-onnx.aar（v2.0.3）自带 libonnxruntime.so（例如 VERS_1.28.2），而 Maven Central 最新同代版本为
 * onnxruntime-android:1.28.0（VERS_1.28.0，仅 patch 号相差 2，属同一 1.28.x ABI 分支）。
 *
 * 构建期任务完成三件事：
 * 1. 剔除上游 onnxruntime-android AAR 中重复的 libonnxruntime.so，完全复用 sherpa-onnx.aar 中的一份；
 * 2. 强制校验两者的 major.minor 必须严格一致（禁止跨次版本混拼，如 1.20.x 硬配 1.28.x 直接报错）；
 * 3. 在确认同代且所有 ORT 导入符号在 sherpa-onnx 导出表中均存在后，按 ELF32/ELF64 .gnu.version_r 规范
 *    将 libonnxruntime4j_jni.so 的 patch 版本标签与 SysV vna_hash 对齐为 sherpa-onnx 实际导出的 VERS_1.x.y。
 */
val ortUpstream: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

val sherpaAarFile = file("libs/sherpa-onnx.aar")
val compatOrtAar = layout.buildDirectory.file("generated/ort-compat/onnxruntime-java-compat.aar")

fun elfSysVHash(bytes: ByteArray): Int {
    var h = 0L
    for (b in bytes) {
        h = (h shl 4) + (b.toInt() and 0xFF)
        val g = h and 0xF0000000L
        if (g != 0L) h = h xor (g ushr 24)
        h = h and g.inv() and 0xFFFFFFFFL
    }
    return h.toInt()
}

fun parseMajorMinor(verTag: String): Pair<Int, Int>? {
    val m = Regex("^VERS_(\\d+)\\.(\\d+)\\.\\d+$").matchEntire(verTag) ?: return null
    return m.groupValues[1].toInt() to m.groupValues[2].toInt()
}

fun readElfExportedSymbols(data: ByteArray): Set<String> {
    if (data.size < 64 || data[0] != 0x7F.toByte() || data[1] != 'E'.code.toByte() ||
        data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte()
    ) return emptySet()
    val is64 = when (data[4].toInt()) {
        1 -> false
        2 -> true
        else -> return emptySet()
    }
    if (data[5].toInt() != 1) return emptySet()
    val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val shOff = if (is64) buf.getLong(40).toInt() else buf.getInt(32)
    val shEntSize = (if (is64) buf.getShort(58) else buf.getShort(46)).toInt() and 0xFFFF
    val shNum = (if (is64) buf.getShort(60) else buf.getShort(48)).toInt() and 0xFFFF
    fun secType(i: Int): Int = buf.getInt(shOff + i * shEntSize + 4)
    fun secOffset(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 24).toInt() else buf.getInt(shOff + i * shEntSize + 16)
    fun secSize(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 32).toInt() else buf.getInt(shOff + i * shEntSize + 20)
    fun secLink(i: Int): Int = buf.getInt(shOff + i * shEntSize + if (is64) 40 else 24)
    fun secEntSize(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 56).toInt() else buf.getInt(shOff + i * shEntSize + 36)
    fun readCString(offset: Int): String {
        var end = offset
        while (end < data.size && data[end] != 0.toByte()) end++
        return String(data, offset, end - offset, Charsets.US_ASCII)
    }
    val out = HashSet<String>(64)
    for (i in 0 until shNum) {
        if (secType(i) != 11) continue // SHT_DYNSYM
        val dynstrOff = secOffset(secLink(i))
        val symOff = secOffset(i)
        val symEnt = secEntSize(i).coerceAtLeast(1)
        val count = secSize(i) / symEnt
        for (s in 0 until count) {
            val p = symOff + s * symEnt
            val stName = buf.getInt(p)
            val stShndx = (if (is64) buf.getShort(p + 6) else buf.getShort(p + 14)).toInt() and 0xFFFF
            if (stShndx != 0 && stName != 0) {
                val name = readCString(dynstrOff + stName)
                if (name.startsWith("Ort")) out.add(name)
            }
        }
    }
    return out
}

fun readElfImportedOrtSymbols(data: ByteArray): Set<String> {
    if (data.size < 64 || data[0] != 0x7F.toByte() || data[1] != 'E'.code.toByte() ||
        data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte()
    ) return emptySet()
    val is64 = when (data[4].toInt()) {
        1 -> false
        2 -> true
        else -> return emptySet()
    }
    if (data[5].toInt() != 1) return emptySet()
    val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val shOff = if (is64) buf.getLong(40).toInt() else buf.getInt(32)
    val shEntSize = (if (is64) buf.getShort(58) else buf.getShort(46)).toInt() and 0xFFFF
    val shNum = (if (is64) buf.getShort(60) else buf.getShort(48)).toInt() and 0xFFFF
    fun secType(i: Int): Int = buf.getInt(shOff + i * shEntSize + 4)
    fun secOffset(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 24).toInt() else buf.getInt(shOff + i * shEntSize + 16)
    fun secSize(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 32).toInt() else buf.getInt(shOff + i * shEntSize + 20)
    fun secLink(i: Int): Int = buf.getInt(shOff + i * shEntSize + if (is64) 40 else 24)
    fun secEntSize(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 56).toInt() else buf.getInt(shOff + i * shEntSize + 36)
    fun readCString(offset: Int): String {
        var end = offset
        while (end < data.size && data[end] != 0.toByte()) end++
        return String(data, offset, end - offset, Charsets.US_ASCII)
    }
    val out = HashSet<String>(16)
    for (i in 0 until shNum) {
        if (secType(i) != 11) continue // SHT_DYNSYM
        val dynstrOff = secOffset(secLink(i))
        val symOff = secOffset(i)
        val symEnt = secEntSize(i).coerceAtLeast(1)
        val count = secSize(i) / symEnt
        for (s in 0 until count) {
            val p = symOff + s * symEnt
            val stName = buf.getInt(p)
            val stShndx = (if (is64) buf.getShort(p + 6) else buf.getShort(p + 14)).toInt() and 0xFFFF
            if (stShndx == 0 && stName != 0) {
                val name = readCString(dynstrOff + stName)
                if (name.startsWith("Ort")) out.add(name)
            }
        }
    }
    return out
}

fun detectSherpaOrtInfo(aar: File): Pair<String, Set<String>> {
    if (!aar.isFile) return "VERS_1.28.2" to emptySet()
    val regex = Regex("VERS_\\d+\\.\\d+\\.\\d+")
    ZipFile(aar).use { zip ->
        val entry = zip.getEntry("jni/arm64-v8a/libonnxruntime.so")
            ?: zip.entries().asSequence().firstOrNull { it.name.endsWith("/libonnxruntime.so") }
            ?: return "VERS_1.28.2" to emptySet()
        val raw = zip.getInputStream(entry).use { it.readBytes() }
        val text = String(raw, Charsets.ISO_8859_1)
        val ver = regex.find(text)?.value ?: "VERS_1.28.2"
        return ver to readElfExportedSymbols(raw)
    }
}

fun patchOrtJniElfVersion(data: ByteArray, targetVer: String, sherpaExports: Set<String>, entryName: String): ByteArray {
    if (data.size < 64 || data[0] != 0x7F.toByte() || data[1] != 'E'.code.toByte() ||
        data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte()
    ) return data
    val is64 = when (data[4].toInt()) {
        1 -> false
        2 -> true
        else -> return data
    }
    if (data[5].toInt() != 1) return data // little-endian only

    // 校验所有导入的 Ort* 符号都存在于 sherpa-onnx.aar 导出的 libonnxruntime.so 中
    if (sherpaExports.isNotEmpty() && entryName.contains("arm64-v8a")) {
        val needed = readElfImportedOrtSymbols(data)
        val missing = needed - sherpaExports
        if (missing.isNotEmpty()) {
            error("ORT JNI ($entryName) 依赖的符号在 sherpa-onnx libonnxruntime.so 中缺失：$missing")
        }
    }

    val targetMM = parseMajorMinor(targetVer)
        ?: error("无法解析目标 ORT 版本标签：$targetVer")

    val out = data.copyOf()
    val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)

    val shOff = if (is64) buf.getLong(40).toInt() else buf.getInt(32)
    val shEntSize = (if (is64) buf.getShort(58) else buf.getShort(46)).toInt() and 0xFFFF
    val shNum = (if (is64) buf.getShort(60) else buf.getShort(48)).toInt() and 0xFFFF

    fun secType(i: Int): Int = buf.getInt(shOff + i * shEntSize + 4)
    fun secOffset(i: Int): Int = if (is64) buf.getLong(shOff + i * shEntSize + 24).toInt() else buf.getInt(shOff + i * shEntSize + 16)
    fun secLink(i: Int): Int = buf.getInt(shOff + i * shEntSize + if (is64) 40 else 24)
    fun secInfo(i: Int): Int = buf.getInt(shOff + i * shEntSize + if (is64) 44 else 28)

    fun readCString(offset: Int): Pair<String, Int> {
        var end = offset
        while (end < out.size && out[end] != 0.toByte()) end++
        return String(out, offset, end - offset, Charsets.US_ASCII) to (end - offset)
    }

    val targetBytes = targetVer.toByteArray(Charsets.US_ASCII)
    val targetHash = elfSysVHash(targetBytes)
    var matchedEntries = 0

    for (i in 0 until shNum) {
        if (secType(i) != 0x6ffffffe) continue // SHT_GNU_verneed
        val dynstrOff = secOffset(secLink(i))
        val verneedCount = secInfo(i)
        var pos = secOffset(i)
        repeat(verneedCount) {
            val vnCnt = buf.getShort(pos + 2).toInt() and 0xFFFF
            val vnFile = buf.getInt(pos + 4)
            val vnAux = buf.getInt(pos + 8)
            val vnNext = buf.getInt(pos + 12)
            val (fileName, _) = readCString(dynstrOff + vnFile)
            if (fileName == "libonnxruntime.so") {
                var aPos = pos + vnAux
                repeat(vnCnt) {
                    val vnaName = buf.getInt(aPos + 8)
                    val vnaNext = buf.getInt(aPos + 12)
                    val strPos = dynstrOff + vnaName
                    val (curVer, curLen) = readCString(strPos)
                    val curMM = parseMajorMinor(curVer)
                    if (curMM != null) {
                        // 门禁：严禁跨 major.minor 强拼（例如 1.20.x 硬配 1.28.x 会引发底层 Native Crash）
                        if (curMM != targetMM) {
                            error(
                                "禁止跨次版本混用 ONNX Runtime：$entryName 需要 $curVer，" +
                                    "但 sherpa-onnx.aar 内置 $targetVer。请升级 ortUpstream 到同代 ${targetMM.first}.${targetMM.second}.x！"
                            )
                        }
                        if (targetBytes.size > curLen) {
                            error("ORT 版本串长度超限：$curVer ($curLen) -> $targetVer (${targetBytes.size})")
                        }
                        if (curVer != targetVer) {
                            System.arraycopy(targetBytes, 0, out, strPos, targetBytes.size)
                            for (k in targetBytes.size until curLen) out[strPos + k] = 0
                            buf.putInt(aPos, targetHash)
                        }
                        matchedEntries++
                    }
                    aPos += vnaNext
                }
            }
            if (vnNext == 0) return@repeat
            pos += vnNext
        }
    }
    if (matchedEntries == 0) {
        error("未在 $entryName 中找到 libonnxruntime.so 的 VERS_x.y.z 版本需求节")
    }
    return out
}

val prepareOrtCompatAar by tasks.registering {
    inputs.files(ortUpstream)
    if (sherpaAarFile.isFile) inputs.file(sherpaAarFile)
    outputs.file(compatOrtAar)
    doLast {
        val upstreamAar = ortUpstream.singleFile
        val (targetVer, sherpaExports) = detectSherpaOrtInfo(sherpaAarFile)
        val outFile = compatOrtAar.get().asFile
        outFile.parentFile.mkdirs()
        ZipFile(upstreamAar).use { zin ->
            ZipOutputStream(outFile.outputStream().buffered()).use { zout ->
                val entries = zin.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    // 剔除重复的 libonnxruntime.so，完全复用 sherpa-onnx.aar 内的版本
                    if (e.name.startsWith("jni/") && e.name.endsWith("/libonnxruntime.so")) continue
                    val nextEntry = ZipEntry(e.name)
                    zout.putNextEntry(nextEntry)
                    if (!e.isDirectory) {
                        val bytes = zin.getInputStream(e).use { it.readBytes() }
                        val finalBytes = if (e.name.startsWith("jni/") && e.name.endsWith("/libonnxruntime4j_jni.so")) {
                            patchOrtJniElfVersion(bytes, targetVer, sherpaExports, e.name)
                        } else {
                            bytes
                        }
                        zout.write(finalBytes)
                    }
                    zout.closeEntry()
                }
            }
        }
        logger.lifecycle("Prepared ORT compat AAR (${outFile.name}) aligned to $targetVer (same-minor verified)")
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx.aar"))
    ortUpstream("com.microsoft.onnxruntime:onnxruntime-android:1.28.0")
    implementation(files(compatOrtAar) { builtBy(prepareOrtCompatAar) })
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlin.result)
    testImplementation(libs.junit)
}
