package com.github.maplesukid.lreader.hearbook.data

import java.io.File
import java.nio.charset.Charset

/** 首组默认字数：与单次推理上限保持一致，保证首组 1 次推理直出 */
const val DEFAULT_FIRST_GROUP_SIZE = 50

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
    val firstGroupSize: Int = DEFAULT_FIRST_GROUP_SIZE,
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
