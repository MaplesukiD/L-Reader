package com.github.maplesukid.lreader.hearbook.audio

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 组级播放器：一组一个 wav，边合成边 append 进播放列表。
 * 所有 ExoPlayer 操作都塞到主线程队列，调用顺序即执行顺序。
 * 带音频焦点 + 拔耳机自动暂停，不会再和别的 App 抢声音。
 *
 * 播放列表是持久的：切章不再 clear + 重建，而是按章保留条目段，
 * 切章 = 找到该章的段 + seek 过去。旧章的条目由 trimExcept 按需淘汰
 * （只删文件，不删正在播的条目；播到空列表时自动重新 prepare）。
 * 条目 id 形如 "B{bookId}C{chapter}G{group}"，同一章共享前缀，可按章查找。
 */
class HearBookPlayer(context: Context) {

    companion object {
        data class MediaIdInfo(
            val bookId: String,
            val chapter: Int,
            val group: Int,
            val tag: String = "",
        )

        /** 条目 id：同一章共享 "B{bid}C{ch}G" 前缀；jump 首包/尾包分别带 L/T 后缀 */
        fun mediaIdFor(bookId: String, chapter: Int, group: Int, tag: String = "") =
            "B${bookId}C${chapter}G${group}$tag"

        fun keyOf(bookId: String, chapter: Int) = "B${bookId}C${chapter}G"

        /** 整章合并条目 id：和同章组条目共享前缀，按章查找/删除同样命中 */
        fun mergedIdFor(bookId: String, chapter: Int) = keyOf(bookId, chapter) + "M"

        /** 整章合并条目的组号：不是真组号，位置按前缀和翻译 */
        const val GROUP_MERGED = -1

        private val MEDIA_ID_RE = Regex("^B(.*)C(\\d+)G(M|\\d+)([LT]\\d*)?$")

        fun parseMediaIdWithTag(mediaId: String): MediaIdInfo? {
            val m = MEDIA_ID_RE.matchEntire(mediaId) ?: return null
            val rawG = m.groupValues[3]
            val g = if (rawG == "M") GROUP_MERGED else rawG.toInt()
            val tag = if (rawG == "M") "" else m.groupValues[4]
            return MediaIdInfo(m.groupValues[1], m.groupValues[2].toInt(), g, tag)
        }

        /**
         * 从条目 id 反解出 (bookId, chapter, group)，格式不对返回 null。
         * 整章合并条目解出 group = [GROUP_MERGED]。
         */
        fun parseMediaId(mediaId: String): Triple<String, Int, Int>? =
            parseMediaIdWithTag(mediaId)?.let { Triple(it.bookId, it.chapter, it.group) }
    }

    private val ctx = context.applicationContext
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: ExoPlayer? = null
    private var pollJob: Job? = null
    private var needPrepare = true

    /** 当前章在播放列表中的起始下标；相对组号 + 它 = 绝对条目下标 */
    private var chapterBase = 0

    /** 当前章对应的起始组号（playBase），用 mediaId 反算相对组号，不因跳段首尾拆分漂移 */
    private var chapterStartGroup = 0

    /** 当前章 key（mediaId 前缀）；切入别的章的条目时触发 onChapterBoundary */
    private var currentKey: String? = null

    /**
     * 整章合并模式：当前章是单个条目播整章（通知栏进度条 natural 章粒度）。
     * [mergedPrefix] 是各组起始毫秒前缀和（长度 = 组数），位置翻译全走它；
     * 为空表示分组模式。chapterBase 在合并模式下恒指向这个单条目的下标。
     */
    private var mergedKey: String? = null
    private var mergedPrefix: IntArray = IntArray(0)
    /** 合并模式下的起始组号（对应 playBase），对外 _curGroup 仍保持相对组号语义 */
    private var mergedBase = 0
    /** 合并模式下上次发出的相对组号（轮询翻译位置，跨组才调 onGroupChanged 存收听进度） */
    private var lastMergedGroup = 0

