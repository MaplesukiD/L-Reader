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
        if (audioSig(bookId, chapter) == sig) return false
        storage.bucketDir(bookId, chapter, HearBookRepository.bucketFor(sig)).mkdirs()
        resetChapterAudioRows(bookId, chapter)
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, signature = sig,
                done = false, updatedAt = System.currentTimeMillis(),
            )
        )
        HearBookLog.info("音频", "第 ${chapter + 1} 章签名变化，换桶：${HearBookRepository.bucketFor(sig)}")
        return true
    }

    suspend fun isChapterReady(bookId: String, chapter: Int, sig: String): Boolean {
        val e = dao.audioChapter(bookId, chapter) ?: return false
        return e.done && e.signature == sig
    }

    suspend fun markChapterReady(bookId: String, chapter: Int, sig: String) {
        bumpGeneration()
        dao.upsertAudioChapter(
            AudioChapterEntity(
                bookId = bookId, idx = chapter, signature = sig,
                done = true, updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun readGroups(bookId: String, chapter: Int): List<GroupMeta>? {
        val rows = dao.audioGroups(bookId, chapter)
        if (rows.isEmpty()) return null
        return rows.map { GroupMeta(g = it.g, s0 = it.s0, s1 = it.s1, chars = it.chars, durMs = it.durMs) }
    }

    suspend fun writeGroups(bookId: String, chapter: Int, groups: List<GroupMeta>, bucket: String) {
        if (groups.isEmpty()) return
        val rows = ArrayList<AudioGroupEntity>(groups.size)
        for (g in groups) {
            rows += AudioGroupEntity(
                bookId = bookId, idx = chapter, g = g.g, s0 = g.s0, s1 = g.s1,
                chars = g.chars, durMs = g.durMs,
                bytes = storage.resolvedGroupFile(bookId, chapter, g.g, bucket).length(),
            )
        }
        dao.upsertAudioGroups(rows)
    }

    suspend fun loadChapterAudio(bookId: String, chapter: Int, sig: String): HearBookRepository.ChapterAudioInfo {
        val empty = HearBookRepository.ChapterAudioInfo(emptyList(), 0)
        if (sig.isEmpty()) return empty
        if (audioSig(bookId, chapter) != sig) return empty
        val metas = readGroups(bookId, chapter) ?: return empty
        val existing = storage.bucketDir(bookId, chapter, HearBookRepository.bucketFor(sig)).listFiles()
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

    private data class PoolEntry(val ch: Int, val touch: Long, val size: Long)

    private suspend fun poolEntries(bookId: String): List<PoolEntry> {
        val touches = dao.audioChapterTouches(bookId)
        if (touches.isEmpty()) return emptyList()
        val out = ArrayList<PoolEntry>(touches.size)
        for (t in touches) {
            val dir = storage.audioDir(bookId, t.idx)
            if (!dir.isDirectory) continue
            out += PoolEntry(t.idx, if (t.updatedAt > 0) t.updatedAt else dir.lastModified(), storage.dirBytes(dir))
        }
        return out
    }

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
            storage.deleteTree(storage.audioDir(bookId, e.ch))
            count--
            bytes -= e.size
            HearBookLog.info("池", "清理第 ${e.ch + 1} 章音频（${e.size / 1024}KB）")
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
