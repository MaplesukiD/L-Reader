package com.github.maplesukid.database.entities.hearbook

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 阅读域实体（一期）。全部物理删除，无软删字段、无外键。
 * 旧 systts/plugin/replace 实体在二期提交里删除；本文件为纯新增，不影响现有编译。
 */

@Entity(tableName = "book")
data class BookEntity(
    /** UUID，绝不复用 */
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val coverPath: String?,
    val totalChars: Int,
    val chapterCount: Int,
    val importedAt: Long,
    val lastReadAt: Long,
    val groupSize: Int = 400,
    val firstGroupSize: Int = 120,
    /**
     * 简繁设置：orig=原文（不转换），hans=简体，hant=繁体。
     * 只决定"读出来"的样子（正文/朗读），库里永远存原文。
     */
    val script: String = "orig",
    /** 书架分组名：空 = 未分组，"全部" chip 永远在首位 */
    val group: String = "",
    /** FTS 索引所用的替换规则版本：规则变了就重建索引（后台、可断点） */
    val ftsRulesV: String = "",
)

@Entity(tableName = "chapter", primaryKeys = ["bookId", "idx"])
data class ChapterEntity(
    val bookId: String,
    val idx: Int,
    val title: String,
    val chars: Int,
    val content: String,
    /** 导入时按分组规则算好的计划组数：目录页直接用，不再解析正文 */
    val plannedGroups: Int = 0,
    /** 卷名（导入时从"第X卷/第X部"标题解析）：目录按卷分组折叠，空 = 无卷 */
    val volume: String = "",
)

/**
 * 文本替换规则（用户可配，导入预览/正文/朗读/索引统一入口生效）。
 * scope：all=全部场景；display=只显示与朗读；index=只索引与搜索查询。
 */
@Entity(tableName = "replace_rule")
data class ReplaceRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    /** Java/Kotlin 正则：保存前必须能编译，否则拦下 */
    val pattern: String,
    /** $1 分组引用可用；空字符串 = 整行删除 */
    val replacement: String,
    val scope: String = "all",
    val enabled: Boolean = true,
    /** 数字小的先执行 */
    val sort: Int = 0,
)

/** 只查索引时的轻量投影，避免把正文读进内存 */
data class ChapterIndexRow(
    val idx: Int,
    val title: String,
    val chars: Int,
    val plannedGroups: Int,
    val volume: String,
)

/** 书架聚合：一次查出所有书的阅读位置，不再按书循环 */
data class ProgressTextRow(
    val bookId: String,
    val chapterIndex: Int,
    val sentenceIndex: Int,
)

/** 书架聚合：一次查出当前在读章节标题，展示真实章名不按数组下标硬拼 */
data class ProgressTitleRow(
    val bookId: String,
    val title: String,
)

@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val bookId: String,
    val chapterIndex: Int,
    /** 唯一定位依据（章内字符偏移） */
    val charOffset: Int,
    /** 仅渲染缓存，不参与定位 */
    val sentenceIndex: Int,
    val percent: Float,
    val updatedAt: Long,
)

/**
 * 收听进度：和阅读进度彻底分开。
 * 阅读位置在 progress（章 + 字符偏移），收听位置在这里（章 + 组）。
 */
@Entity(tableName = "audio_progress")
data class AudioProgressEntity(
    @PrimaryKey val bookId: String,
    val chapter: Int,
    val group: Int,
    val updatedAt: Long,
)

@Entity(tableName = "chapter_read", primaryKeys = ["bookId", "idx"])
data class ChapterReadEntity(
    val bookId: String,
    val idx: Int,
    val percent: Int,
    val lastAt: Long,
)

@Entity(tableName = "annotation", indices = [Index("bookId")])
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapterIndex: Int,
    val startSentence: Int,
    val startChar: Int,
    val endSentence: Int,
    val endChar: Int,
    /** 摘录文本（起点处原文），划线列表展示用 */
    val text: String = "",
    val style: Int,
    val createdAt: Long,
    /** 笔记：附在划线上的备注，随划线一起删除 */
    val note: String = "",
)

/**
 * 书签：长按选句或页脚按钮添加，目录页"书签"tab 跳回。
 * 定位用 charOffset（章内字符偏移，和阅读进度同一套坐标），
 * 跳转时换算成句号再开章。
 */
@Entity(tableName = "bookmark", indices = [Index("bookId")])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapter: Int,
    val charOffset: Int,
    /** 所在句原文（最多一句），列表展示用 */
    val snippet: String = "",
    val createdAt: Long,
)

@Entity(tableName = "daily_stats", primaryKeys = ["date", "bookId"])
data class DailyStatsEntity(
    /** yyyy-MM-dd */
    val date: String,
    /** 空字符串 = v5 之前攒的老总量（不知道是哪本书的） */
    val bookId: String = "",
    val readSeconds: Int,
    val listenSeconds: Int,
)

@Entity(tableName = "audio_chapter", primaryKeys = ["bookId", "idx"])
data class AudioChapterEntity(
    val bookId: String,
    val idx: Int,
    val signature: String,
    val done: Boolean,
    val updatedAt: Long,
)

@Entity(tableName = "audio_group", primaryKeys = ["bookId", "idx", "g"])
data class AudioGroupEntity(
    val bookId: String,
    val idx: Int,
    val g: Int,
    val s0: Int,
    val s1: Int,
    val chars: Int,
    val durMs: Int,
    val bytes: Long,
)

/**
 * 章节全文索引（FTS4）：一句一行，标题占 sent = -1 那行。
 *
 * 为什么按句存而不是按章存：搜索命中可直接定位到句子，跳转不需要再读整章找句号；
 * 每行自带展示文本，翻页只读这一行，不需要 FTS 的 snippet() 辅助函数
 * （Robolectric 自带的旧 SQLite 缺 highlight() 之类，并非所有环境都有）。
 *
 * 为什么 text 要"按字空格"（[TxtParser.spaceForFts]）：FTS4 默认分词器把连续 CJK
 * 当成一个 token，"测试"搜不到"测试标题"。空格隔开后每个字独立成 token，
 * 查询侧同样处理并用短语查询，保证"包含子串"语义。
 * raw 存原文（未分词、保留大小写）只做展示，不参与匹配。
 *
 * 同步是手写的（导入/纠错时随 chapter 一起写，删书时一起删），不用
 * contentEntity 自动触发器——触发器只能原样复制列，做不了按字空格。
 */
@Fts4
@Entity(tableName = "chapter_fts")
data class ChapterFtsEntity(
    val bookId: String,
    val idx: Int,
    /** 句号；-1 = 该章标题行 */
    val sent: Int,
    /** 按字空格后的文本：只用来 MATCH，不做展示 */
    val text: String,
    /** 原文：只做展示，不参与匹配 */
    val raw: String,
)
