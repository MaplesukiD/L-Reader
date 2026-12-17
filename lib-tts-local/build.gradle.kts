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
 * sherpa-onnx.aar 自带 libonnxruntime.so（例如 VERS_1.28.2），而 Maven Central 无 1.28.2 版本，
 * 直接混用 onnxruntime-android:1.20.0 会导致 libonnxruntime4j_jni.so 的 ELF 符号版本标签（VERS_1.20.0）
 * 与 libonnxruntime.so（VERS_1.28.2）不匹配而在运行时抛出 UnsatisfiedLinkError: cannot locate symbol "OrtGetApiBase"。
 *
 * 这里通过构建期任务把上游 onnxruntime-android AAR 中重复的 libonnxruntime.so 剔除（完全复用 sherpa-onnx.aar
 * 中的那一份），并按 ELF32/ELF64 .gnu.version_r 规范把 libonnxruntime4j_jni.so 的依赖版本串与 SysV vna_hash
 * 对齐为 sherpa-onnx.aar 实际导出的 VERS_1.x.y（ORT C API GetApi(version) 向下完全兼容）。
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

fun detectSherpaOrtVersionTag(aar: File): String {
    if (!aar.isFile) return "VERS_1.28.2"
    val regex = Regex("VERS_1\\.\\d+\\.\\d+")
    ZipFile(aar).use { zip ->
        val entry = zip.getEntry("jni/arm64-v8a/libonnxruntime.so")
            ?: zip.entries().asSequence().firstOrNull { it.name.endsWith("/libonnxruntime.so") }
            ?: return "VERS_1.28.2"
        val raw = zip.getInputStream(entry).use { it.readBytes() }
        val text = String(raw, Charsets.ISO_8859_1)
        return regex.find(text)?.value ?: "VERS_1.28.2"
    }
}

fun patchOrtJniElfVersion(data: ByteArray, targetVer: String): ByteArray {
    if (data.size < 64 || data[0] != 0x7F.toByte() || data[1] != 'E'.code.toByte() ||
        data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte()
    ) return data
    val is64 = when (data[4].toInt()) {
        1 -> false
        2 -> true
        else -> return data
    }
    if (data[5].toInt() != 1) return data // little-endian only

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
                    if (curVer.startsWith("VERS_1.") && targetBytes.size <= curLen) {
                        System.arraycopy(targetBytes, 0, out, strPos, targetBytes.size)
                        for (k in targetBytes.size until curLen) out[strPos + k] = 0
                        buf.putInt(aPos, targetHash)
                    }
                    aPos += vnaNext
                }
            }
            if (vnNext == 0) return@repeat
            pos += vnNext
        }
    }
    return out
}

val prepareOrtCompatAar by tasks.registering {
    inputs.files(ortUpstream)
    if (sherpaAarFile.isFile) inputs.file(sherpaAarFile)
    outputs.file(compatOrtAar)
    doLast {
        val upstreamAar = ortUpstream.singleFile
        val targetVer = detectSherpaOrtVersionTag(sherpaAarFile)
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
                            patchOrtJniElfVersion(bytes, targetVer)
                        } else {
                            bytes
                        }
                        zout.write(finalBytes)
                    }
                    zout.closeEntry()
                }
            }
        }
        logger.lifecycle("Prepared ORT compat AAR (${outFile.name}) aligned to $targetVer")
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx.aar"))
    ortUpstream("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation(files(compatOrtAar) { builtBy(prepareOrtCompatAar) })
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlin.result)
    testImplementation(libs.junit)
}
