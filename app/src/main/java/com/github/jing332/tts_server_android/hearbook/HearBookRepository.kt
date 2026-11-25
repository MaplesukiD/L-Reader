package com.github.jing332.tts_server_android.hearbook

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.Charset
import java.security.MessageDigest

/** 章节元信息：列表页只读它，不解析正文 */
@Serializable
data class ChapterMeta(
    val index: Int,
    val title: String,
    val chars: Int,
    val groupCount: Int,
)

/** 一组音频的元信息：句区间 + 字数 + 时长 */
@Serializable
data class GroupMeta(
    val g: Int,
    val s0: Int,
    val s1: Int,
    val chars: Int,
    val durMs: Int,
)

@Serializable
data class BookMeta(
    val id: String,
    val name: String,
    val ttsId: Long = 0L,
    /** 每组字数（首组之外） */
    val groupSize: Int = 400,
    /** 首组字数：小一点，保证 1~2 秒内能起播 */
    val firstGroupSize: Int = 120,
    val parserV: Int = TxtParser.PARSER_VERSION,
    val chapters: List<ChapterMeta> = emptyList(),
)

/**
 * 听书存储层：纯文件，不碰原有 Room。
 *
 * books/{id}/book.json          书 + 目录（含每章组数）
 * books/{id}/ch_{i}.txt         第 i 章正文（首行标题）
 * books/{id}/a{i}/groups.json   已生成的组（句区间/字数/时长），增量落盘
 * books/{id}/a{i}/{g}.wav       第 g 组音频
 * books/{id}/a{i}/_sig          完成标记 + 签名（引擎/组大小/解析版本）
 *
 * 签名不一致 -> 该章音频作废重生成，避免换引擎后串音色。
 */
class HearBookRepository(context: Context) {

    companion object {
        /** book.json 元数据缓存：bookId -> (lastModified, meta) */
        private val bookCache = HashMap<String, Pair<Long, BookMeta>>()

        /** 音频目录变动计数，界面用它判断要不要重新扫描 */
        @Volatile
        var audioGeneration: Int = 0
            private set

        fun bumpAudioGeneration() {
            audioGeneration++
        }

        fun md5(s: String): String = MessageDigest.getInstance("MD5")
            .digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

        /** 章节音频签名：引擎/组大小/解析版本/音色 任一变化都会让旧音频作废 */
        fun signature(ttsId: Long, firstSize: Int, restSize: Int, voiceKey: String): String =
            "$ttsId|${firstSize}_${restSize}|${TxtParser.PARSER_VERSION}|$voiceKey"
    }

    private val ctx = context.applicationContext
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // ---------------- 目录 ----------------

    private fun root(): File = File(ctx.filesDir, "hearbook").apply { mkdirs() }

    fun bookDir(bookId: String): File = File(root(), bookId)

    /** 自定义封面（用户从相册选的） */
    fun coverFile(bookId: String): File = File(bookDir(bookId), "cover.jpg")

    fun audioDir(bookId: String, chapter: Int): File = File(bookDir(bookId), "a$chapter")

    /** 所有书音频占用的总字节数（设置页显示用） */
    fun totalAudioBytes(): Long {
        var sum = 0L
        runCatching {
            root().listFiles()?.forEach { b ->
                b.listFiles()?.forEach { d ->
                    if (d.isDirectory && d.name.startsWith("a")) {
                        d.listFiles()?.forEach { f -> sum += f.length() }
                    }
                }
            }
        }
        return sum
    }

    /** 清掉所有书的所有音频（不动书和阅读进度） */
    fun clearAllAudio() {
        bumpAudioGeneration()
        runCatching {
            root().listFiles()?.forEach { b ->
                b.listFiles()?.forEach { d ->
                    if (d.isDirectory && d.name.startsWith("a")) d.deleteRecursively()
                    if (d.isFile && (d.name == "_done" || d.name == "_sig")) d.delete()
                }
            }
        }
    }

    fun groupFile(bookId: String, chapter: Int, group: Int): File =
        File(audioDir(bookId, chapter), "$group.wav")