    /**
     * 当前章总组数（Session 在开章时通过 setter 传进来）。
     * 章末判定走组粒度：最后一组播完即章末，不再看播放列表顺序。
     */
    @Volatile
    private var chapterTotalGroups: Int = 0

    @Volatile
    private var jumpPendingGroup: Int = -1

    fun setChapterTotalGroups(n: Int) {
        chapterTotalGroups = n.coerceAtLeast(0)
    }

    /** 标记某组正在流式追加跳播尾包（T0/T1…），未收尾前播完 L/中间 T 不算章末 */
    fun setJumpGroupPending(group: Int) {
        jumpPendingGroup = group
    }

    fun clearJumpGroupPending(group: Int) {
        if (jumpPendingGroup == group) jumpPendingGroup = -1
    }

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing

    private val _curGroup = MutableStateFlow(0)
    val curGroup: StateFlow<Int> = _curGroup

    /** 当前条目标记（"" 整段 / "L" 跳播极速首包 / "T" 跳播衔接尾包） */
    private val _curTag = MutableStateFlow("")
    val curTag: StateFlow<String> = _curTag

    /** 当前组内已播毫秒数 */
    private val _positionMs = MutableStateFlow(0)
    val positionMs: StateFlow<Int> = _positionMs

    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed

    /** 本章最后一条播完（后面没有更多条目了） */
    var onEnded: (() -> Unit)? = null

    /** 章中片段提前播完、等待后续分段到达（L 播完等 T，或当前组播完等下一组） */
    var onNeedMoreAudio: (() -> Unit)? = null

    /** 组切换（高亮用）：传的是相对组号（当前章内偏移） */
    var onGroupChanged: ((Int) -> Unit)? = null

    /**
     * 外部暂停（通知栏/锁屏/拔耳机/来电失去焦点）：内部开章/停播调用的 pause 不触发。
     * Session 收到后清掉 pendingSeek/waitingNext，防止合成回来后突然自动出声。
     */
    var onExternalPause: (() -> Unit)? = null

    private var internalPause = false
    private val previewMediaIds = HashSet<String>()

    /**
     * 章节边界：播进了别的章的条目（比如预取章残留、用户没切章）。
     * player 已经先暂停，Session 按 onChapterEnded 同语义接管（开章/连播/停播）。
     * 参数是反解出的 (bookId, chapter)，Session 先校验 bookId 再用。
     */
    var onChapterBoundary: ((bookId: String, chapter: Int) -> Unit)? = null

    /** 播放出错（文件损坏 / 解码失败），别静默 */
    var onError: ((String) -> Unit)? = null

    fun setSpeed(speed: Float) {
        _speed.value = speed
        main.launch { runCatching { player?.setPlaybackSpeed(speed) } }
    }

