package com.github.maplesukid.lreader.hearbook.data

import android.content.Context
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioGroupEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity
import com.github.maplesukid.database.hearbook.HearBookDatabase
import com.github.maplesukid.database.hearbook.hdb
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import org.mozilla.universalchardet.UniversalDetector
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.coroutineContext
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts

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
    /** 卷名（导入时从"第X卷/第X部"解析）：目录按卷分组，空 = 无卷 */
    val volume: String = "",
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
    val groupSize: Int = 100,
    /** 首组字数：与单次推理上限保持一致，保证首组 1 次推理直出 */
    val firstGroupSize: Int = HearBookTts.DEFAULT_FIRST_GROUP_SIZE,
    val parserV: Int = TxtParser.PARSER_VERSION,
    /**
     * 章节索引：只有打开的书（readMeta）才带全量；书架列表只带 chapterCount，
     * 不再一次把全站章节读进内存。
     */
    val chapters: List<ChapterMeta> = emptyList(),
    val chapterCount: Int = 0,
    /** 简繁设置：orig=原文（不转换），hans=简体，hant=繁体 */
    val script: String = "orig",
    val author: String = "",
    val totalChars: Int = 0,
    /** 书架分组名：空 = 未分组 */
    val group: String = "",
)

/** FTS 命中：章号 + 句号（可直接跳） + 去标记的片段 */
data class FtsHit(
    val chapter: Int,
    val sentence: Int,
    val snippet: String,
)

/** 编码探测结果：label 给预览页显示（自动识别，不再手动换） */
data class DetectedEncoding(
    val charset: Charset,
    val label: String,
    val confident: Boolean,
)

/** 导入预览里的一章：UI 直接改这些字段，提交时按顺序应用 */
data class ImportPlanChapter(
    var title: String,
    var drop: Boolean = false,
    /** 按关键词拆分：包含该关键词的行成为新章标题 */
    var splitKeyword: String? = null,
)