    /** 目录里现存音频是按哪个签名生成的 */
    private fun audioSigPath(bookId: String, chapter: Int): File =
        File(audioDir(bookId, chapter), "_sig")

    /** 完成标记（内容是签名） */
    private fun donePath(bookId: String, chapter: Int): File =
        File(audioDir(bookId, chapter), "_done")

    private fun groupsPath(bookId: String, chapter: Int): File =
        File(audioDir(bookId, chapter), "groups.json")

    private fun metaPath(bookId: String): File = File(bookDir(bookId), "book.json")

    private fun chapterPath(bookId: String, index: Int): File = File(bookDir(bookId), "ch_$index.txt")

    // ---------------- 书 ----------------

    fun books(): List<BookMeta> {
        val dirs = root().listFiles() ?: return emptyList()
        val alive = dirs.filter { it.isDirectory }.map { it.name }.toSet()
        // 已删除的书从缓存里清掉，避免内存里越攒越多
        bookCache.keys.retainAll(alive)
        return dirs.filter { it.isDirectory }
            .mapNotNull { readMetaCached(it.name) }
            .sortedByDescending { File(bookDir(it.id), "book.json").lastModified() }
    }

    /** 带 mtime 校验的元数据缓存：book.json 没变就不重复读盘 + 反序列化 */
    private fun readMetaCached(bookId: String): BookMeta? {
        val f = metaPath(bookId)
        if (!f.exists()) return null
        val mtime = f.lastModified()
        val hit = bookCache[bookId]
        if (hit != null && hit.first == mtime) return hit.second
        return runCatching { json.decodeFromString<BookMeta>(f.readText()) }
            .getOrNull()
            ?.also { bookCache[bookId] = mtime to it }
    }

    fun readMeta(bookId: String): BookMeta? {
        val f = metaPath(bookId)
        if (!f.exists()) return null
        return runCatching { json.decodeFromString<BookMeta>(f.readText()) }
            .getOrNull()
            ?.also { bookCache[bookId] = f.lastModified() to it }
    }

    fun writeMeta(meta: BookMeta) {
        bookDir(meta.id).mkdirs()
        metaPath(meta.id).writeText(json.encodeToString(meta))
    }

    fun renameBook(bookId: String, newName: String) {
        val meta = readMeta(bookId) ?: return
        writeMeta(meta.copy(name = newName))
    }

    fun setTtsId(bookId: String, ttsId: Long) {
        val meta = readMeta(bookId) ?: return
        writeMeta(meta.copy(ttsId = ttsId))
    }

    fun deleteBook(bookId: String) {
        bumpAudioGeneration()
        bookDir(bookId).deleteRecursively()
    }

    // ---------------- 导入 ----------------

    /** 导入 txt：分章 + 统计每章组数，正文按章落盘（打开某章只读那一章，不整本进内存） */
    fun importTxt(
        src: File,
        name: String,
        ttsId: Long,
        groupSize: Int,
        firstGroupSize: Int = 120,
    ): BookMeta {
        val text = readTextWithEncoding(src)
        val chapters = TxtParser.splitChapters(text)
            .ifEmpty { listOf(HearChapter(0, "全文", text)) }

        val id = md5(name + "|" + System.currentTimeMillis() + "|" + text.length).take(12)
        val dir = bookDir(id)
        dir.mkdirs()

        val metas = chapters.mapIndexed { i, c ->
            chapterPath(id, i).writeText(c.title + "\n" + c.content)
            // 组数要和运行时分组规则一致（多角色会按旁白/对白再切细）
            val sents = TxtParser.splitSentences(c.content)
            val rawGroups = TxtParser.groupSentencesAdaptive(sents, firstGroupSize, groupSize)
            val groupCount = if (HearBookTts.dialogVoice.isNotBlank())
                TxtParser.splitRangesBySpeaker(rawGroups, sents).size
            else rawGroups.size
            ChapterMeta(index = i, title = c.title, chars = c.content.length, groupCount = groupCount)
        }

        val meta = BookMeta(
            id = id, name = name, ttsId = ttsId,
            groupSize = groupSize, firstGroupSize = firstGroupSize,
            parserV = TxtParser.PARSER_VERSION, chapters = metas
        )
        writeMeta(meta)
        return meta
    }