    /** 音量（睡眠定时渐弱用），0f..1f */
    fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        main.launch { runCatching { player?.volume = v } }
    }

    private fun buildItem(file: File, metadata: MediaMetadata?, mediaId: String): MediaItem =
        MediaItem.Builder()
            .setUri(Uri.fromFile(file))
            .apply {
                if (metadata != null) setMediaMetadata(metadata)
                if (mediaId.isNotEmpty()) setMediaId(mediaId)
            }
            .build()

    /**
     * 按 mediaId 前缀找该章的全部条目下标（调用方保证在主线程调，
     * ExoPlayer 不是线程安全的）。正常总是连续的；乱序追加的漏网之鱼
     * 可能让它碎成几段，调用方按精确下标删，别按首尾跨度删。
     */
    private fun keyIndices(p: ExoPlayer, key: String): List<Int> {
        val out = ArrayList<Int>()
        for (i in 0 until p.mediaItemCount) {
            val id = runCatching { p.getMediaItemAt(i).mediaId }.getOrNull() ?: continue
            if (id.startsWith(key)) out.add(i)
        }
        return out
    }

    private fun removeIndices(p: ExoPlayer, indices: List<Int>) {
        // 从后往前删，下标不漂移
        var s = -1
        var prev = -1
        val ranges = ArrayList<IntRange>()
        for (x in indices.sorted()) {
            if (s < 0) {
                s = x
                prev = x
            } else if (x == prev + 1) {
                prev = x
            } else {
                ranges.add(s..prev)
                s = x
                prev = x
            }
        }
        if (s >= 0) ranges.add(s..prev)
        for (r in ranges.asReversed()) {
            p.removeMediaItems(r.first, r.last + 1)
        }
    }

    /**
     * 生成中的追加：只允许续到尾部。
     * 调度器是单飞的，调用方保证追加的总是当前章；乱序到达说明并发错乱，
     * 直接丢弃（文件已落盘，开章时会按 ensureChapter 补齐）。
     */
    fun appendGenerated(
        key: String,
        group: Int,
        file: File,
        metadata: MediaMetadata? = null,
        tag: String = "",
        isPreview: Boolean = false,
    ) {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                val id = "$key$group$tag"
                if (isPreview) previewMediaIds.add(id) else previewMediaIds.remove(id)
                var addedAt = -1
                if (p.mediaItemCount > 0) {
                    val tailId = p.getMediaItemAt(p.mediaItemCount - 1).mediaId
                    if (tailId == id) return@runCatching
                    if (!tailId.startsWith(key)) {
                        val existing = keyIndices(p, key)
                        if (existing.isNotEmpty()) {
                            // 列表尾部有其他章条目：插在本章最后一条之后，避免丢组导致 readyGroups 虚增
                            addedAt = existing.last() + 1
                            p.addMediaItem(addedAt, buildItem(file, metadata, id))
                        } else {
                            addedAt = p.mediaItemCount
                            p.addMediaItem(buildItem(file, metadata, id))
                        }
                    } else {
                        addedAt = p.mediaItemCount
                        p.addMediaItem(buildItem(file, metadata, id))
                    }
                } else {
                    addedAt = 0
                    p.addMediaItem(buildItem(file, metadata, id))
                }
                if (needPrepare) {
                    p.prepare()
                    needPrepare = false
                } else if (p.playbackState == Player.STATE_ENDED && addedAt >= 0) {
                    // 边合成边播读到末尾提前 ENDED 后，播放头仍停在上一条结尾；
                    // 必须明确 seek 到新追加条目的开头再 prepare/play，否则不会自动切到 T/下一组
                    val curId = runCatching { p.currentMediaItem?.mediaId }.getOrNull().orEmpty()
                    if (curId.startsWith(key) || p.currentMediaItemIndex < addedAt) {
                        p.seekTo(addedAt.coerceIn(0, p.mediaItemCount - 1), 0L)
                        val info = parseMediaIdWithTag(id)
                        _curTag.value = info?.tag.orEmpty()
                        info?.takeIf { it.group != GROUP_MERGED }?.let {
                            _curGroup.value = (it.group - chapterStartGroup).coerceAtLeast(0)
                        }
                        _positionMs.value = 0
                    }
                    p.prepare()
                    if (p.playWhenReady) p.play()
                }
            }
        }
    }

    /**
     * 开章：保证该章条目连续存在，然后定位过去。
     * 只做 ensure + seek，不负责 play：调用方按需再调 play()（单独发帖，
     * 和以前 seek/play 分开发帖的时序一致，避免 ENDED 状态竞态）。
     * 调用方传的 groups 是 playBase 起的连续组（文件已在磁盘），不需要等合成。
     */
    /** 整章合并位置翻译：章内毫秒 → (相对组号, 组内毫秒) */
    private fun mergedGroupAt(positionMs: Long): Pair<Int, Int> {
        val prefix = mergedPrefix
        if (prefix.isEmpty()) return 0 to positionMs.toInt().coerceAtLeast(0)
        var g = prefix.size - 1
        // 组数不多（一般几十），线性从后找比二分好写且足够快
        for (i in prefix.indices) {
            if (positionMs < prefix[i]) {
                g = (i - 1).coerceAtLeast(0)
                break
            }
        }
        return g to (positionMs - prefix[g]).toInt().coerceAtLeast(0)
    }

    private fun clearMerged() {
        mergedKey = null
        mergedPrefix = IntArray(0)
        mergedBase = 0
        lastMergedGroup = 0
    }

    /**
     * 整章合并模式开章：单条目播整章文件。
     * @param prefix 各组起始毫秒前缀和（长度 = 组数），seek/轮询/回调翻译全走它
     * @param startMs 章内起始毫秒（pendingSeek/续播点已由调用方按同一前缀和换算好）
     */
    fun openChapterMerged(
        key: String,
        file: File,
        metadata: MediaMetadata?,
        prefix: List<Int>,
        startMs: Long,
        playBase: Int = 0,
    ) {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                internalPause = true
                p.pause()
                internalPause = false
                // key 本身就是 "B{bid}C{ch}G" 前缀，合并条目 id 直接加 "M"
                val id = key + "M"
                val existing = keyIndices(p, key)
                val start = if (existing.size == 1 &&
                    runCatching { p.getMediaItemAt(existing[0]).mediaId }.getOrNull() == id
                ) {
                    existing.first()
                } else {
                    if (existing.isNotEmpty()) removeIndices(p, existing)
                    val at = p.mediaItemCount
                    p.addMediaItem(buildItem(file, metadata, id))
                    at
                }
                chapterBase = start
                currentKey = key
                mergedKey = key
                mergedPrefix = prefix.toIntArray()
                mergedBase = playBase.coerceAtLeast(0)
                if (p.mediaItemCount > 0 && needPrepare) {
                    p.prepare()
                    needPrepare = false
                }
                val target = start.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0))
                p.seekTo(target, startMs.coerceAtLeast(0L))
                val (g, rel) = mergedGroupAt(startMs)
                lastMergedGroup = g
                _curGroup.value = (g - mergedBase).coerceAtLeast(0)
                _positionMs.value = rel
            }
        }
    }

    fun openChapter(
        key: String,
        groups: List<Pair<Int, File>>,
        metadata: MediaMetadata?,
        startGroup: Int,
        positionMs: Long,
        baseGroup: Int = groups.firstOrNull()?.first ?: 0,
        autoPlay: Boolean = false,
    ) {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                clearMerged()
                previewMediaIds.removeAll { it.startsWith(key) }
                jumpPendingGroup = -1
                if (!autoPlay || groups.isEmpty()) {
                    internalPause = true
                    p.pause()
                    internalPause = false
                }
                chapterStartGroup = baseGroup
                _curTag.value = ""
                val existing = keyIndices(p, key)
                // 快速路径：数量、连续性及首尾 mediaId 均一致才复用（避免 playBase 变化后错用旧组）
                val contiguous = existing.isNotEmpty() && existing.size == groups.size &&
                    existing.zipWithNext().all { (a, b) -> b == a + 1 } &&
                    runCatching {
                        p.getMediaItemAt(existing.first()).mediaId == "$key${groups.first().first}" &&
                            p.getMediaItemAt(existing.last()).mediaId == "$key${groups.last().first}"
                    }.getOrDefault(false)
                val start = if (contiguous) {
                    existing.first()
                } else {
                    // 非复用场景（跳段/换章）：彻底清掉旧条目与残留章节，防止跳转后接续到旧章/旧段音频
                    if (p.mediaItemCount > 0) {
                        p.clearMediaItems()
                        needPrepare = true
                    }
                    if (groups.isNotEmpty()) {
                        p.addMediaItems(groups.map { (g, f) -> buildItem(f, metadata, "$key$g") })
                    }
                    0
                }
                chapterBase = start
                currentKey = key
                if (p.mediaItemCount > 0 && needPrepare) {
                    p.prepare()
                    needPrepare = false
                }
                if (groups.isNotEmpty()) {
                    val target = (start + startGroup.coerceIn(0, groups.size - 1))
                        .coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0))
                    p.seekTo(target, positionMs.coerceAtLeast(0L))
                    _curGroup.value = startGroup
                    _positionMs.value = positionMs.toInt()
                    if (autoPlay && p.mediaItemCount > 0) p.play()
                } else {
                    // 该章一个可播组都没有：位置流清零，播起来再说（resume 会自愈）
                    _curGroup.value = 0
                    _positionMs.value = 0
                }
            }
        }
    }

    /**
     * 删掉一章的全部条目（签名作废/清缓存/停播清理）。
     * 删的是正在播的条目就先暂停；删空后下次加条目时重新 prepare。
     */
    fun dropChapter(key: String) {
        main.launch {
            val p = player ?: return@launch
            runCatching {
                val indices = keyIndices(p, key)
                if (indices.isEmpty()) return@runCatching
                previewMediaIds.removeAll { it.startsWith(key) }
                if (p.currentMediaItemIndex in indices) {
                    internalPause = true
                    p.pause()
                    internalPause = false
                }
                val before = indices.count { it < chapterBase }
                removeIndices(p, indices)
                if (key == currentKey) {
                    currentKey = null
                    chapterBase = 0
                    clearMerged()
                    chapterTotalGroups = 0
                    _curGroup.value = 0
                } else {
                    chapterBase = (chapterBase - before).coerceAtLeast(0)
                }
                if (p.mediaItemCount == 0) needPrepare = true
            }
        }
    }

    /**
     * 只保留这些章的条目，其余删掉。正在播的条目永远保留。
     * 从后往前删，下标不漂移；删完修正 chapterBase。
     */
    fun trimExcept(keep: Set<String>) {
        main.launch {
            val p = player ?: return@launch
            runCatching {
                val playing = p.currentMediaItemIndex
                // 按章分段：从 mediaId 反解 key；解不出来的（老版本残留）保留不动
                val byKey = linkedMapOf<String, MutableList<Int>>()
                for (i in 0 until p.mediaItemCount) {
                    val id = p.getMediaItemAt(i).mediaId
                    val parsed = parseMediaId(id) ?: continue
                    val k = keyOf(parsed.first, parsed.second)
                    byKey.getOrPut(k) { mutableListOf() }.add(i)
                }
                var removedBeforeBase = 0
                // 从后往前删：先删的都是高下标，低下标各组的记录值一直有效
                for ((k, idx) in byKey.entries.reversed()) {
                    if (k in keep) continue
                    if (playing in idx) continue
                    val before = idx.count { it < chapterBase }
                    removeIndices(p, idx)
                    removedBeforeBase += before
                    if (k == currentKey) {
                        currentKey = null
                        chapterBase = 0
                        clearMerged()
                        chapterTotalGroups = 0
                        _curGroup.value = 0
                    }
                }
                chapterBase = (chapterBase - removedBeforeBase).coerceAtLeast(0)
                if (p.mediaItemCount == 0) needPrepare = true
            }
        }
    }

    /**
     * 句级跳播专用原子重置：在单条主线程消息内暂停、清空全部旧条目、对齐基址并保留 [totalGroups]，
     * 彻底避免旧段残留及 chapterTotalGroups 被清零导致读完一句 L 后误触发章末跳转。
     */
    fun resetChapterForJump(
        key: String,
        baseGroup: Int,
        totalGroups: Int,
    ) {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                internalPause = true
                p.pause()
                internalPause = false
                p.clearMediaItems()
                previewMediaIds.clear()
                needPrepare = true
                clearMerged()
                chapterBase = 0
                chapterStartGroup = baseGroup
                currentKey = key
                chapterTotalGroups = totalGroups.coerceAtLeast(0)
                jumpPendingGroup = -1
                _curGroup.value = 0
                _curTag.value = ""
                _positionMs.value = 0
            }
        }
    }

    fun play() {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                if (p.mediaItemCount <= 0) return@runCatching
                if (p.playbackState == Player.STATE_ENDED) {
                    val idx = p.currentMediaItemIndex.coerceIn(0, p.mediaItemCount - 1)
                    val dur = p.duration
                    // 仅在真正停在最后一条末尾时才从头重放；避免抹掉 seekInGroup 刚设置的组内偏移
                    if (idx >= p.mediaItemCount - 1 && (dur <= 0L || p.currentPosition >= dur - 50L)) {
                        p.seekTo(idx, 0L)
                    }
                    p.prepare()
                }
                p.play()
            }
        }
    }

    fun pause() {
        main.launch {
            runCatching {
                internalPause = true
                player?.pause()
                internalPause = false
            }
        }
    }

    /**
     * 整组完成后替换掉同 id 的首句预览条目：播放到一半无缝换文件，不断声。
     * 找不到同 id 条目就当普通追加（预览中途被清掉了），绝不丢组。
     */
    fun replaceGroupItem(
        key: String,
        group: Int,
        file: File,
        metadata: MediaMetadata?,
        durMs: Int = 0,
    ) {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                val id = "$key$group"
                previewMediaIds.remove(id)
                val idx = (0 until p.mediaItemCount).firstOrNull { i ->
                    runCatching { p.getMediaItemAt(i).mediaId }.getOrNull() == id
                }
                if (idx == null) {
                    p.addMediaItem(buildItem(file, metadata, id))
                    if (needPrepare) {
                        p.prepare()
                        needPrepare = false
                    }
                    return@runCatching
                }
                val wasCurrent = p.currentMediaItemIndex == idx
                val wasEnded = p.playbackState == Player.STATE_ENDED
                val pos = p.currentPosition.coerceAtLeast(0L)
                p.replaceMediaItems(idx, idx + 1, listOf(buildItem(file, metadata, id)))
                val fullMs = durMs.toLong().coerceAtLeast(1L)
                if (wasCurrent) {
                    p.seekTo(idx, pos.coerceAtMost(fullMs))
                    if (wasEnded) {
                        p.prepare()
                        if (p.playWhenReady) p.play()
                    }
                }
            }
        }
    }

    private fun resolveItemIndex(p: ExoPlayer, relGroup: Int): Int {
        val k = currentKey
        if (k != null) {
            val absG = chapterStartGroup + relGroup
            val exact = "$k$absG"
            val lead = "${k}${absG}L"
            for (i in chapterBase until p.mediaItemCount) {
                val id = runCatching { p.getMediaItemAt(i).mediaId }.getOrNull() ?: continue
                if (id == exact || id == lead) return i
            }
        }
        return (chapterBase + relGroup).coerceIn(0, p.mediaItemCount - 1)
    }

    fun seekToGroup(group: Int) {
        main.launch {
            val p = player ?: return@launch
            runCatching {
                if (p.mediaItemCount <= 0) return@runCatching
                val prefix = mergedPrefix
                val absGroup = mergedBase + group
                if (mergedKey != null && prefix.isNotEmpty() && absGroup in prefix.indices) {
                    // 合并模式：章内绝对位置一次 seek 到位
                    p.seekTo(chapterBase, prefix[absGroup].toLong())
                    lastMergedGroup = absGroup
                    _curGroup.value = group
                    _curTag.value = ""
                    _positionMs.value = 0
                    return@runCatching
                }
                val target = resolveItemIndex(p, group)
                p.seekTo(target, 0L)
                _curGroup.value = group
                _curTag.value = parseMediaIdWithTag(runCatching { p.getMediaItemAt(target).mediaId }.getOrNull().orEmpty())?.tag.orEmpty()
                _positionMs.value = 0
            }
        }
    }

    /** 组内定位（拖进度条用），offsetMs 会被夹到该组时长内；group 是当前章内相对组号 */
    fun seekInGroup(group: Int, offsetMs: Long) {
        main.launch {
            val p = player ?: return@launch
            runCatching {
                if (p.mediaItemCount <= 0) return@runCatching
                val prefix = mergedPrefix
                val absGroup = mergedBase + group
                if (mergedKey != null && prefix.isNotEmpty() && absGroup in prefix.indices) {
                    p.seekTo(chapterBase, (prefix[absGroup] + offsetMs).coerceAtLeast(0L))
                    lastMergedGroup = absGroup
                    _curGroup.value = group
                    _curTag.value = ""
                    return@runCatching
                }
                val target = resolveItemIndex(p, group)
                p.seekTo(target, offsetMs.coerceAtLeast(0L))
                if (p.playbackState == Player.STATE_ENDED || p.playbackState == Player.STATE_IDLE || needPrepare) {
                    p.prepare()
                    needPrepare = false
                }
                _curGroup.value = group
                _curTag.value = parseMediaIdWithTag(runCatching { p.getMediaItemAt(target).mediaId }.getOrNull().orEmpty())?.tag.orEmpty()
                _positionMs.value = offsetMs.coerceAtLeast(0L).toInt()
            }
        }
    }


    /**
     * 换章清空：保留播放器实例（不断开 MediaSession，会话不断），
     * 只清条目。stopAll 走 pause + dropChapter，不再调这个。
     */
    fun reset() {
        main.launch {
            pollJob?.cancel()
            pollJob = null
            val p = player
            if (p != null) {
                runCatching {
                    internalPause = true
                    p.pause()
                    internalPause = false
                    p.clearMediaItems()
                    p.stop()
                }
            }
            previewMediaIds.clear()
            needPrepare = true
            chapterBase = 0
            chapterStartGroup = 0
            currentKey = null
            clearMerged()
            chapterTotalGroups = 0
            jumpPendingGroup = -1
            _curGroup.value = 0
            _curTag.value = ""
            _positionMs.value = 0
            _playing.value = false
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        val p = ExoPlayer.Builder(ctx)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        runCatching { p.setPlaybackSpeed(_speed.value) }
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playing.value = isPlaying
                // 位置轮询跟着播放状态走：播才轮询，暂停/停止后零唤醒
                if (isPlaying) startPolling(p) else {
                    pollJob?.cancel()
                    pollJob = null
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && !internalPause && p.playbackState != Player.STATE_ENDED) {
                    onExternalPause?.invoke()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // 合并模式：单条目内没有"组切换"回调，位置全靠轮询翻译；
                // 这里只处理播进别的章的情况（和分组模式同一语义）
                if (mergedKey != null) {
                    val idx = p.currentMediaItemIndex
                    val id = mediaItem?.mediaId
                        ?: runCatching { p.getMediaItemAt(idx).mediaId }.getOrNull().orEmpty()
                    val parsed = parseMediaId(id)
                    val key = parsed?.let { keyOf(it.first, it.second) }
                    if (key != null && key != mergedKey) {
                        // 播进了别的章：暂停并退回合并条目上次位置，等 Session 按章末语义接管
                        //（和分组模式"退回源条目开头"同一作用；Session 的 openChapter 会重新定位）
                        internalPause = true
                        p.pause()
                        internalPause = false
                        val prefix = mergedPrefix
                        if (prefix.isNotEmpty()) {
                            p.seekTo(chapterBase, prefix[lastMergedGroup.coerceIn(prefix.indices)].toLong())
                        }
                        onChapterBoundary?.invoke(parsed.first, parsed.second)
                        return
                    }
                    // 同章内条目变化（正常只有一个条目）：按当前位置刷新一次
                    val (g, rel) = mergedGroupAt(p.currentPosition.coerceAtLeast(0L))
                    val relGroup = (g - mergedBase).coerceAtLeast(0)
                    if (g != lastMergedGroup) {
                        lastMergedGroup = g
                        _curGroup.value = relGroup
                        onGroupChanged?.invoke(relGroup)
                    }
                    _positionMs.value = rel
                    return
                }
                val idx = p.currentMediaItemIndex
                val id = mediaItem?.mediaId
                    ?: runCatching { p.getMediaItemAt(idx).mediaId }.getOrNull().orEmpty()
                val info = parseMediaIdWithTag(id)
                val key = info?.let { keyOf(it.bookId, it.chapter) }
                if (key != null && key != currentKey && currentKey != null) {
                    internalPause = true
                    p.pause()
                    internalPause = false
                    val back = (idx - 1).coerceAtLeast(0)
                    p.seekTo(back, 0)
                    val backId = runCatching { p.getMediaItemAt(back).mediaId }.getOrNull().orEmpty()
                    val backInfo = parseMediaIdWithTag(backId)
                    _curGroup.value = backInfo?.let { (it.group - chapterStartGroup).coerceAtLeast(0) }
                        ?: (back - chapterBase).coerceAtLeast(0)
                    _curTag.value = backInfo?.tag.orEmpty()
                    _positionMs.value = 0
                    onChapterBoundary?.invoke(info.bookId, info.chapter)
                    return
                }
                val rel = info?.takeIf { it.group != GROUP_MERGED }
                    ?.let { (it.group - chapterStartGroup).coerceAtLeast(0) }
                    ?: (idx - chapterBase).coerceAtLeast(0)
                val prevRel = _curGroup.value
                _curTag.value = info?.tag.orEmpty()
                _curGroup.value = rel
                _positionMs.value = 0
                if (rel != prevRel) onGroupChanged?.invoke(rel)
            }

            override fun onPlayerError(error: PlaybackException) {
                onError?.invoke(error.errorCodeName + ": " + (error.message ?: ""))
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    // 章末按组粒度判定：当前章最后一组播完即章末，
                    // 不再依赖播放列表顺序（列表是按章持久保留的，尾部可能还有别的章）
                    val atLastGroup = if (mergedKey != null && mergedPrefix.isNotEmpty()) {
                        mergedGroupAt(p.currentPosition.coerceAtLeast(0L)).first + 1 >= mergedPrefix.size
                    } else {
                        val id = runCatching { p.currentMediaItem?.mediaId }.getOrNull().orEmpty()
                        val info = parseMediaIdWithTag(id)
                        val absGroup = info?.takeIf { it.group != GROUP_MERGED }?.group
                            ?: (chapterStartGroup + (p.currentMediaItemIndex - chapterBase).coerceAtLeast(0))
                        // 若停在极速跳播首包(L)或仍在流式生成中的跳播尾包(T*)或首段预览条目上，后续段还在合成，不算章末
                        val stillStreamingJump = info?.tag == "L" ||
                            (jumpPendingGroup == absGroup && info?.tag?.startsWith("T") == true)
                        !stillStreamingJump && id !in previewMediaIds && absGroup + 1 >= chapterTotalGroups.coerceAtLeast(1)
                    }
                    if (atLastGroup) {
                        _playing.value = false
                        onEnded?.invoke()
                    } else {
                        onNeedMoreAudio?.invoke()
                    }
                }
            }
        })
        player = p
        needPrepare = true
        startPolling(p)
        return p
    }

    /** 给 MediaSessionService 用：确保底层 ExoPlayer 已创建 */
    fun ensureExo(): ExoPlayer = ensurePlayer()

    /**
     * 位置轮询：只有正在播放时才跑。
     * 原来一旦创建播放器就永久每 250ms 醒一次（暂停、退出阅读页也不停），
     * 每次都推动会话层重发播放状态 → 整个阅读页 4 次/秒全量重组。
     */
    private fun startPolling(p: ExoPlayer) {
        pollJob?.cancel()
        if (!p.isPlaying) return
        pollJob = main.launch {
            while (p.isPlaying) {
                runCatching {
                    if (mergedKey != null && mergedPrefix.isNotEmpty()) {
                        // 合并模式：章内绝对位置翻译成（组，组内毫秒）再发射；
                        // 跨组才调 onGroupChanged，收听进度才跟着落盘
                        val (g, rel) = mergedGroupAt(p.currentPosition.coerceAtLeast(0L))
                        val relGroup = (g - mergedBase).coerceAtLeast(0)
                        if (g != lastMergedGroup) {
                            lastMergedGroup = g
                            _curGroup.value = relGroup
                            onGroupChanged?.invoke(relGroup)
                        }
                        _positionMs.value = rel
                    } else {
                        val id = runCatching { p.currentMediaItem?.mediaId }.getOrNull().orEmpty()
                        val info = parseMediaIdWithTag(id)
                        _curTag.value = info?.tag.orEmpty()
                        _curGroup.value = info?.takeIf { it.group != GROUP_MERGED }
                            ?.let { (it.group - chapterStartGroup).coerceAtLeast(0) }
                            ?: (p.currentMediaItemIndex - chapterBase).coerceAtLeast(0)
                        _positionMs.value = p.currentPosition.coerceAtLeast(0L).toInt()
                    }
                }
                delay(250)
            }
        }
    }
}
