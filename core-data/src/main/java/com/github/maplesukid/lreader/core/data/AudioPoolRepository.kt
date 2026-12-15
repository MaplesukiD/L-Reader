package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioGroupEntity
import com.github.maplesukid.database.dao.HearBookDao

/**
 * 章节音频签名、组元信息持久化与 LRU 音频池淘汰协作者。
 */
internal class AudioPoolRepository(
    private val daoProvider: () -> HearBookDao,
    private val storage: HearBookAudioStorage,
    private val bumpGeneration: () -> Unit,
) {
    private val dao get() = daoProvider()

    suspend fun audioSig(bookId: String, chapter: Int): String? =
        dao.audioChapterSignature(bookId, chapter)

    suspend fun beginChapterAudio(bookId: String, chapter: Int, sig: String): Boolean {
        bumpGeneration()
        val bucket = HearBookRepository.bucketFor(sig)
        if (dao.audioChapterSignature(bookId, chapter, bucket) == sig) return false
        storage.bucketDir(bookId, chapter, bucket).mkdirs()
        // 多音色共存：仅重置本桶记录，绝不删除同章其他音色/角色桶的音频与索引
        dao.deleteAudioGroupsOfBucket(bookId, chapter, bucket)
        dao.deleteAudioChapterBucket(bookId, chapter, bucket)
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, bucket = bucket, signature = sig,
                done = false, updatedAt = System.currentTimeMillis(),
            )
        )
        HearBookLog.info("音频", "第 ${chapter + 1} 章新增音色桶：$bucket")
        return true
    }

    suspend fun isChapterReady(bookId: String, chapter: Int, sig: String): Boolean {
        val bucket = HearBookRepository.bucketFor(sig)
        val e = dao.audioChapter(bookId, chapter, bucket) ?: return false
        return e.done && e.signature == sig
    }

    suspend fun markChapterReady(bookId: String, chapter: Int, sig: String) {
        bumpGeneration()
        val bucket = HearBookRepository.bucketFor(sig)
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, bucket = bucket, signature = sig,
                done = true, updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun readGroups(bookId: String, chapter: Int): List<GroupMeta>? {
        val newest = storage.newestBucket(bookId, chapter)
        val rows = if (newest != null) dao.audioGroups(bookId, chapter, newest) else dao.audioGroups(bookId, chapter)
        if (rows.isEmpty()) return null
        return rows.map { GroupMeta(g = it.g, s0 = it.s0, s1 = it.s1, chars = it.chars, durMs = it.durMs) }
    }

    suspend fun readGroups(bookId: String, chapter: Int, bucket: String): List<GroupMeta>? {
        val rows = dao.audioGroups(bookId, chapter, bucket)
        if (rows.isEmpty()) return null
        return rows.map { GroupMeta(g = it.g, s0 = it.s0, s1 = it.s1, chars = it.chars, durMs = it.durMs) }
    }

    suspend fun writeGroups(bookId: String, chapter: Int, groups: List<GroupMeta>, bucket: String) {
        if (groups.isEmpty()) return
        val rows = ArrayList<AudioGroupEntity>(groups.size)
        for (g in groups) {
            rows += AudioGroupEntity(
                bookId = bookId, idx = chapter, bucket = bucket, g = g.g, s0 = g.s0, s1 = g.s1,
                chars = g.chars, durMs = g.durMs,
                bytes = storage.resolvedGroupFile(bookId, chapter, g.g, bucket).length(),
            )
        }
        dao.upsertAudioGroups(rows)
    }

    suspend fun loadChapterAudio(bookId: String, chapter: Int, sig: String): HearBookRepository.ChapterAudioInfo {
        val empty = HearBookRepository.ChapterAudioInfo(emptyList(), 0)
        if (sig.isEmpty()) return empty
        val bucket = HearBookRepository.bucketFor(sig)
        if (dao.audioChapterSignature(bookId, chapter, bucket) != sig) return empty
        val metas = readGroups(bookId, chapter, bucket) ?: return empty
        val existing = storage.bucketDir(bookId, chapter, bucket).listFiles()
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
        return HearBookRepository.ChapterAudioInfo(metas, generated, existing)
    }

    suspend fun touchChapter(bookId: String, chapter: Int) {
        if (!storage.audioDir(bookId, chapter).isDirectory) return
        val row = dao.audioChapter(bookId, chapter) ?: return
        dao.upsertAudioChapter(row.copy(updatedAt = System.currentTimeMillis()))
    }

    private data class BucketPoolEntry(
        val bookId: String,
        val ch: Int,
        val bucket: String,
        val touch: Long,
        val size: Long,
    )

    private suspend fun globalBucketEntries(): List<BucketPoolEntry> {
        val rows = dao.allAudioChapterBuckets()
        if (rows.isEmpty()) return emptyList()
        val out = ArrayList<BucketPoolEntry>(rows.size)
        for (r in rows) {
            val dir = storage.bucketDir(r.bookId, r.idx, r.bucket)
            if (!dir.isDirectory) continue
            val touch = if (r.updatedAt > 0L) r.updatedAt else dir.lastModified()
            out += BucketPoolEntry(r.bookId, r.idx, r.bucket, touch, storage.dirBytes(dir))
        }
        return out
    }

    /**
     * 按 (bookId, chapter, bucket) 细粒度 LRU 淘汰：
     * - 保护区：当前书在 protectFrom..protectTo 内且为当前音色桶（protectBucket）绝不删除；
     * - 淘汰优先级：
     *   0) 当前书的非当前音色旧桶（最久未用先删）；
     *   1) 其他书的历史桶（最久未用先删）；
     *   2) 当前书的历史桶（最久未用先删）；
     * - 触发条件：当前书总桶数 > maxChapters，或当前书占用 > maxBytes，或全局总占用 > maxGlobalBytes（默认 500MB）。
     */
    suspend fun enforcePool(
        bookId: String,
        protectFrom: Int,
        protectTo: Int,
        maxChapters: Int = 20,
        maxBytes: Long = 300L * 1024 * 1024,
        protectBucket: String = "",
        maxGlobalBytes: Long = 500L * 1024 * 1024,
    ) {
        val all = globalBucketEntries()
        if (all.isEmpty()) return
        var globalBytes = all.sumOf { it.size }
        var bookCount = all.count { it.bookId == bookId }
        var bookBytes = all.filter { it.bookId == bookId }.sumOf { it.size }
        if (bookCount <= maxChapters && bookBytes <= maxBytes && globalBytes <= maxGlobalBytes) return

        val ordered = all.sortedWith(
            compareBy<BucketPoolEntry> { e ->
                when {
                    e.bookId == bookId && protectBucket.isNotEmpty() && e.bucket != protectBucket -> 0
                    e.bookId != bookId -> 1
                    else -> 2
                }
            }.thenBy { it.touch }
        )

        for (e in ordered) {
            val needBookTrim = bookCount > maxChapters || bookBytes > maxBytes
            val needGlobalTrim = globalBytes > maxGlobalBytes
            if (!needBookTrim && !needGlobalTrim) break
            // 若仅单书超限（全局未超限），只清理当前书的桶
            if (!needGlobalTrim && e.bookId != bookId) continue
            // 保护当前正在听与预缓冲的当前音色桶
            val isProtected = e.bookId == bookId &&
                e.ch in protectFrom..protectTo &&
                (protectBucket.isEmpty() || e.bucket == protectBucket)
            if (isProtected) continue

            dao.deleteAudioGroupsOfBucket(e.bookId, e.ch, e.bucket)
            dao.deleteAudioChapterBucket(e.bookId, e.ch, e.bucket)
            val bDir = storage.bucketDir(e.bookId, e.ch, e.bucket)
            storage.deleteTree(bDir)
            val chDir = storage.audioDir(e.bookId, e.ch)
            if (chDir.isDirectory && chDir.listFiles().isNullOrEmpty()) chDir.delete()

            globalBytes -= e.size
            if (e.bookId == bookId) {
                bookCount--
                bookBytes -= e.size
            }
            HearBookLog.info("池", "LRU清理桶 ${e.bookId.take(6)}/第${e.ch + 1}章/${e.bucket.take(18)}（${e.size / 1024}KB）")
        }
    }

    suspend fun resetChapterAudioRows(bookId: String, chapter: Int) {
        dao.deleteAudioGroupsOfChapter(bookId, chapter)
        dao.deleteAudioChapter(bookId, chapter)
    }

    suspend fun clearAudioRows(bookId: String) {
        dao.deleteAudioGroupsOfBook(bookId)
        dao.deleteAudioChaptersOfBook(bookId)
    }

    suspend fun clearChapterAudio(bookId: String, chapter: Int) {
        resetChapterAudioRows(bookId, chapter)
        dao.deleteAudioProgressOfChapter(bookId, chapter)
        storage.deleteTree(storage.audioDir(bookId, chapter))
        bumpGeneration()
    }

    suspend fun clearAudio(bookId: String) {
        clearAudioRows(bookId)
        dao.deleteAudioProgressOfBook(bookId)
        for (f in storage.bookDir(bookId).listFiles().orEmpty()) {
            if (f.name.startsWith("a")) storage.deleteTree(f)
        }
        bumpGeneration()
    }
}