    /** 读一章：标题 + 正文（懒加载，一次只读一章） */
    fun readChapter(bookId: String, index: Int): HearChapter? {
        val f = chapterPath(bookId, index)
        if (!f.exists()) return null
        val whole = runCatching { f.readText() }.getOrNull() ?: return null
        val nl = whole.indexOf('\n')
        val title = if (nl >= 0) whole.substring(0, nl) else whole
        val content = if (nl >= 0) whole.substring(nl + 1) else ""
        return HearChapter(index, title, content)
    }

    fun chapterCount(bookId: String): Int = readMeta(bookId)?.chapters?.size ?: 0

    private fun readTextWithEncoding(src: File): String {
        val bytes = src.readBytes()
        if (bytes.isEmpty()) return ""
        // UTF-8 BOM
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        val bad = utf8.count { it == '\uFFFD' }
        if (bad == 0) return utf8
        return runCatching { String(bytes, Charset.forName("GBK")) }.getOrDefault(utf8)
    }

    // ---------------- 签名 / 完成标记 ----------------

    /** 该章音频目录当前的签名（代表里面音频是什么引擎/组大小生成的） */
    fun audioSig(bookId: String, chapter: Int): String? {
        val f = audioSigPath(bookId, chapter)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull()
    }

    /**
     * 开始生成某章前的准备：签名不一致就把旧音频整目录清掉。
     * @return true = 清过（已从头开始）；false = 可以直接续传
     */
    fun beginChapterAudio(bookId: String, chapter: Int, sig: String): Boolean {
        bumpAudioGeneration()
        val old = audioSig(bookId, chapter)
        if (old == sig) return false
        // 签名变了：不立刻删，先改名成 a{ch}.old 兜底。
        // 新音频生成完后由 markChapterReady() 清理，避免签名抖动一次就把用户几小时的成果删光。
        runCatching {
            val dir = audioDir(bookId, chapter)
            val stale = File(dir.parentFile, dir.name + ".old")
            stale.deleteRecursively()
            if (dir.exists()) dir.renameTo(stale)
            dir.mkdirs()
            audioSigPath(bookId, chapter).writeText(sig)
            HearBookLog.warn("音频", "第 ${chapter + 1} 章签名变化，旧音频暂存为 ${stale.name}")
        }
        return true
    }

    /** 该章是否已按当前签名完整生成（只读一个小标记文件，列表页可放心调） */
    fun isChapterReady(bookId: String, chapter: Int, sig: String): Boolean {
        val f = donePath(bookId, chapter)
        if (!f.exists()) return false
        return runCatching { f.readText() == sig }.getOrDefault(false)
    }

    fun markChapterReady(bookId: String, chapter: Int, sig: String) {
        bumpAudioGeneration()
        val f = donePath(bookId, chapter)
        f.parentFile?.mkdirs()
        runCatching { f.writeText(sig) }
        // 新音频已经完整，上一代的 .old 就没用了
        runCatching {
            val dir = audioDir(bookId, chapter)
            File(dir.parentFile, dir.name + ".old").deleteRecursively()
        }
    }

    /** 手动作废某章音频 */
    fun invalidateChapter(bookId: String, chapter: Int) {
        runCatching { audioDir(bookId, chapter).deleteRecursively() }
    }

    // ---------------- 组元信息 ----------------

    fun readGroups(bookId: String, chapter: Int): List<GroupMeta>? {
        val f = groupsPath(bookId, chapter)
        if (!f.exists()) return null
        return runCatching { json.decodeFromString<List<GroupMeta>>(f.readText()) }.getOrNull()
    }

    /** 增量落盘：每完成一组写一次，断点续传靠它 */
    fun writeGroups(bookId: String, chapter: Int, groups: List<GroupMeta>) {
        val f = groupsPath(bookId, chapter)
        f.parentFile?.mkdirs()
        // 原子替换：先写 .tmp 再 rename。
        // 直接覆写一旦进程死在写一半，groups.json 截断 → readGroups 返回 null →
        // 整章音频白生成、要重新合成。
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(groups))
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun isAudioFileOk(file: File): Boolean =
        file.exists() && file.length() > 200L

