package com.github.maplesukid.lreader.hearbook

import android.content.Context
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioGroupEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.hearbook.hdb
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** 章节元信息：列表页只读它，不解析正文 */
data class ChapterMeta(
    val index: Int,
    val title: String,
    val chars: Int,
    /**
     * 已生成的音频组数。
     * 一期 chapter 表没有「计划组数」列，书架/目录从库里重建时恒为 0，
     * 真实组数以运行中的生成任务（task.total）为准。
     */
    val groupCount: Int,
)

/** 一组音频的元信息：句区间 + 字数 + 时长 */
data class GroupMeta(
    val g: Int,
    val s0: Int,
    val s1: Int,
    val chars: Int,
    val durMs: Int,
)

data class BookMeta(
    val id: String,
    val name: String,
    /** 每组字数（首组之外） */
    val groupSize: Int = 400,
    /** 首组字数：小一点，保证 1~2 秒内能起播 */
    val firstGroupSize: Int = 120,
    val parserV: Int = TxtParser.PARSER_VERSION,
    /**
     * 章节索引：只有打开的书（readMeta）才带全量；书架列表只带 chapterCount，
     * 不再一次把全站章节读进内存。
     */
    val chapters: List<ChapterMeta> = emptyList(),
    val chapterCount: Int = 0,
)

/**
 * 听书存储层：书/章/音频索引全部走 [hdb] 的 Room DAO，磁盘只留音频与封面。
 *
 * 磁盘布局（规则不变，兼容已生成的音频）：
 *   hearbook/{bookId}/cover.jpg        用户自定义封面
 *   hearbook/{bookId}/a{i}/{g}.wav     第 i 章第 g 组音频
 *   hearbook/{bookId}/a{i}.old         签名变化时的旧音频暂存，新音频就绪后清掉
 *
 * 库里：
 *   book / chapter                     书与正文（正文在 chapter.content，一次只读一章）
 *   audio_chapter                     每章签名 + 是否完整（替代 _sig / _done）
 *   audio_group                       每组 s0/s1/chars/durMs/bytes（替代 groups.json）
 *
 * 不建外键、不做软删：删书只走 [deleteBook] 里的 deleteBookCascade。
 */
class HearBookRepository(context: Context) {

    companion object {
        /** 导入时每批提交的章数 */
        private const val IMPORT_BATCH = 100

        /** 音频目录变动计数，界面用它判断要不要重新扫描 */
        @Volatile
        var audioGeneration: Int = 0
            private set

        fun bumpAudioGeneration() {
            audioGeneration++
        }

        /** 音频总字节数缓存：gen 没变就直接复用，避免每次进设置页全盘遍历 */
        @Volatile
        private var audioBytesCacheGen = -1

        @Volatile
        private var audioBytesCache = 0L

        fun md5(s: String): String = MessageDigest.getInstance("MD5")
            .digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

        /**
         * 章节音频签名：模型/音色/采样率/解析版本/组大小/括号策略 任一变化都会让旧音频作废，
         * 避免换音色后串音。
         */
        fun signature(
            modelId: String = TtsModels.MELO,
            voiceId: Int = 0,
            dialogVoiceId: Int = -1,
            modelVersion: String = TtsModels.byId(modelId).version,
            sampleRate: Int = TtsModels.byId(modelId).sampleRate,
            parserV: Int = TxtParser.PARSER_VERSION,
            firstSize: Int,
            restSize: Int,
            skipBrackets: Boolean,
        ): String = buildString {
            append(modelId).append('|')
            append(modelVersion).append('|')
            append(sampleRate).append('|')
            append(voiceId).append('|')
            append(dialogVoiceId).append('|')
            append(parserV).append('|')
            append(firstSize).append('_').append(restSize).append('|')
            append(if (skipBrackets) 1 else 0)
        }
    }

    private val ctx = context.applicationContext

    private val dao get() = hdb.dao()

    // ---------------- 目录 ----------------

    private fun root(): File = File(ctx.filesDir, "hearbook").apply { mkdirs() }

    fun bookDir(bookId: String): File = File(root(), bookId)