/** 导入预览：第一遍只读标题的产物，提交时原样用 */
data class ImportPreview(
    val file: File,
    val encoding: Charset,
    val encodingLabel: String,
    val encodingConfident: Boolean,
    val ruleSet: TxtParser.TocRuleGroup,
    val chapters: List<ImportPlanChapter>,
    val acceptedLineIndices: Set<Int>? = null,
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
 *
 * 测试隔离：单测传内存库（Room.inMemoryDatabaseBuilder），避免多个测试类
 * 共用 [hdb] 文件单例——Robolectric 的 SQLite shadow 在跨类复用同一文件
 * + @Transaction 并发时会报 Illegal connection pointer。
 */
class HearBookRepository(
    context: Context,
    private val db: HearBookDatabase = hdb,
) {

    companion object {
        /** 导入时每批提交的章数 */
        private const val IMPORT_BATCH = 100

        /** 音频目录变动计数（原子自增，避免多线程并发写丢失） */
        private val audioGenerationCounter = java.util.concurrent.atomic.AtomicInteger(0)

        val audioGeneration: Int
            get() = audioGenerationCounter.get()

        fun bumpAudioGeneration() {
            audioBytesCacheGen = -1
            audioGenerationCounter.incrementAndGet()
        }

        /**
         * 整章合并互斥：key = bookId/chapter/bucket，进程级共用
         * （repo 实例每个界面都 new 一个，锁放实例上等于没锁）。
         */
        private val mergeLocks = ConcurrentHashMap<String, Mutex>()

        /** 内置规则只入库一次：并发首读可能撞上，用锁串行 */
        private val rulesSeedMutex = Mutex()

        @Volatile
        private var rulesSeeded = false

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
            modelId: String = TtsModels.SYSTEM,
            voiceId: Int = 0,
            dialogVoiceId: Int = -1,
            modelVersion: String = TtsModels.byId(modelId).version,
            sampleRate: Int = TtsModels.byId(modelId).sampleRate,
            parserV: Int = TxtParser.PARSER_VERSION,
            firstSize: Int,
            restSize: Int,
            skipBrackets: Boolean,
        /** 简繁：转换后的文本不同，音频必须分开存 */
        script: String = ScriptConverter.ORIG,
        /** 替换规则版本：规则改了组界/文本跟着变，旧音频作废（无规则时 "0"，签名不变） */
        rulesV: String = "0",
        ): String = buildString {
            append(modelId).append('|')
            append(modelVersion).append('|')
            append(sampleRate).append('|')
            append(voiceId).append('|')
            append(dialogVoiceId).append('|')
            append(parserV).append('|')
            append(firstSize).append('_').append(restSize).append('|')
            append(if (skipBrackets) 1 else 0).append('|')
            append(script).append('|')
            append(rulesV)
        }

        /**
         * 签名反查分桶名：把签名里决定音频内容的每一项都编进目录名，
         * 同一配置落同一个桶，不同配置互不覆盖（换音色不再删别人的文件）。
         * 例：MpKokoro_v1_v0d1_g120_400_p4_s24000_b1_worig（末尾 w 接 script：orig/hans/hant）。
         * 组名只用内部常量拼出来，不含用户输入；解析失败回退到 MpUnknown（不抛）。
         */
        fun bucketFor(sig: String): String {
            fun safe(s: String): String {
                val t = s.ifBlank { "x" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
                return t.ifEmpty { "x" }
            }
            return runCatching {
                val p = sig.split('|')
                // 10 段是新签名（末尾 rulesV）；9/8 段是升级前的老签名，按原文/无规则处理
                require(p.size in 8..10)
                val modelId = safe(p[0])
                val modelVersion = safe(p[1])
                val sampleRate = p[2].toInt()
                val voiceId = p[3].toInt()
                val dialogId = p[4].toInt()
                val parserV = p[5].toInt()
                val sizes = p[6].split('_')
                require(sizes.size == 2)
                val first = sizes[0].toInt()
                val rest = sizes[1].toInt()
                val skip = p[7].toInt()
                val script = if (p.size > 8) safe(p[8]) else "orig"
                val rulesV = if (p.size > 9) safe(p[9]) else "0"
                require(sampleRate in 8000..96000 && parserV >= 0 && first > 0 && rest > 0)
                "Mp${modelId}_${modelVersion}_v${voiceId}d${dialogId}_g${first}_${rest}_p${parserV}_s${sampleRate}_b${skip}_w${script}_wr${rulesV}"
            }.getOrDefault("MpUnknown")
        }
    }

    private val ctx = context.applicationContext

    private val dao get() = db.dao()

    // ---------------- 目录 ----------------

    private fun root(): File = File(ctx.filesDir, "hearbook").apply { mkdirs() }

    fun bookDir(bookId: String): File = File(root(), bookId)

    /** 自定义封面（用户从相册选的） */
    fun coverFile(bookId: String): File = File(bookDir(bookId), "cover.jpg")

    fun audioDir(bookId: String, chapter: Int): File = File(bookDir(bookId), "a$chapter")

    /**
     * 签名分桶目录：同一章按签名分桶存放，多音色/多引擎共存，互不覆盖。
     * 例：a12/MpKokoro_v1_v0d1_g120_400_p4_s24000_b1/ 。
     * 老版本（无分桶）的组文件直接躺在 a{chapter}/ 下，桶化后不再读写，
     * 只等池淘汰/清缓存时整章删掉。
     */
    fun bucketDir(bookId: String, chapter: Int, bucket: String): File =
        File(audioDir(bookId, chapter), bucket)

    /**
     * 组音频文件布局：优先 `.m4a`（AAC 压缩，约原 WAV 的 1/10 体积）。
     */
    fun groupFile(bookId: String, chapter: Int, group: Int, bucket: String): File =
        File(bucketDir(bookId, chapter, bucket), "$group.m4a")

    /** 兼容读取：若磁盘已有新 `.m4a` 则优先用之，否则回退读取历史 `.wav` */
    fun resolvedGroupFile(bookId: String, chapter: Int, group: Int, bucket: String): File {
        val dir = bucketDir(bookId, chapter, bucket)
        val m4a = File(dir, "$group.m4a")
        if (m4a.isFile) return m4a
        val wav = File(dir, "$group.wav")
        if (wav.isFile) return wav
        return m4a
    }

    /**
     * 句起点采样文件：每组一个，和组音频同桶。
     * 合成时量出来的采样时间只存在内存里的话，重开 App 就只能按字数线性插值（长句偏 1~3 秒）；
     * 落盘到桶目录后，换音色/改规则换桶自然失效，不需要额外清理。
     */
    fun sentenceStartsFile(bookId: String, chapter: Int, group: Int, bucket: String): File =
        File(bucketDir(bookId, chapter, bucket), "$group.starts")

    /** 读某组合成时量到的句起点；没有/损坏返回 null（调用方回退扫描或按字数插值） */
    fun readSentenceStarts(bookId: String, chapter: Int, group: Int, bucket: String): IntArray? {
        val f = sentenceStartsFile(bookId, chapter, group, bucket)
        if (!f.isFile) return null
        return runCatching {
            val text = f.readText().trim()
            if (text.isEmpty()) null else text.split(' ').map { it.toInt() }.toIntArray()
        }.getOrNull()
    }

    /** 合成完一组立刻落盘；写失败只影响高亮精度，不影响播放 */
    fun writeSentenceStarts(bookId: String, chapter: Int, group: Int, bucket: String, starts: IntArray) {
        if (starts.isEmpty()) return
        val f = sentenceStartsFile(bookId, chapter, group, bucket)
        val tmp = File(f.parentFile, "${f.name}.${System.nanoTime()}.tmp")
        runCatching {
            f.parentFile?.mkdirs()
            tmp.writeText(starts.joinToString(" "))
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }.onFailure { runCatching { tmp.delete() } }
    }

    /** 该章各桶里真实存在的组音频文件（含 `.m4a` 与历史 `.wav`，不含整章合并文件） */
    fun bucketAudioFiles(bookId: String, chapter: Int): List<File> {
        val root = audioDir(bookId, chapter)
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<File>()
        root.listFiles()?.forEach { bucket ->
            if (!bucket.isDirectory || !bucket.name.startsWith("Mp")) return@forEach
            bucket.listFiles()?.forEach { f ->
                val ext = f.extension.lowercase()
                if (f.isFile && (ext == "m4a" || ext == "wav") && f.nameWithoutExtension.toIntOrNull() != null) {
                    out.add(f)
                }
            }
        }
        return out.sortedBy { it.nameWithoutExtension.toIntOrNull() ?: 0 }
    }

    /** 该章最近用过的桶（按目录修改时间）；导出/管理页用它定位"当前"音色 */
    fun newestBucket(bookId: String, chapter: Int): String? {
        val root = audioDir(bookId, chapter)
        if (!root.isDirectory) return null
        return root.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("Mp") }
            ?.maxByOrNull { it.lastModified() }
            ?.name
    }



    private fun deleteTree(f: File) {
        if (!f.exists()) return
        if (!f.deleteRecursively()) HearBookLog.warn("文件", "删除失败：${f.absolutePath}")
    }

    /** 递归统计（含各签名桶）；章节不多，stat 开销可忽略 */
    private fun dirBytes(dir: File): Long {
        var total = 0L
        dir.listFiles()?.forEach {
            total += if (it.isDirectory) dirBytes(it) else it.length()
        }
        return total
    }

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

    /** 清掉所有书的所有音频（先删盘再更新版本号，避免缓存残留） */
    suspend fun clearAllAudio() {
        dao.deleteAllAudioProgress()
        for (b in dao.books().first()) clearAudioRows(b.id)
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (d.name.startsWith("a")) deleteTree(d)
            }
        }
        bumpAudioGeneration()
    }

    private fun modelBucketPrefixes(modelId: String): List<String> {
        val norm = TtsModels.normalizeId(modelId)
        val ids = when (norm) {
            TtsModels.FEMALE_YOUNG -> listOf(
                TtsModels.FEMALE_YOUNG,
                "melo", "xiaoya_female", "matcha_female", "kokoro_female", "kokoro_v1_1", "kokoro"
            )
            TtsModels.MALE_YOUNG -> listOf(
                TtsModels.MALE_YOUNG,
                "wnj_male", "kokoro_male"
            )
            else -> listOf(norm)
        }
        return ids.map { "Mp${it}_" }
    }

    private fun isModelBucket(bucketName: String, prefixes: List<String>): Boolean =
        prefixes.any { bucketName.startsWith(it) }

    /** 统计某个音色（modelId）在所有书下已生成的章节音频总字节数 */
    fun modelAudioBytes(modelId: String): Long {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return 0L
        val prefixes = modelBucketPrefixes(norm)
        var sum = 0L
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (!d.isDirectory || !d.name.startsWith("a")) continue
                for (bucket in d.listFiles().orEmpty()) {
                    if (bucket.isDirectory && isModelBucket(bucket.name, prefixes)) {
                        sum += dirBytes(bucket)
                    }
                }
            }
        }
        return sum
    }

    /** 删除某个音色（modelId）在所有书下已生成的章节音频与对应 DB 记录 */
    suspend fun clearModelAudio(modelId: String) {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return
        val prefixes = modelBucketPrefixes(norm)
        for (book in root().listFiles().orEmpty()) {
            val bookId = book.name
            for (d in book.listFiles().orEmpty()) {
                if (!d.isDirectory || !d.name.startsWith("a")) continue
                val ch = d.name.removePrefix("a").toIntOrNull() ?: continue
                var removedAny = false
                for (bucket in d.listFiles().orEmpty()) {
                    if (bucket.isDirectory && isModelBucket(bucket.name, prefixes)) {
                        deleteTree(bucket)
                        removedAny = true
                    }
                }
                if (removedAny) {
                    val sig = audioSig(bookId, ch)
                    val sigModel = sig?.substringBefore('|')?.let { TtsModels.normalizeId(it) }
                    if (sigModel == norm) {
                        resetChapterAudioRows(bookId, ch)
                    }
                    if (d.listFiles().isNullOrEmpty()) {
                        deleteTree(d)
                    }
                }
            }
        }
        bumpAudioGeneration()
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
                volume = c.volume,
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
            script = e.script,
            author = e.author,
            totalChars = e.totalChars,
            group = e.group,
        )
    }

    suspend fun renameBook(bookId: String, newName: String) {
        dao.renameBook(bookId, newName)
    }

    /** 简繁设置：只写 book 行；下次打开按新签名走新桶，旧音频保留可回退 */
    suspend fun setScript(bookId: String, script: String) {
        dao.updateBookScript(bookId, script)
        bumpAudioGeneration()
    }

    /**
     * 删书：库内固定顺序级联删除，再整目录清理缓存与封面。
     */
    suspend fun deleteBook(bookId: String) {
        bumpAudioGeneration()
        dao.deleteBookCascade(bookId)
        deleteTree(bookDir(bookId))
    }

    // ---------------- 导入 / 读章 ----------------

    /**
     * 导入分两步：先 [previewImport] 只读标题（不写库），给用户看目录预览、
     * 改名/换规则/拆分/删除；确认后再 [commitImport] 流式写库。
     */

    suspend fun importTxt(
        src: File,
        name: String,
        groupSize: Int,
        firstGroupSize: Int = HearBookTts.DEFAULT_FIRST_GROUP_SIZE,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BookMeta {
        val preview = previewImport(src)
        return commitImport(src, preview, name, groupSize, firstGroupSize, onProgress)
    }

    /**
     * 导入预览：只做编码自动探测 + 第一遍标题收集，不写库。
     * [group] 为空 = 默认规则；手动换规则就按指定的重跑一遍。
     *
     * 首个标题之前有正文时，计划里先塞一行「前言」当第 0 章：
     * [TxtParser.splitChapters] / [commitImport] 都会把这段收成"前言"章，
     * 预览若漏掉它，[ImportAssembler] 按序号取计划就会整体错位一章。
     */
    suspend fun previewImport(
        src: File,
        group: TxtParser.TocRuleGroup = TxtParser.defaultTocGroup(),
    ): ImportPreview {
        val detected = detectCharset(src)
        val charset = detected.charset
        val scan = withContext(Dispatchers.IO) {
            collectChapterTitles(src, charset, group)
        }
        val plans = buildList {
            if (scan.hasPreamble) add(ImportPlanChapter(title = "前言"))
            scan.titles.forEach { add(ImportPlanChapter(title = it)) }
        }
        return ImportPreview(
            file = src,
            encoding = charset,
            encodingLabel = detected.label,
            encodingConfident = detected.confident,
            ruleSet = group,
            chapters = plans.toMutableList(),
            acceptedLineIndices = scan.acceptedLineIndices,
        )
    }

    /**
     * 提交导入：第二遍流式读 + 按预览计划写库。
     * 内存只占一章 + 一行缓冲区（合并时多攒一章），几十 MB 的 txt 也没问题。
     */
    suspend fun commitImport(
        src: File,
        preview: ImportPreview,
        name: String,
        groupSize: Int,
        firstGroupSize: Int = HearBookTts.DEFAULT_FIRST_GROUP_SIZE,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BookMeta {
        val charset = preview.encoding
        val group = preview.ruleSet
        val plans = preview.chapters

        // 绝不复用旧 id：旧目录只是历史垃圾，新书一律新 UUID
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val metas = ArrayList<ChapterMeta>(plans.size.coerceAtLeast(1))
        var totalChars = 0
        // 导入时的规则快照：索引/组界都用同一份，中途改规则不影响这一本
        val replace = replaceRules()

        dao.upsertBook(
            BookEntity(
                id = id, title = name, author = "", coverPath = null,
                totalChars = 0, chapterCount = 0, importedAt = now, lastReadAt = now,
                groupSize = groupSize, firstGroupSize = firstGroupSize,
            )
        )
        val pending = ArrayList<ChapterEntity>(IMPORT_BATCH)
        val ftsPending = ArrayList<ChapterFtsEntity>(IMPORT_BATCH * 4)
        var outIdx = 0
        // 计划执行走 ImportAssembler（纯逻辑，可单测）；这里只管落库
        val assembler = ImportAssembler(plans) { title, text, volume ->
            val t = text.trim()
            if (t.isEmpty()) return@ImportAssembler
            val planned = plannedGroups(t, firstGroupSize, groupSize, replace)
            pending += ChapterEntity(id, outIdx, title, t.length, t, planned, volume)
            metas += ChapterMeta(outIdx, title, t.length, planned, volume)
            ftsPending += ftsRowsOf(id, outIdx, title, t, replace)
            outIdx++
            totalChars += t.length
            if (pending.size >= IMPORT_BATCH) flushChapters(pending, ftsPending)
            onProgress(outIdx, maxOf(plans.size, 1))
        }
        try {
            var title = "前言"
            var curVolume = ""
            val buf = StringBuilder()

            val acceptedLines = preview.acceptedLineIndices
            java.io.BufferedReader(java.io.InputStreamReader(src.inputStream(), charset), 64 * 1024).use { reader ->
                var first = true
                var lineIdx = 0
                while (true) {
                    coroutineContext.ensureActive()
                    val raw = reader.readLine() ?: break
                    var line = raw.trim()
                    if (first) {
                        line = line.trimStart('\uFEFF')
                        first = false
                    }
                    val curIdx = lineIdx++
                    val inAccepted = acceptedLines == null || curIdx in acceptedLines
                    // 卷行优先：卷名一定记下来；纯卷行不开章，
                    // "第X卷 第Y章"按章开；rest 不是章节（如"第一卷 星尘"）整行当章节标题
                    val vol = if (inAccepted) TxtParser.parseVolume(line) else null
                    if (vol != null) {
                        if (buf.isNotEmpty()) {
                            assembler.accept(title, buf.toString(), curVolume)
                            buf.setLength(0)
                        }
                        curVolume = vol.name
                        title = if (vol.rest.isNotEmpty() && TxtParser.isChapterTitle(vol.rest, group)) vol.rest
                        else line
                        continue
                    }
                    if (inAccepted && (acceptedLines != null || TxtParser.isChapterTitle(line, group))) {
                        if (buf.isNotEmpty()) {
                            assembler.accept(title, buf.toString(), curVolume)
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
                assembler.accept(title, buf.toString(), curVolume)
            }
            assembler.flush()
            flushChapters(pending, ftsPending)
            if (metas.isEmpty()) {
                // 空文件兜底：留一章空「全文」，别造出一本 0 章的书
                dao.upsertChapters(listOf(ChapterEntity(id, 0, "全文", 0, "", 0)))
                metas += ChapterMeta(0, "全文", 0, 0)
            }
            dao.updateBookStats(id, totalChars, metas.size)
            dao.updateBookFtsRulesV(id, ReplaceRules.version(replace))
            onProgress(metas.size, maxOf(plans.size, metas.size))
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

    /** 一批章 + FTS 行一次性提交，减少事务次数（正文和索引同一批落库） */
    private suspend fun flushChapters(
        pending: MutableList<ChapterEntity>,
        ftsPending: MutableList<ChapterFtsEntity>,
    ) {
        if (pending.isEmpty()) return
        dao.upsertChapters(pending)
        pending.clear()
        if (ftsPending.isNotEmpty()) {
            dao.insertFts(ftsPending.toList())
            ftsPending.clear()
        }
    }

    /** 第一遍：流式扫描候选章节并做全局序号校准（不写库），给预览与提交共用 */
    private fun collectChapterTitles(
        src: File,
        charset: Charset,
        group: TxtParser.TocRuleGroup,
    ): TxtParser.TocScanResult =
        java.io.BufferedReader(java.io.InputStreamReader(src.inputStream(), charset), 64 * 1024).use { r ->
            TxtParser.scanChapters(r.lineSequence(), group)
        }

    /**
     * 编码探测：BOM → juniversalchardet → 无 BOM 的 UTF-16 特征 → 严格 UTF-8 采样 → GBK 兜底。
     * 中文 txt 绝大多数是 UTF-8 / GBK / UTF-16 三种，兜底 GBK 至少不会把 GBK 判成乱码。
     */
    private fun detectCharset(src: File): DetectedEncoding {
        val want = minOf(src.length(), 32768L).toInt()
        if (want <= 0) return DetectedEncoding(Charsets.UTF_8, "空文件", true)
        val head = ByteArray(want)
        var read = 0
        src.inputStream().use { ins ->
            while (read < want) {
                val n = ins.read(head, read, want - read)
                if (n <= 0) break
                read += n
            }
        }
        val n = read
        if (n <= 0) return DetectedEncoding(Charsets.UTF_8, "空文件", true)
        if (n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) {
            return DetectedEncoding(Charsets.UTF_8, "UTF-8（BOM）", true)
        }
        if (n >= 4 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte() &&
            head[2] == 0x00.toByte() && head[3] == 0x00.toByte()
        ) {
            return DetectedEncoding(Charset.forName("UTF-32LE"), "UTF-32LE（BOM）", true)
        }
        if (n >= 4 && head[0] == 0x00.toByte() && head[1] == 0x00.toByte() &&
            head[2] == 0xFE.toByte() && head[3] == 0xFF.toByte()
        ) {
            return DetectedEncoding(Charset.forName("UTF-32BE"), "UTF-32BE（BOM）", true)
        }
        if (n >= 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()) {
            return DetectedEncoding(Charsets.UTF_16BE, "UTF-16BE（BOM）", true)
        }
        if (n >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) {
            return DetectedEncoding(Charsets.UTF_16LE, "UTF-16LE（BOM）", true)
        }
        // juniversalchardet：样本越大越准，32KB 够了
        runCatching {
            val detector = UniversalDetector(null)
            detector.handleData(head, 0, n)
            detector.dataEnd()
            when (detector.detectedCharset) {
                "UTF-8" -> return DetectedEncoding(Charsets.UTF_8, "UTF-8", true)
                "GB18030" -> return DetectedEncoding(Charset.forName("GB18030"), "GB18030", true)
                "GBK", "GB2312" -> return DetectedEncoding(Charset.forName("GBK"), "GBK", true)
                "BIG5", "Big5" -> return DetectedEncoding(Charset.forName("Big5"), "Big5", true)
                "UTF-16LE" -> return DetectedEncoding(Charsets.UTF_16LE, "UTF-16LE", true)
                "UTF-16BE" -> return DetectedEncoding(Charsets.UTF_16BE, "UTF-16BE", true)
                // WINDOWS-1252/ISO-8859 之类：要么是纯英文（UTF-8 也能读），
                // 要么是探测器没认出来的 GBK，继续往下用启发式判断
                else -> Unit
            }
        }
        // 无 BOM 的 UTF-16：中文区字符高位全是 0，看 0 字节扎堆在哪一侧
        detectUtf16NoBom(head, n)?.let { return it }
        // 严格 UTF-8 采样：是就是，不是就 GBK（中文 txt 里 GBK 占大头）
        if (isValidUtf8(head.copyOf(n))) {
            return DetectedEncoding(Charsets.UTF_8, "UTF-8（启发式）", false)
        }
        return DetectedEncoding(Charset.forName("GB18030"), "GB18030（兜底）", false)
    }

    /**
     * 无 BOM 的 UTF-16：看前 4KB 里 0 字节的分布。
     * 中文字符低位有值、高位为 0：LE 是奇数位全 0，BE 是偶数位全 0。
     */
    private fun detectUtf16NoBom(head: ByteArray, n: Int): DetectedEncoding? {
        if (n < 4 || n % 2 != 0) return null
        val m = minOf(n, 4096) / 2 * 2
        if (m < 4) return null
        var oddZero = 0
        var evenZero = 0
        val pairs = m / 2
        for (i in 0 until pairs) {
            if (head[i * 2] == 0.toByte()) evenZero++
            if (head[i * 2 + 1] == 0.toByte()) oddZero++
        }
        val oddRatio = oddZero.toDouble() / pairs
        val evenRatio = evenZero.toDouble() / pairs
        return when {
            oddRatio > 0.3 && evenRatio < 0.05 ->
                DetectedEncoding(Charsets.UTF_16LE, "UTF-16LE（无 BOM 推测）", false)
            evenRatio > 0.3 && oddRatio < 0.05 ->
                DetectedEncoding(Charsets.UTF_16BE, "UTF-16BE（无 BOM 推测）", false)
            else -> null
        }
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

    /** 预计组数：和运行时分组规则保持一致（首组小、之后放大，同样先过替换规则） */
    private fun plannedGroups(
        content: String,
        firstGroupSize: Int,
        groupSize: Int,
        rules: List<ReplaceRule>,
    ): Int = ChapterLoader.parse("", content, firstGroupSize, groupSize, rules).ranges.size

    // ---------------- 替换规则 ----------------

    /**
     * 当前规则（按 sort/id 排好序）。表空时把内置默认规则入库，
     * 新用户和升级用户开箱即用，不用手动建第一批规则。
     */
    suspend fun replaceRules(): List<ReplaceRule> {
        var rows = dao.replaceRules()
        if (rows.isEmpty() && !rulesSeeded) {
            rulesSeedMutex.withLock {
                rows = dao.replaceRules()
                if (rows.isEmpty()) {
                    for (r in ReplaceRules.defaults()) {
                        dao.upsertReplaceRule(r.toEntity().copy(id = 0))
                    }
                    rows = dao.replaceRules()
                    rulesSeeded = true
                }
            }
        }
        return rows.map(ReplaceRule::fromEntity)
    }

    /** 规则版本号：进音频签名 + FTS 重建判断 */
    suspend fun rulesVersion(): String = ReplaceRules.version(replaceRules())

    /** 保存（新增 id=0；编辑带 id 走 REPLACE）；正则编不过直接抛，不入库 */
    suspend fun saveReplaceRule(rule: ReplaceRule): Long {
        require(ReplaceRules.isValidPattern(rule.pattern)) { "正则编译失败：${rule.pattern}" }
        return dao.upsertReplaceRule(rule.toEntity())
    }

    suspend fun deleteReplaceRule(id: Long) = dao.deleteReplaceRule(id)

    suspend fun setBookGroup(bookId: String, group: String) {
        dao.updateBookGroup(bookId, group)
    }

    /** 只取章节标题：扫盘/列表用，不读正文 */
    suspend fun chapterTitle(bookId: String, index: Int): String? =
        dao.chapterTitle(bookId, index)

    /**
     * 重新分章：把全章正文拼回纯文本，按当前规则重切。
     * 章节/索引/音频/进度全部按新章重建（组界变了，旧音频与旧偏移都作废）；
     * 书的基本信息（书名/封面/导入时间）保留。
     * @return 新章数；0 = 这本书没有正文可切
     */
    suspend fun resplitBook(
        bookId: String,
        group: TxtParser.TocRuleGroup = TxtParser.defaultTocGroup(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int {
        val book = dao.book(bookId) ?: return 0
        val count = dao.chapterCount(bookId)
        if (count <= 0) return 0
        val replace = replaceRules()
        val joined = buildString {
            for (i in 0 until count) {
                val t = dao.chapterTitle(bookId, i)?.trim().orEmpty()
                val c = dao.chapterContent(bookId, i) ?: continue
                if (isNotEmpty()) append("\n\n")
                if (t.isNotEmpty() && t != "未命名" && t != "全文") {
                    append(t).append("\n\n")
                }
                append(c)
            }
        }
        if (joined.isBlank()) return 0
        val chapters = TxtParser.splitChapters(joined, group)
        if (chapters.isEmpty()) return 0
        dao.deleteChapters(bookId)
        dao.deleteFtsOfBook(bookId)
        dao.deleteAudioChaptersOfBook(bookId)
        dao.deleteAudioGroupsOfBook(bookId)
        dao.deleteAudioProgressOfBook(bookId)
        dao.deleteProgress(bookId)
        // 只清音频（a 开头的章目录/合并文件），封面 cover.jpg 保留
        for (f in bookDir(bookId).listFiles().orEmpty()) {
            if (f.name.startsWith("a")) deleteTree(f)
        }
        bumpAudioGeneration()
        val pending = ArrayList<ChapterEntity>(chapters.size)
        val ftsPending = ArrayList<ChapterFtsEntity>(chapters.size * 4)
        var totalChars = 0
        // flushChapters 会 clear 复用：章数另计数，不能用 pending.size
        var made = 0
        for ((idx, ch) in chapters.withIndex()) {
            val t = ch.content.trim()
            if (t.isEmpty()) continue
            val planned = plannedGroups(t, book.firstGroupSize, book.groupSize, replace)
            pending += ChapterEntity(bookId, idx, ch.title, t.length, t, planned, ch.volume)
            ftsPending += ftsRowsOf(bookId, idx, ch.title, t, replace)
            totalChars += t.length
            made++
            if (pending.size >= IMPORT_BATCH) flushChapters(pending, ftsPending)
            onProgress(idx + 1, chapters.size)
        }
        flushChapters(pending, ftsPending)
        dao.updateBookStats(bookId, totalChars, made.coerceAtLeast(1))
        dao.updateBookFtsRulesV(bookId, ReplaceRules.version(replace))
        return made
    }

    /**
     * 一章的 FTS 行：标题占 sent = -1，之后每句一行。
     * 先过替换规则（和正文显示同一入口）：索引里存的是规则后的文本，
     * 查询侧同样先执行规则再分词，否则规则改过的词查不中。
     * 和 [TxtParser.spaceForFts] 配对——索引和查询必须用同一个函数处理。
     */
    private fun ftsRowsOf(
        bookId: String,
        idx: Int,
        title: String,
        content: String,
        rules: List<ReplaceRule> = emptyList(),
    ): List<ChapterFtsEntity> {
        val rt = ReplaceRules.apply(title, ReplaceRules.SCOPE_INDEX, rules)
        val rc = ReplaceRules.apply(content, ReplaceRules.SCOPE_INDEX, rules)
        val out = ArrayList<ChapterFtsEntity>(64)
        out += ChapterFtsEntity(bookId, idx, -1, TxtParser.spaceForFts(rt), rt)
        val sents = TxtParser.splitSentences(rc)
        for ((i, sent) in sents.withIndex()) {
            if (sent.isNotBlank()) out += ChapterFtsEntity(bookId, idx, i, TxtParser.spaceForFts(sent), sent)
        }
        return out
    }

    /**
     * 索引兜底 + 规则变更重建：没索引、或索引用的规则版本对不上当前，
     * 就删了重建（先删后建：中途被杀下次进来重新删建，可断点续跑）。
     * chapterContent 是一章一查，开销和当初导入另一遍流式相当，只在需要时跑。
     */
    suspend fun ensureFts(bookId: String) {
        val rulesV = rulesVersion()
        val applied = dao.book(bookId)?.ftsRulesV ?: ""
        if (dao.ftsRowCount(bookId) > 0 && applied == rulesV) return
        val rules = replaceRules()
        dao.deleteFtsOfBook(bookId)
        val count = dao.chapterCount(bookId)
        if (count <= 0) {
            dao.updateBookFtsRulesV(bookId, rulesV)
            return
        }
        val batch = ArrayList<ChapterFtsEntity>(512)
        for (i in 0 until count) {
            val content = dao.chapterContent(bookId, i) ?: continue
            val title = dao.chapterTitle(bookId, i) ?: ""
            batch += ftsRowsOf(bookId, i, title, content, rules)
            if (batch.size >= 512) {
                dao.insertFts(batch.toList())
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) dao.insertFts(batch)
        dao.updateBookFtsRulesV(bookId, rulesV)
    }

    /**
     * 全书搜索走倒排索引：毫秒级，不再逐章读盘。返回 (章, 句, 片段)。
     * 索引建在规则后的文本上；查询先过同一套规则再按脚本转写，
     * 两种写法都查一遍按 (章, 句) 去重（多一次毫秒级查询，无感）。
     */
    suspend fun searchFts(bookId: String, rawQuery: String, limit: Int = 200): List<FtsHit> {
        val script = dao.book(bookId)?.script ?: ScriptConverter.ORIG
        val ruled = ReplaceRules.apply(rawQuery, ReplaceRules.SCOPE_INDEX, replaceRules())
        val queries = ScriptConverter.queryVariants(ruled, script)
            .mapNotNull { TxtParser.buildFtsQuery(it) }
            .distinct()
        if (queries.isEmpty()) return emptyList()
        val seen = HashSet<Pair<Int, Int>>()
        val out = ArrayList<FtsHit>()
        for (match in queries) {
            if (out.size >= limit) break
            val rows = runCatching { dao.searchFts(bookId, match, limit) }.getOrDefault(emptyList())
            for (row in rows) {
                val key = row.idx to row.sent.coerceAtLeast(0)
                if (seen.add(key)) {
                    out.add(
                        FtsHit(
                            chapter = row.idx,
                            // 标题行 sent = -1：跳到该章第 0 句
                            sentence = row.sent.coerceAtLeast(0),
                            snippet = row.snippet,
                        )
                    )
                }
            }
        }
        return out
    }

    /**
     * 导出整本纯文本：标题 + 正文拼回 txt，写进 App 缓存目录。
     * 无正文返回 null；文件名里的非法字符已替换。
     */
    suspend fun exportBookTxt(bookId: String): File? = withContext(Dispatchers.IO) {
        val meta = readMeta(bookId) ?: return@withContext null
        if (meta.chapterCount <= 0) return@withContext null
        val sb = StringBuilder()
        for (i in 0 until meta.chapterCount) {
            val title = dao.chapterTitle(bookId, i) ?: "第${i + 1}章"
            val content = dao.chapterContent(bookId, i).orEmpty()
            if (i > 0) sb.append("\n\n")
            sb.append(title).append('\n').append(content.trim())
        }
        if (sb.isEmpty()) return@withContext null
        val safeName = meta.name.take(60).filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == ' ' }.ifBlank { bookId }
        val out = File(ctx.cacheDir, "export/$safeName.txt")
        runCatching {
            out.parentFile?.mkdirs()
            out.writeText(sb.toString())
        }.getOrNull() ?: return@withContext null
        if (out.length() <= 0) {
            runCatching { out.delete() }
            return@withContext null
        }
        out
    }

    /**
     * 读一章：标题 + 正文（懒加载，一次只读一章）。
     * 按本书的 script 设置做简繁转换：显示、朗读、后台合成都走这里，
     * 组界自然一致；库里永远存原文，索引也建在原文上。
     */
    suspend fun readChapter(bookId: String, index: Int): HearChapter? {
        val content = dao.chapterContent(bookId, index) ?: return null
        val title = dao.chapterTitle(bookId, index) ?: "第 ${index + 1} 章"
        val script = dao.book(bookId)?.script ?: ScriptConverter.ORIG
        if (script != ScriptConverter.ORIG) {
            return HearChapter(
                index,
                ScriptConverter.convert(title, script),
                ScriptConverter.convert(content, script),
            )
        }
        return HearChapter(index, title, content)
    }


    // ---------------- 签名 / 完成标记 ----------------

    /** 该章当前记录的音频签名（代表里面音频是什么引擎/组大小生成的） */
    suspend fun audioSig(bookId: String, chapter: Int): String? =
        dao.audioChapterSignature(bookId, chapter)

    /**
     * 开始生成某章前的准备：按签名分桶存放，多音色/多引擎共存，互不覆盖。
     * 同一签名第二次进来直接续传（返回 false）；签名变了换新桶从头开始（返回 true），
     * 旧桶的文件原地保留，切回旧音色时不用重新合成。
     * 组元信息跟着签名一起作废（库里只记当前签名的组），避免旧组的 s0/s1 对新音频生效。
     * @return true = 换桶从头开始；false = 可以直接续传
     */
    suspend fun beginChapterAudio(bookId: String, chapter: Int, sig: String): Boolean {
        bumpAudioGeneration()
        if (audioSig(bookId, chapter) == sig) return false
        bucketDir(bookId, chapter, bucketFor(sig)).mkdirs()
        // 组元信息跟着签名一起作废，避免旧组的 s0/s1 对新音频生效
        resetChapterAudioRows(bookId, chapter)
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, signature = sig,
                done = false, updatedAt = System.currentTimeMillis(),
            )
        )
        HearBookLog.info("音频", "第 ${chapter + 1} 章签名变化，换桶：${bucketFor(sig)}")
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
     * bytes 按本桶文件实际大小写（同章别的桶不影响这一桶的统计）。
     */
    suspend fun writeGroups(bookId: String, chapter: Int, groups: List<GroupMeta>, bucket: String) {
        if (groups.isEmpty()) return
        val rows = ArrayList<AudioGroupEntity>(groups.size)
        for (g in groups) {
            rows += AudioGroupEntity(
                bookId = bookId, idx = chapter, g = g.g, s0 = g.s0, s1 = g.s1,
                chars = g.chars, durMs = g.durMs,
                bytes = resolvedGroupFile(bookId, chapter, g.g, bucket).length(),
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
        // 一次列目录拿到本桶文件，不再逐组 open 读头。
        // WAV 都是先写 .tmp 再 rename，出现的 .wav 必然是完整的。
        // 别桶的文件不管（别的音色/引擎的，混进来会串音）。
        val existing = bucketDir(bookId, chapter, bucketFor(sig)).listFiles()
            ?.asSequence()
            ?.filter {
                val ext = it.extension.lowercase()
                it.isFile && (ext == "m4a" || ext == "wav")
            }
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
        // 按章列一次 touch 索引，不再按章 N+1 轮询；
        // 大小直接递归统计磁盘（多桶共存，库内 bytes 只记了当前桶，会漏算）。
        val touches = dao.audioChapterTouches(bookId)
        if (touches.isEmpty()) return emptyList()
        val out = ArrayList<PoolEntry>(touches.size)
        for (t in touches) {
            val dir = audioDir(bookId, t.idx)
            if (!dir.isDirectory) continue
            out += PoolEntry(t.idx, if (t.updatedAt > 0) t.updatedAt else dir.lastModified(), dirBytes(dir))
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
        resetChapterAudioRows(bookId, chapter)
        dao.deleteAudioProgressOfChapter(bookId, chapter)
        deleteTree(audioDir(bookId, chapter))
        bumpAudioGeneration()
    }

    suspend fun clearAudio(bookId: String) {
        clearAudioRows(bookId)
        dao.deleteAudioProgressOfBook(bookId)
        for (f in bookDir(bookId).listFiles().orEmpty()) {
            if (f.name.startsWith("a")) deleteTree(f)
        }
        bumpAudioGeneration()
    }
}

/** 导入未完成（进程被杀）的书：chapterCount 还是 0，不进书架 */
internal fun com.github.maplesukid.database.entities.hearbook.BookEntity.isCompleteBook(): Boolean =
    chapterCount > 0

internal fun bookNameFromUri(context: Context, uri: android.net.Uri): String? {
    // SAF 的 lastPathSegment 常常是 msf:1000000123 这类 ID，必须查 DISPLAY_NAME
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)?.substringBeforeLast('.')?.trim()
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    val s = uri.lastPathSegment ?: return null
    val name = s.substringAfterLast('/').substringBefore('?')
    if (name.isBlank()) return null
    return name.substringBeforeLast('.').ifBlank { name }
}