    /**
     * 一次读盘拿全本章音频信息，避免 openChapter 里连读 _sig / groups.json / 逐组 stat。
     */
    data class ChapterAudioInfo(
        val metas: List<GroupMeta>,
        val generated: Int,
    )

    fun loadChapterAudio(bookId: String, chapter: Int, sig: String): ChapterAudioInfo {
        if (sig.isEmpty() || audioSig(bookId, chapter) != sig) {
            return ChapterAudioInfo(emptyList(), 0)
        }
        val metas = readGroups(bookId, chapter) ?: return ChapterAudioInfo(emptyList(), 0)
        var generated = 0
        for (g in metas.indices) {
            if (isAudioFileOk(groupFile(bookId, chapter, g))) generated++
        }
        return ChapterAudioInfo(metas, generated)
    }

    /** 从 from 开始连续就绪的组数 */
    fun contiguousReady(bookId: String, chapter: Int, from: Int, total: Int): Int {
        var n = 0
        while (from + n < total && isAudioFileOk(groupFile(bookId, chapter, from + n))) n++
        return n
    }

    /** 打一次访问时间戳，LRU 淘汰用 */
    fun touchChapter(bookId: String, chapter: Int) {
        val dir = audioDir(bookId, chapter)
        if (!dir.exists()) return
        runCatching { File(dir, "_touch").writeText(System.currentTimeMillis().toString()) }
    }

    /**
     * 音频池维护：只保留最近访问的 maxChapters 章 / maxBytes 字节。
     * 保护集 [protectFrom, protectTo] 永不淘汰，避免删掉正在听的那一段。
     */
    fun enforcePool(
        bookId: String,
        protectFrom: Int,
        protectTo: Int,
        maxChapters: Int = 20,
        maxBytes: Long = 300L * 1024 * 1024,
    ) {
        val dir = bookDir(bookId)
        val dirs = dir.listFiles()?.filter { it.isDirectory && it.name.startsWith("a") } ?: return
        if (dirs.isEmpty()) return

        data class Ent(val ch: Int, val touch: Long, val size: Long)

        val ents = dirs.mapNotNull { d ->
            val ch = d.name.removePrefix("a").toIntOrNull() ?: return@mapNotNull null
            val touchFile = File(d, "_touch")
            val touch = if (touchFile.exists()) touchFile.lastModified() else d.lastModified()
            val size = d.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
            Ent(ch, touch, size)
        }

        var count = ents.size
        var bytes = ents.sumOf { it.size }
        if (count <= maxChapters && bytes <= maxBytes) return

        for (e in ents.sortedBy { it.touch }) {
            if (count <= maxChapters && bytes <= maxBytes) break
            if (e.ch in protectFrom..protectTo) continue
            runCatching { File(dir, "a${e.ch}").deleteRecursively() }
            count--
            bytes -= e.size
            HearBookLog.info("池", "清理第 ${e.ch + 1} 章音频（${e.size / 1024}KB）")
        }
    }

    /** 从第0组开始连续存在的组数（播放/续播用） */
    fun readyGroupCount(bookId: String, chapter: Int): Int {
        val groups = readGroups(bookId, chapter) ?: return 0
        var n = 0
        for (g in groups.indices) {
            if (!isAudioFileOk(groupFile(bookId, chapter, g))) break
            n++
        }
        return n
    }

    fun clearChapterAudio(bookId: String, chapter: Int) {
        bumpAudioGeneration()
        runCatching { audioDir(bookId, chapter).deleteRecursively() }
    }

    /** 书架展示用：已完整生成过的章数（不看签名，只看有没有完成标记） */
    fun readyChapterCount(bookId: String): Int {
        val dirs = bookDir(bookId).listFiles() ?: return 0
        return dirs.count { it.isDirectory && it.name.startsWith("a") && File(it, "_done").exists() }
    }

    fun clearAudio(bookId: String) {
        bumpAudioGeneration()
        runCatching { File(bookDir(bookId), "audio").deleteRecursively() }
        runCatching {
            bookDir(bookId).listFiles()?.forEach { if (it.name.startsWith("a")) it.deleteRecursively() }
        }
    }
}