    /** 自定义封面（用户从相册选的） */
    fun coverFile(bookId: String): File = File(bookDir(bookId), "cover.jpg")

    fun audioDir(bookId: String, chapter: Int): File = File(bookDir(bookId), "a$chapter")

    fun groupFile(bookId: String, chapter: Int, group: Int): File =
        File(audioDir(bookId, chapter), "$group.wav")

    /** 签名变化时的旧音频暂存目录：a{i}.old */
    private fun staleDir(bookId: String, chapter: Int): File =
        File(bookDir(bookId), "a$chapter.old")

    fun isAudioFileOk(file: File): Boolean {
        if (!file.exists() || file.length() <= 244L) return false
        return try {
            file.inputStream().use { ins ->
                val h = ByteArray(12)
                ins.read(h) == 12 && String(h, 0, 4) == "RIFF" && String(h, 8, 4) == "WAVE"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun deleteTree(f: File) {
        if (!f.exists()) return
        if (!f.deleteRecursively()) HearBookLog.warn("文件", "删除失败：${f.absolutePath}")
    }

    private fun dirBytes(dir: File): Long =
        dir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    /** 所有书音频占用的总字节数（设置页显示用）：按磁盘实际占用统计 */
    fun totalAudioBytes(): Long {
        var sum = 0L
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (!d.isDirectory || !d.name.startsWith("a")) continue
                sum += dirBytes(d)
            }
        }
        return sum
    }

    /**
     * 带缓存的总字节数：按 [audioGeneration] 失效。
     * 设置页每次进入都全盘遍历一遍所有音频目录，书一多就卡，
     * 缓存后只有音频真正变动（生成完成/删除/清空）才重新统计。
     */
    fun totalAudioBytesCached(): Long {
        val gen = audioGeneration
        if (gen == audioBytesCacheGen) return audioBytesCache
        val v = totalAudioBytes()
        audioBytesCacheGen = gen
        audioBytesCache = v
        return v
    }

    /** 清掉所有书的所有音频（不动书和阅读进度） */
    suspend fun clearAllAudio() {
        bumpAudioGeneration()
        dao.deleteAllAudioProgress()
        for (b in dao.books().first()) clearAudioRows(b.id)
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (d.name.startsWith("a")) deleteTree(d)
            }
        }
    }

    // ---------------- 书 ----------------

    /** 书架页用：Room 的 Flow，book 变动会自动推新列表（轻量，不带章节索引） */
    fun booksFlow(): Flow<List<BookMeta>> = dao.books().map { rows ->
        val out = ArrayList<BookMeta>(rows.size)
        for (e in rows) if (e.isCompleteBook()) out += toMeta(e, withChapters = false)
        out
    }

    /** 一次性取快照（导入/删除后刷新用），须在 IO 线程调用（轻量，不带章节索引） */
    suspend fun books(): List<BookMeta> {
        val rows = dao.books().first()
        val out = ArrayList<BookMeta>(rows.size)
        for (e in rows) if (e.isCompleteBook()) out += toMeta(e, withChapters = false)
        return out
    }

    suspend fun readMeta(bookId: String): BookMeta? {
        val e = dao.book(bookId) ?: return null
        return toMeta(e)
    }

    private suspend fun toMeta(e: BookEntity, withChapters: Boolean = true): BookMeta {
        val metas = if (!withChapters) emptyList()
        else dao.chapterIndex(e.id).map { c ->
            ChapterMeta(
                index = c.idx,
                title = c.title,
                chars = c.chars,
                groupCount = c.plannedGroups,
            )
        }
        return BookMeta(
            id = e.id,
            name = e.title,
            groupSize = e.groupSize,
            firstGroupSize = e.firstGroupSize,
            parserV = TxtParser.PARSER_VERSION,
            chapters = metas,
            chapterCount = e.chapterCount,
        )
    }

    /**
     * 只写书级元数据（书名/组大小）。章节正文与索引由 [importTxt] 一次性落库，
     * 不通过这里改。
     */
    suspend fun writeMeta(meta: BookMeta) {
        val old = dao.book(meta.id)
        val now = System.currentTimeMillis()
        val entity = old?.copy(
            title = meta.name,
            groupSize = meta.groupSize,
            firstGroupSize = meta.firstGroupSize,
            lastReadAt = now,
        ) ?: BookEntity(
            id = meta.id,
            title = meta.name,
            author = "",
            coverPath = null,
            totalChars = meta.chapters.sumOf { it.chars },
            chapterCount = meta.chapters.size,
            importedAt = now,
            lastReadAt = now,
            groupSize = meta.groupSize,
            firstGroupSize = meta.firstGroupSize,
        )
        dao.upsertBook(entity)
    }

    suspend fun renameBook(bookId: String, newName: String) {
        dao.renameBook(bookId, newName)
    }

    /**
     * 删书：库内固定顺序级联删除，再删音频目录与封面（同一个方法里）。
     * 书目录若还留着用户放进去的其他文件，保留目录本身，不误删。
     */
    suspend fun deleteBook(bookId: String) {
        bumpAudioGeneration()
        dao.deleteBookCascade(bookId)
        val dir = bookDir(bookId)
        for (f in dir.listFiles().orEmpty()) {
            if (f.name.startsWith("a")) deleteTree(f)
        }
        deleteTree(coverFile(bookId))
        if (dir.exists() && !dir.delete()) {
            HearBookLog.warn("文件", "书目录非空，保留：${dir.absolutePath}")
        }
    }

    // ---------------- 导入 / 读章 ----------------

    /**
     * 导入 txt：识别编码 -> 分章 -> 分批写 book/chapter（正文进 chapter.content）。
     * 每 [IMPORT_BATCH] 章提交一次，3000 章不再 3000 次事务；取消由外层删半本书兜底。
     * suspend + 进度回调：大书导入要好几秒，界面能显示进度，用户也能取消。
     */
    suspend fun importTxt(
        src: File,
        name: String,
        groupSize: Int,
        firstGroupSize: Int = 120,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BookMeta {
        // 两遍流式读：第一遍只数章节标题，第二遍逐章写库。
        // 不在内存里攒整本，几十 MB 的 txt 也只占一章 + 一行缓冲区。
        val charset = detectCharset(src)
        val total = countChapters(src, charset).coerceAtLeast(1)

        // 绝不复用旧 id：旧目录只是历史垃圾，新书一律新 UUID
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val metas = ArrayList<ChapterMeta>(total)
        var totalChars = 0

        dao.upsertBook(
            BookEntity(
                id = id, title = name, author = "", coverPath = null,
                totalChars = 0, chapterCount = 0, importedAt = now, lastReadAt = now,
                groupSize = groupSize, firstGroupSize = firstGroupSize,
            )
        )
        val pending = ArrayList<ChapterEntity>(IMPORT_BATCH)
        try {
            var idx = 0
            var title = "未命名"
            val buf = StringBuilder()
            java.io.BufferedReader(java.io.InputStreamReader(src.inputStream(), charset), 64 * 1024).use { reader ->
                var first = true
                while (true) {
                    coroutineContext.ensureActive()
                    val raw = reader.readLine() ?: break
                    var line = raw.trim()
                    if (first) {
                        line = line.trimStart('\uFEFF')
                        first = false
                    }
                    if (TxtParser.isChapterTitle(line)) {
                        if (buf.isNotEmpty()) {
                            totalChars += writeChapter(
                                id, idx, title, buf.toString(), firstGroupSize, groupSize, metas, pending
                            )
                            idx++
                            onProgress(idx, total)
                            buf.setLength(0)
                        }
                        title = line
                    } else if (line.isNotEmpty()) {
                        if (buf.isNotEmpty()) buf.append('\n')
                        buf.append(line)
                    }
                }
            }
            if (buf.isNotEmpty()) {
                totalChars += writeChapter(
                    id, idx, title, buf.toString(), firstGroupSize, groupSize, metas, pending
                )
                idx++
            }
            flushChapters(pending)
            if (metas.isEmpty()) {
                // 空文件兜底：留一章空「全文」，别造出一本 0 章的书
                dao.upsertChapters(listOf(ChapterEntity(id, 0, "全文", 0, "", 0)))
                metas += ChapterMeta(0, "全文", 0, 0)
            }
            dao.updateBookStats(id, totalChars, metas.size)
            onProgress(metas.size, maxOf(total, metas.size))
            bumpAudioGeneration()
            return BookMeta(
                id = id,
                name = name,
                groupSize = groupSize,
                firstGroupSize = firstGroupSize,
                parserV = TxtParser.PARSER_VERSION,
                chapters = metas,
            )
        } catch (e: Throwable) {
            // 取消/失败：删掉半本书，别在书架留残书
            withContext(NonCancellable) { runCatching { dao.deleteBookCascade(id) } }
            throw e
        }
    }

    /** 一章入待写队列（攒满一批再提交），返回字数 */
    private suspend fun writeChapter(
        bookId: String, idx: Int, title: String, content: String,
        firstGroupSize: Int, groupSize: Int,
        metas: MutableList<ChapterMeta>,
        pending: MutableList<ChapterEntity>,
    ): Int {
        val text = content.trim()
        if (text.isEmpty()) return 0
        val planned = plannedGroups(text, firstGroupSize, groupSize)
        pending += ChapterEntity(bookId, idx, title, text.length, text, planned)
        metas += ChapterMeta(idx, title, text.length, planned)
        if (pending.size >= IMPORT_BATCH) flushChapters(pending)
        return text.length
    }

    /** 一批章一次性提交，减少事务次数 */
    private suspend fun flushChapters(pending: MutableList<ChapterEntity>) {
        if (pending.isEmpty()) return
        dao.upsertChapters(pending)
        pending.clear()
    }

    /** 第一遍：只数章节标题，给导入进度一个分母 */
    private fun countChapters(src: File, charset: Charset): Int {
        var n = 0
        java.io.BufferedReader(java.io.InputStreamReader(src.inputStream(), charset), 64 * 1024).use { r ->
            while (true) {
                val line = r.readLine() ?: break
                if (TxtParser.isChapterTitle(line.trim())) n++
            }
        }
        return n
    }

    /** 编码探测：BOM → UTF-8，否则用严格解码器采样判断，失败回落 GBK */
    private fun detectCharset(src: File): Charset {
        val n = minOf(src.length(), 8192L).toInt()
        if (n <= 0) return Charsets.UTF_8
        val head = ByteArray(n)
        src.inputStream().use { it.read(head) }
        if (n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) {
            return Charsets.UTF_8
        }
        return if (isValidUtf8(head)) Charsets.UTF_8 else Charset.forName("GBK")
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        // 采样末尾可能截断多字节字符：最多回退 3 字节再试
        for (cut in 0..minOf(3, bytes.size)) {
            try {
                decoder.reset()
                decoder.decode(ByteBuffer.wrap(bytes, 0, bytes.size - cut))
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    /** 预计组数：和运行时分组规则保持一致（首组小、之后放大） */
    private fun plannedGroups(content: String, firstGroupSize: Int, groupSize: Int): Int =
        ChapterLoader.parse("", content, firstGroupSize, groupSize).ranges.size

    /** 只取章节标题：扫盘/列表用，不读正文 */
    suspend fun chapterTitle(bookId: String, index: Int): String? =
        dao.chapterTitle(bookId, index)

    /** 读一章：标题 + 正文（懒加载，一次只读一章） */
    suspend fun readChapter(bookId: String, index: Int): HearChapter? {
        val content = dao.chapterContent(bookId, index) ?: return null
        val title = dao.chapterTitle(bookId, index) ?: "第 ${index + 1} 章"
        return HearChapter(index, title, content)
    }


    // ---------------- 签名 / 完成标记 ----------------

    /** 该章当前记录的音频签名（代表里面音频是什么引擎/组大小生成的） */
    suspend fun audioSig(bookId: String, chapter: Int): String? =
        dao.audioChapterSignature(bookId, chapter)

    /**
     * 开始生成某章前的准备：签名不一致就把旧音频整目录挪走并作废旧组元信息。
     * @return true = 清过（已从头开始）；false = 可以直接续传
     */
    suspend fun beginChapterAudio(bookId: String, chapter: Int, sig: String): Boolean {
        bumpAudioGeneration()
        if (audioSig(bookId, chapter) == sig) return false
        // 签名变了：不立刻删，先改名成 a{ch}.old 兜底。
        // 新音频就绪后由 markChapterReady() 清理，避免签名抖动一次就把用户几小时的成果删光。
        val dir = audioDir(bookId, chapter)
        val stale = staleDir(bookId, chapter)
        deleteTree(stale)
        if (dir.exists() && !dir.renameTo(stale)) {
            HearBookLog.warn("音频", "第 ${chapter + 1} 章旧音频暂存失败：${dir.absolutePath}")
        }
        dir.mkdirs()
        // 组元信息跟着签名一起作废，避免旧组的 s0/s1 对新音频生效
        resetChapterAudioRows(bookId, chapter)
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, signature = sig,
                done = false, updatedAt = System.currentTimeMillis(),
            )
        )
        HearBookLog.warn("音频", "第 ${chapter + 1} 章签名变化，旧音频暂存为 ${stale.name}")
        return true
    }

    /** 该章是否已按当前签名完整生成（只查一行，列表页可放心调） */
    suspend fun isChapterReady(bookId: String, chapter: Int, sig: String): Boolean {
        val e = dao.audioChapter(bookId, chapter) ?: return false
        return e.done && e.signature == sig
    }

    suspend fun markChapterReady(bookId: String, chapter: Int, sig: String) {
        bumpAudioGeneration()
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, signature = sig,
                done = true, updatedAt = System.currentTimeMillis(),
            )
        )
        // 新音频已经完整，上一代的 .old 就没用了
        deleteTree(staleDir(bookId, chapter))
    }

    // ---------------- 组元信息 ----------------

    suspend fun readGroups(bookId: String, chapter: Int): List<GroupMeta>? {
        val rows = dao.audioGroups(bookId, chapter)
        if (rows.isEmpty()) return null
        return rows.map { GroupMeta(g = it.g, s0 = it.s0, s1 = it.s1, chars = it.chars, durMs = it.durMs) }
    }

    /**
     * 增量落盘：每完成一组写一次，断点续传靠它。
     * 一期不再有 groups.json 的原子替换问题：Room 的 upsert 本身就是事务级写入。
     */
    suspend fun writeGroups(bookId: String, chapter: Int, groups: List<GroupMeta>) {
        if (groups.isEmpty()) return
        val rows = ArrayList<AudioGroupEntity>(groups.size)
        for (g in groups) {
            rows += AudioGroupEntity(
                bookId = bookId, idx = chapter, g = g.g, s0 = g.s0, s1 = g.s1,
                chars = g.chars, durMs = g.durMs,
                bytes = groupFile(bookId, chapter, g.g).length(),
            )
        }
        dao.upsertAudioGroups(rows)
    }

    /** 一次查库拿全本章音频信息，避免 openChapter 里连查签名 / 组表 / 逐组 stat */
    data class ChapterAudioInfo(
        val metas: List<GroupMeta>,
        val generated: Int,
        /** 磁盘上真实存在的组号集合：调用方直接用它算连续可播组，不再逐组 stat */
        val existing: Set<Int> = emptySet(),
    )

    suspend fun loadChapterAudio(bookId: String, chapter: Int, sig: String): ChapterAudioInfo {
        val empty = ChapterAudioInfo(emptyList(), 0)
        if (sig.isEmpty()) return empty
        if (audioSig(bookId, chapter) != sig) return empty
        val metas = readGroups(bookId, chapter) ?: return empty
        // 一次列目录拿到整章文件，不再逐组 open 读 12 字节头。
        // WAV 都是先写 .tmp 再 rename，出现的 .wav 必然是完整的
        val existing = audioDir(bookId, chapter).listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension == "wav" }
            ?.mapNotNull { it.nameWithoutExtension.toIntOrNull() }
            ?.toHashSet()
            ?: HashSet()
        var generated = 0
        for (g in metas.indices) if (existing.contains(g)) generated++
        return ChapterAudioInfo(metas, generated, existing)
    }

    // ---------------- 音频池 ----------------

    /**
     * 打一次访问时间戳，LRU 淘汰用。
     * 一期不再写 _touch 文件：audio_chapter.updatedAt 就是访问时间。
     */
    suspend fun touchChapter(bookId: String, chapter: Int) {
        if (!audioDir(bookId, chapter).isDirectory) return
        val row = dao.audioChapter(bookId, chapter) ?: return
        dao.upsertAudioChapter(row.copy(updatedAt = System.currentTimeMillis()))
    }

    private data class PoolEntry(val ch: Int, val touch: Long, val size: Long)

    private suspend fun poolEntries(bookId: String): List<PoolEntry> {
        // 两次聚合查询拿整本索引，不再按章 N+1 轮询
        val touches = dao.audioChapterTouches(bookId)
        if (touches.isEmpty()) return emptyList()
        val bytesByChapter = dao.audioGroupBytes(bookId).associate { it.idx to it.bytes }
        val out = ArrayList<PoolEntry>(touches.size)
        for (t in touches) {
            val dir = audioDir(bookId, t.idx)
            if (!dir.isDirectory) continue
            // bytes 以库内索引为准；个别历史目录没写 bytes 时退回磁盘统计
            val dbBytes = bytesByChapter[t.idx] ?: 0L
            val size = if (dbBytes > 0) dbBytes else dirBytes(dir)
            out += PoolEntry(t.idx, if (t.updatedAt > 0) t.updatedAt else dir.lastModified(), size)
        }
        return out
    }

    /**
     * 音频池维护：只保留最近访问的 maxChapters 章 / maxBytes 字节。
     * 保护集 [protectFrom, protectTo] 永不淘汰，避免删掉正在听的那一段。
     */
    suspend fun enforcePool(
        bookId: String,
        protectFrom: Int,
        protectTo: Int,
        maxChapters: Int = 20,
        maxBytes: Long = 300L * 1024 * 1024,
    ) {
        val ents = poolEntries(bookId)
        if (ents.isEmpty()) return
        var count = ents.size
        var bytes = ents.sumOf { it.size }
        if (count <= maxChapters && bytes <= maxBytes) return

        for (e in ents.sortedBy { it.touch }) {
            if (count <= maxChapters && bytes <= maxBytes) break
            if (e.ch in protectFrom..protectTo) continue
            resetChapterAudioRows(bookId, e.ch)
            deleteTree(audioDir(bookId, e.ch))
            count--
            bytes -= e.size
            HearBookLog.info("池", "清理第 ${e.ch + 1} 章音频（${e.size / 1024}KB）")
        }
    }

    // ---------------- 清理 ----------------

    private suspend fun resetChapterAudioRows(bookId: String, chapter: Int) {
        dao.deleteAudioGroupsOfChapter(bookId, chapter)
        dao.deleteAudioChapter(bookId, chapter)
    }

    private suspend fun clearAudioRows(bookId: String) {
        // 按 bookId 批量删，不再按章循环
        dao.deleteAudioGroupsOfBook(bookId)
        dao.deleteAudioChaptersOfBook(bookId)
    }

    suspend fun clearChapterAudio(bookId: String, chapter: Int) {
        bumpAudioGeneration()
        resetChapterAudioRows(bookId, chapter)
        dao.deleteAudioProgressOfChapter(bookId, chapter)
        deleteTree(audioDir(bookId, chapter))
        deleteTree(staleDir(bookId, chapter))
    }

    suspend fun clearAudio(bookId: String) {
        bumpAudioGeneration()
        clearAudioRows(bookId)
        dao.deleteAudioProgressOfBook(bookId)
        for (f in bookDir(bookId).listFiles().orEmpty()) {
            if (f.name.startsWith("a")) deleteTree(f)
        }
    }
}

/** 导入未完成（进程被杀）的书：chapterCount 还是 0，不进书架 */
internal fun com.github.maplesukid.database.entities.hearbook.BookEntity.isCompleteBook(): Boolean =
    chapterCount > 0
