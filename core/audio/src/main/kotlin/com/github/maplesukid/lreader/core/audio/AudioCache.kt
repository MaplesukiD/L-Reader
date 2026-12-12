package com.github.maplesukid.lreader.core.audio

import android.content.Context
import com.github.maplesukid.lreader.core.data.api.AudioChapterState
import com.github.maplesukid.lreader.core.data.api.AudioGroupMeta
import com.github.maplesukid.lreader.core.data.api.AudioMetadataStore
import com.github.maplesukid.lreader.core.model.book.BookId
import java.io.File

/**
 * File layout owner for generated audio. Database metadata lives in
 * [AudioMetadataStore]; this class owns bucket paths, sentence-start sidecars and
 * cleanup. No UI/session types.
 */
class AudioCache(
    context: Context,
    private val metadata: AudioMetadataStore,
) {
    private val root = File(context.applicationContext.filesDir, "audio").apply { mkdirs() }

    @Volatile
    private var generation = 0

    fun generation(): Int = generation

    private fun bumpGeneration() {
        generation++
    }

    fun bookDir(bookId: String): File = File(root, bookId).apply { mkdirs() }

    fun chapterDir(bookId: String, chapter: Int): File =
        File(bookDir(bookId), "a$chapter").apply { mkdirs() }

    fun bucketDir(bookId: String, chapter: Int, signature: String): File =
        File(chapterDir(bookId, chapter), bucketFor(signature)).apply { mkdirs() }

    fun groupFile(bookId: String, chapter: Int, group: Int, signature: String): File {
        val dir = bucketDir(bookId, chapter, signature)
        val m4a = File(dir, "$group.m4a")
        if (m4a.isFile) return m4a
        return File(dir, "$group.wav")
    }

    fun sentenceStartsFile(bookId: String, chapter: Int, group: Int, signature: String): File =
        File(bucketDir(bookId, chapter, signature), "$group.starts")

    fun readSentenceStarts(bookId: String, chapter: Int, group: Int, signature: String): IntArray? {
        val f = sentenceStartsFile(bookId, chapter, group, signature)
        if (!f.isFile) return null
        return runCatching {
            f.readText().trim().split(',').filter { it.isNotBlank() }.map { it.trim().toInt() }.toIntArray()
        }.getOrNull()
    }

    fun writeSentenceStarts(
        bookId: String,
        chapter: Int,
        group: Int,
        signature: String,
        starts: IntArray,
    ) {
        val f = sentenceStartsFile(bookId, chapter, group, signature)
        val tmp = File(f.parentFile, "${f.name}.${System.nanoTime()}.tmp")
        tmp.writeText(starts.joinToString(","))
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    fun newestBucket(bookId: String, chapter: Int): String? =
        chapterDir(bookId, chapter).listFiles()
            ?.filter { it.isDirectory }
            ?.maxByOrNull { it.lastModified() }
            ?.name

    fun existingGroups(bookId: String, chapter: Int, signature: String): Set<Int> =
        bucketDir(bookId, chapter, signature).listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("m4a", "wav") }
            ?.mapNotNull { it.nameWithoutExtension.toIntOrNull() }
            ?.toSet()
            ?: emptySet()

    suspend fun beginChapter(bookId: BookId, chapter: Int, signature: String, now: Long): Boolean =
        metadata.beginChapter(bookId, chapter, signature, now)

    suspend fun state(bookId: BookId, chapter: Int): AudioChapterState? =
        metadata.chapter(bookId, chapter)

    suspend fun markReady(bookId: BookId, chapter: Int, signature: String, now: Long) {
        metadata.markReady(bookId, chapter, signature, now)
        bumpGeneration()
    }

    suspend fun touchChapter(bookId: String, chapter: Int) {
        metadata.touchChapter(BookId(bookId), chapter, System.currentTimeMillis())
    }

    /** LRU eviction with current/read-ahead chapters protected. */
    suspend fun enforcePool(
        bookId: String,
        protectCurrent: Int,
        protectUntil: Int,
        maxChapters: Int,
    ) {
        if (maxChapters <= 0) return
        val id = BookId(bookId)
        val touches = metadata.touches(id)
        if (touches.size <= maxChapters) return
        val protected = buildSet {
            if (protectCurrent >= 0) add(protectCurrent)
            if (protectCurrent >= 0 && protectUntil >= protectCurrent) {
                for (ch in protectCurrent..protectUntil) add(ch)
            }
        }
        val removable = touches
            .asSequence()
            .filterNot { it.chapterIndex in protected }
            .sortedBy { it.updatedAtEpochMillis }
            .toList()
        var remaining = touches.size
        for (row in removable) {
            if (remaining <= maxChapters) break
            clearChapter(id, row.chapterIndex)
            remaining--
        }
    }

    /** Compatibility facade used while the scheduler migrates. */
    suspend fun beginChapterAudio(bookId: String, chapter: Int, signature: String): Boolean =
        metadata.beginChapter(BookId(bookId), chapter, signature, System.currentTimeMillis())

    suspend fun isChapterReady(bookId: String, chapter: Int, signature: String): Boolean {
        val state = metadata.chapter(BookId(bookId), chapter) ?: return false
        return state.done && state.signature == signature
    }

    suspend fun markChapterReady(bookId: String, chapter: Int, signature: String) {
        metadata.markReady(BookId(bookId), chapter, signature, System.currentTimeMillis())
    }

    suspend fun readGroups(bookId: String, chapter: Int): List<AudioGroupMeta>? =
        metadata.chapter(BookId(bookId), chapter)?.groups?.takeIf { it.isNotEmpty() }

    suspend fun writeGroups(
        bookId: String,
        chapter: Int,
        groups: List<AudioGroupMeta>,
        bucket: String,
    ) {
        metadata.saveGroups(
            BookId(bookId),
            chapter,
            groups.map { g ->
                val f = resolvedGroupFile(bookId, chapter, g.index, bucket)
                g.copy(bytes = if (f.isFile) f.length() else 0L)
            },
        )
        bumpGeneration()
    }

    fun resolvedGroupFile(bookId: String, chapter: Int, group: Int, bucket: String): File {
        val dir = File(chapterDir(bookId, chapter), bucket)
        val m4a = File(dir, "$group.m4a")
        return if (m4a.isFile) m4a else File(dir, "$group.wav")
    }

    suspend fun clearChapter(bookId: BookId, chapter: Int) {
        metadata.deleteChapter(bookId, chapter)
        chapterDir(bookId.value, chapter).deleteRecursively()
        bumpGeneration()
    }

    suspend fun clearBook(bookId: BookId) {
        metadata.deleteBook(bookId)
        bookDir(bookId.value).deleteRecursively()
        bumpGeneration()
    }

    data class CachedChapterAudio(
        val bookId: String,
        val chapter: Int,
        val count: Int,
        val bytes: Long,
    )

    private fun modelBucketPrefixes(modelId: String): List<String> {
        val ids = when (modelId) {
            "baker_female" -> listOf(
                "baker_female", "melo", "xiaoya_female", "matcha_female", "kokoro_female", "kokoro_v1_1", "kokoro",
            )
            "chaowen_male" -> listOf("chaowen_male", "wnj_male", "kokoro_male")
            else -> listOf(modelId)
        }
        return ids.map { "${it}_" }
    }

    fun modelAudioBytes(modelId: String): Long {
        if (modelId == "system" || modelId.isBlank()) return 0L
        val prefixes = modelBucketPrefixes(modelId)
        var sum = 0L
        for (book in root.listFiles().orEmpty()) {
            if (!book.isDirectory) continue
            for (chDir in book.listFiles().orEmpty()) {
                if (!chDir.isDirectory || !chDir.name.startsWith("a")) continue
                for (bucket in chDir.listFiles().orEmpty()) {
                    if (bucket.isDirectory && prefixes.any { bucket.name.startsWith(it) }) {
                        sum += dirBytes(bucket)
                    }
                }
            }
        }
        return sum
    }

    suspend fun clearModelAudio(modelId: String) {
        if (modelId == "system" || modelId.isBlank()) return
        val prefixes = modelBucketPrefixes(modelId)
        for (book in root.listFiles().orEmpty()) {
            if (!book.isDirectory) continue
            val bid = book.name
            for (chDir in book.listFiles().orEmpty()) {
                if (!chDir.isDirectory || !chDir.name.startsWith("a")) continue
                val ch = chDir.name.removePrefix("a").toIntOrNull() ?: continue
                var removed = false
                for (bucket in chDir.listFiles().orEmpty()) {
                    if (bucket.isDirectory && prefixes.any { bucket.name.startsWith(it) }) {
                        bucket.deleteRecursively()
                        removed = true
                    }
                }
                if (removed) {
                    val sigModel = metadata.chapter(BookId(bid), ch)?.signature?.substringBefore('|')
                    if (sigModel != null && prefixes.any { "${sigModel}_" == it }) {
                        metadata.deleteChapter(BookId(bid), ch)
                    }
                    if (chDir.listFiles().isNullOrEmpty()) chDir.deleteRecursively()
                }
            }
        }
        bumpGeneration()
    }

    suspend fun clearAll() {
        for (book in root.listFiles().orEmpty()) {
            if (!book.isDirectory) continue
            metadata.deleteBook(BookId(book.name))
            book.deleteRecursively()
        }
        bumpGeneration()
    }

    fun listCachedChapters(): List<CachedChapterAudio> {
        val out = ArrayList<CachedChapterAudio>()
        for (book in root.listFiles().orEmpty()) {
            if (!book.isDirectory) continue
            val bid = book.name
            for (chDir in book.listFiles().orEmpty()) {
                if (!chDir.isDirectory || !chDir.name.startsWith("a")) continue
                val ch = chDir.name.removePrefix("a").toIntOrNull() ?: continue
                val files = chDir.walkTopDown().filter {
                    it.isFile && it.extension.lowercase() in setOf("m4a", "wav")
                }.toList()
                if (files.isNotEmpty()) {
                    out += CachedChapterAudio(
                        bookId = bid,
                        chapter = ch,
                        count = files.size,
                        bytes = files.sumOf { it.length() },
                    )
                }
            }
        }
        return out.sortedWith(compareBy({ it.bookId }, { it.chapter }))
    }

    fun totalBytes(): Long = dirBytes(root)

    private fun dirBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        /** Bucket name derived only from the content signature, never from a raw path. */
        fun bucketFor(signature: String): String {
            fun safe(s: String): String =
                s.ifBlank { "x" }.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(48)

            val p = signature.split('|')
            if (p.size < 8) return safe(signature)
            return buildString {
                append(safe(p[0])); append('_')
                append(safe(p[1])); append('_')
                append(p[2].toIntOrNull() ?: 0); append('_')
                append(p[3].toIntOrNull() ?: 0); append('_')
                append(p[4].toIntOrNull() ?: 0); append('_')
                append(p[5].toIntOrNull() ?: 0); append('_')
                append(safe(p[6])); append('_')
                append(p[7].toIntOrNull() ?: 0)
                if (p.size > 8) append('_').append(safe(p[8]))
                if (p.size > 9) append('_').append(safe(p[9]))
            }
        }
    }
}
