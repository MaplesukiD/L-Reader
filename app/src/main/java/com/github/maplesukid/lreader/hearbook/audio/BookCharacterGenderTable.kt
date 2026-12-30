package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.tts.local.TtsModels
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 三态角色性别：未获铁证或正反证据冲突时诚实标为 [UNKNOWN]（「待确认」），播放期保守回退旁白 */
internal enum class CharacterGender { UNKNOWN, MALE, FEMALE }

/**
 * 角色性别表对外展示条目（供目录「角色」页查看与手动更正）。
 */
internal data class BookCharacterEntry(
    val name: String,
    val role: DialogRole?,
    val isManual: Boolean,
    val strongFemale: Int = 0,
    val weakFemale: Int = 0,
    val strongMale: Int = 0,
    val hasAutoVotes: Boolean = false,
    val speakerCount: Int = 0,
    val gender: CharacterGender = when (role) {
        DialogRole.FEMALE -> CharacterGender.FEMALE
        DialogRole.MALE -> CharacterGender.MALE
        DialogRole.NARRATION, null -> CharacterGender.UNKNOWN
    },
    val aliases: List<String> = emptyList(),
    val source: String = "rule",
    val hasConflict: Boolean = false,
    val kind: String = "PER",
    /** 手动绑定的专属离线音色 ID（如 `wnj_male`）；null 表示跟随默认男/女对白音色 */
    val voiceModelId: String? = null,
    /** NER 统计的全书提及次数（用于排序与核心/次要分级） */
    val mentionCount: Int = 0,
    /** 是否为次要/路人条目（如未开口的泛称/修饰称谓或仅单次路过的低频条目），供角色表 UI 默认折叠净化 */
    val isMinor: Boolean = false,
)

/**
 * 整书级三态角色性别表（单一干净 JSON 持久化，无旧版本迁移包袱）：
 *
 * 1. 模型就绪时：结合 `ner.int8.onnx`（5 类 `PER`/`ROLE`）、`gender.int8.onnx`（marker 条件校准聚合）
 *    与 `speaker.int8.onnx`（高置信说话人计数）建表，并辅以保守称谓/自称先验救援 `UNKNOWN`；
 * 2. 模型未下载时：自动退回内置语法规则证据（显式称谓/自称/呼语/严格主语位代词）；
 * 3. 判定优先级：`屏蔽删除 > 手动更正 > 名称自带显式性别称谓 > gender 模型聚合 > 无冲突规则证据 > 保守称谓先验 > UNKNOWN（播放保守回退旁白）`。
 */
internal class BookCharacterGenderStore {

    internal data class GenderEvidence(
        var scoreSum: Float = 0f,
        var effSum: Float = 0f,
        var count: Int = 0,
        var priorDeltaSum: Float = 0f,
        var femaleVotes: Int = 0,
        var maleVotes: Int = 0,
    ) {
        fun resolvedModelGender(): CharacterGender =
            GenderScorer.decideGender(scoreSum = scoreSum, effSum = effSum, minEff = 0f)
    }

    internal data class GenderVotes(
        var strongFemale: Int = 0,
        var weakFemale: Int = 0,
        var strongMale: Int = 0,
        var titleFemale: Int = 0,
        var titleMale: Int = 0,
        var pronounFemale: Int = 0,
        var pronounMale: Int = 0,
    ) {
        /**
         * 严格三态防冲突口径（仅认铁证，正反证据冲突一律诚实标 UNKNOWN）：
         * - 显式无歧义称谓 / 自称 / 呼语 >= 1 且零反向证据 → FEMALE / MALE；
         * - 严格主语位代词（她/他） >= 2 且零反向证据 → FEMALE / MALE；
         * - 否则 → UNKNOWN。
         */
        fun resolvedGenderStrict(): CharacterGender {
            val f = titleFemale + pronounFemale
            val m = titleMale + pronounMale
            if (f > 0 && m > 0) return CharacterGender.UNKNOWN
            if (titleFemale >= 1) return CharacterGender.FEMALE
            if (titleMale >= 1) return CharacterGender.MALE
            if (pronounFemale >= 2) return CharacterGender.FEMALE
            if (pronounMale >= 2) return CharacterGender.MALE
            return CharacterGender.UNKNOWN
        }

        fun hasConflict(): Boolean = (titleFemale + pronounFemale) > 0 && (titleMale + pronounMale) > 0
    }

    internal data class NerEntityRecord(
        var kind: String = "PER",
        var maxAvgProb: Float = 0f,
        var mentionCount: Int = 0,
        val chapters: MutableSet<Int> = HashSet(),
    )

    private class BookEntry {
        val scannedChapters = HashSet<String>()
        val nerScannedChapters = HashSet<Int>()
        val targetedGenderScanned = HashSet<String>()
        val nerEntities = HashMap<String, NerEntityRecord>()
        val genderEvidence = HashMap<String, GenderEvidence>()
        val regexSpeakerCounts = HashMap<String, Int>()
        val onnxSpeakerCounts = HashMap<String, Int>()
        val explicitlyNamed = HashSet<String>()
        val votes = HashMap<String, GenderVotes>()
        val manualOverrides = HashMap<String, DialogRole>()
        val manualVoices = HashMap<String, String>()
        val ignoredNames = HashSet<String>()
        val manualAliases = HashMap<String, String>() // alias -> canonical
        val cannotLink = HashSet<String>() // normalized "a\u0000b"
        var modelPackId: String = ""
        var warmedUp: Boolean = false
        var loadedFromDisk: Boolean = false
        var dirty: Boolean = false
        var dirtyVersion: Long = 0L
        var resolvedCache: Map<String, DialogRole>? = null
        var autoAliasCache: Map<String, String>? = null

        fun markDirty() {
            dirty = true
            dirtyVersion++
        }

        fun invalidateResolvedCache() {
            resolvedCache = null
        }

        fun invalidateCache() {
            resolvedCache = null
            autoAliasCache = null
        }
    }

    private val lock = Any()
    private val fileWriteLock = Any()
    private val books = LinkedHashMap<String, BookEntry>(MAX_BOOKS + 1, 0.75f, true)

    fun needsWarmup(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        synchronized(lock) {
            return books[bookId]?.warmedUp != true
        }
    }

    fun markWarmedUp(bookId: String) {
        if (bookId.isBlank()) return
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            if (!entry.warmedUp) {
                entry.warmedUp = true
                entry.markDirty()
            }
        }
    }

    internal data class Resolution(
        val role: DialogRole?,
        val source: String,
        val canonicalKey: String = "",
    )

    fun isDirty(bookId: String): Boolean =
        synchronized(lock) { books[bookId]?.dirty == true }

    internal fun dirtyVersionOf(bookId: String): Long =
        synchronized(lock) { books[bookId]?.dirtyVersion ?: 0L }

    fun modelPackIdOf(bookId: String): String =
        synchronized(lock) { books[bookId]?.modelPackId.orEmpty() }

    private fun clearAutoEvidenceForModelUpgradeLocked(entry: BookEntry, newModelPackId: String) {
        entry.nerScannedChapters.clear()
        entry.nerEntities.clear()
        entry.genderEvidence.clear()
        entry.targetedGenderScanned.clear()
        entry.onnxSpeakerCounts.clear()
        entry.warmedUp = false
        entry.modelPackId = newModelPackId
        entry.markDirty()
        entry.invalidateCache()
    }

    /**
     * 核对当前内存角色表的模型包指纹：若切换到新的 ONNX 模型包且与旧指纹不符，
     * 自动清空旧模型产出的自动证据（NER / Gender / Targeted / ONNX 说话人计数），
     * 100% 保留用户手动项（manualOverrides / manualAliases / ignoredNames / cannotLink）。
     * @return 是否实际触发了旧自动证据清理
     */
    fun ensureModelPack(bookId: String, expectedModelPackId: String): Boolean {
        if (bookId.isBlank() || expectedModelPackId.isBlank() || expectedModelPackId == MODEL_PACK_RULE) return false
        synchronized(lock) {
            val entry = books[bookId] ?: return false
            if (entry.modelPackId == expectedModelPackId) return false
            val hasStaleAutoData = entry.nerScannedChapters.isNotEmpty() ||
                entry.nerEntities.isNotEmpty() ||
                entry.genderEvidence.isNotEmpty() ||
                entry.targetedGenderScanned.isNotEmpty() ||
                entry.onnxSpeakerCounts.isNotEmpty() ||
                entry.modelPackId.isNotEmpty()
            if (hasStaleAutoData) {
                clearAutoEvidenceForModelUpgradeLocked(entry, expectedModelPackId)
                return true
            }
            entry.modelPackId = expectedModelPackId
            return false
        }
    }

    fun hasNerData(bookId: String): Boolean =
        synchronized(lock) { books[bookId]?.nerScannedChapters?.isNotEmpty() == true }

    fun nerScannedChapterCount(bookId: String): Int =
        synchronized(lock) { books[bookId]?.nerScannedChapters?.size ?: 0 }

    fun isNerChapterScanned(bookId: String, chapterIndex: Int): Boolean =
        synchronized(lock) { books[bookId]?.nerScannedChapters?.contains(chapterIndex) == true }

    fun isTargetedGenderScanned(bookId: String, rawName: String): Boolean {
        if (bookId.isBlank()) return false
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return false
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized false
            val canon = buildAliasMapLocked(entry)[name] ?: name
            name in entry.targetedGenderScanned || canon in entry.targetedGenderScanned
        }
    }

    /** 从磁盘加载单一干净角色表 JSON；传入 [expectedModelPackId] 时若模型包已升级则自动清理旧自动证据并严格保留手动项 */
    fun loadFromFile(bookId: String, file: File, expectedModelPackId: String = ""): Boolean {
        if (bookId.isBlank()) return false
        val enforcePack = expectedModelPackId.isNotEmpty() && expectedModelPackId != MODEL_PACK_RULE
        synchronized(lock) {
            val existing = books[bookId]
            if (existing != null && existing.loadedFromDisk) {
                if (enforcePack && existing.modelPackId != expectedModelPackId) {
                    val hasStale = existing.nerScannedChapters.isNotEmpty() ||
                        existing.nerEntities.isNotEmpty() ||
                        existing.genderEvidence.isNotEmpty() ||
                        existing.targetedGenderScanned.isNotEmpty() ||
                        existing.onnxSpeakerCounts.isNotEmpty() ||
                        existing.modelPackId.isNotEmpty()
                    if (hasStale) {
                        clearAutoEvidenceForModelUpgradeLocked(existing, expectedModelPackId)
                        return false
                    }
                    existing.modelPackId = expectedModelPackId
                }
                return existing.warmedUp
            }
        }
        if (!file.isFile) {
            if (enforcePack) {
                synchronized(lock) {
                    val entry = getOrCreateBookLocked(bookId)
                    if (entry.modelPackId.isEmpty()) entry.modelPackId = expectedModelPackId
                }
            }
            return false
        }
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val root = JSON_CODEC.parseToJsonElement(raw).jsonObject
            val version = root["version"]?.jsonPrimitive?.intOrNull ?: return@runCatching false
            if (version != SCHEMA_VERSION) return@runCatching false
            val filePackId = root["modelPackId"]?.jsonPrimitive?.content.orEmpty()
            val packMismatch = enforcePack && filePackId != expectedModelPackId
            val warmed = root["warmedUp"]?.jsonPrimitive?.booleanOrNull ?: false
            val scanned = root["scannedChapters"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotEmpty) }.orEmpty()
            val nerScanned = root["nerScannedChapters"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty()
            val targetedScanned = root["targetedGenderScanned"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotEmpty) }.orEmpty()
            val overridesObj = root["manualOverrides"]?.jsonObject
            val manualVoicesObj = root["manualVoices"]?.jsonObject
            val ignoredArr = root["ignoredNames"]?.jsonArray
            val cannotLinkArr = root["cannotLink"]?.jsonArray
            val manualAliasObj = root["manualAliases"]?.jsonObject
            val nerObj = root["nerEntities"]?.jsonObject
            val genderObj = root["genderEvidence"]?.jsonObject
            val regexSpeakersObj = root["regexSpeakerCounts"]?.jsonObject
            val onnxSpeakersObj = root["onnxSpeakerCounts"]?.jsonObject
            val namedArr = root["explicitlyNamed"]?.jsonArray
            val votesObj = root["votes"]?.jsonObject

            synchronized(lock) {
                val entry = getOrCreateBookLocked(bookId)
                entry.scannedChapters.addAll(scanned)
                ignoredArr?.forEach { el ->
                    val name = sanitizeName(el.jsonPrimitive.content)
                    if (name.isNotEmpty()) entry.ignoredNames.add(name)
                }
                overridesObj?.forEach { (k, v) ->
                    val name = sanitizeName(k)
                    val role = when (v.jsonPrimitive.content) {
                        "F" -> DialogRole.FEMALE
                        "M" -> DialogRole.MALE
                        else -> null
                    }
                    if (name.isNotEmpty() && role != null && name !in entry.ignoredNames) {
                        entry.manualOverrides[name] = role
                    }
                }
                manualVoicesObj?.forEach { (k, v) ->
                    val name = sanitizeName(k)
                    val rawModel = v.jsonPrimitive.content.trim()
                    if (name.isNotEmpty() && rawModel.isNotEmpty() && name !in entry.ignoredNames) {
                        val normModel = TtsModels.normalizeId(rawModel)
                        if (normModel != TtsModels.SYSTEM) {
                            entry.manualVoices[name] = normModel
                        }
                    }
                }
                cannotLinkArr?.forEach { el ->
                    val pair = el.jsonArray
                    if (pair.size >= 2) {
                        val a = sanitizeName(pair[0].jsonPrimitive.content)
                        val b = sanitizeName(pair[1].jsonPrimitive.content)
                        if (a.isNotEmpty() && b.isNotEmpty() && a != b) {
                            entry.cannotLink.add(cannotLinkKey(a, b))
                        }
                    }
                }
                manualAliasObj?.forEach { (aliasRaw, canonEl) ->
                    val alias = sanitizeName(aliasRaw)
                    val canon = sanitizeName(canonEl.jsonPrimitive.content)
                    if (alias.isNotEmpty() && canon.isNotEmpty() && alias != canon) {
                        entry.manualAliases[alias] = canon
                    }
                }
                regexSpeakersObj?.forEach { (nameRaw, el) ->
                    val name = sanitizeName(nameRaw)
                    val cnt = el.jsonPrimitive.intOrNull ?: 0
                    if (name.isNotEmpty() && cnt > 0 && name !in entry.ignoredNames) {
                        entry.regexSpeakerCounts[name] = maxOf(entry.regexSpeakerCounts[name] ?: 0, cnt)
                    }
                }
                namedArr?.forEach { el ->
                    val name = sanitizeName(el.jsonPrimitive.content)
                    if (name.isNotEmpty() && name !in entry.ignoredNames) entry.explicitlyNamed.add(name)
                }
                votesObj?.forEach { (nameRaw, el) ->
                    val name = sanitizeName(nameRaw)
                    if (name.isEmpty() || name in entry.ignoredNames) return@forEach
                    val o = el.jsonObject
                    val cur = entry.votes.getOrPut(name) { GenderVotes() }
                    cur.strongFemale = maxOf(cur.strongFemale, o["sf"]?.jsonPrimitive?.intOrNull ?: 0)
                    cur.weakFemale = maxOf(cur.weakFemale, o["wf"]?.jsonPrimitive?.intOrNull ?: 0)
                    cur.strongMale = maxOf(cur.strongMale, o["sm"]?.jsonPrimitive?.intOrNull ?: 0)
                    cur.titleFemale = maxOf(cur.titleFemale, o["tf"]?.jsonPrimitive?.intOrNull ?: 0)
                    cur.titleMale = maxOf(cur.titleMale, o["tm"]?.jsonPrimitive?.intOrNull ?: 0)
                    cur.pronounFemale = maxOf(cur.pronounFemale, o["pf"]?.jsonPrimitive?.intOrNull ?: 0)
                    cur.pronounMale = maxOf(cur.pronounMale, o["pm"]?.jsonPrimitive?.intOrNull ?: 0)
                }
                if (!packMismatch) {
                    entry.nerScannedChapters.addAll(nerScanned)
                    entry.targetedGenderScanned.addAll(targetedScanned.map(::sanitizeName).filter(String::isNotEmpty))
                    nerObj?.forEach { (nameRaw, el) ->
                        val name = sanitizeName(nameRaw)
                        if (name.isEmpty() || name in entry.ignoredNames) return@forEach
                        val o = el.jsonObject
                        val kind = o["kind"]?.jsonPrimitive?.content?.takeIf { it == "PER" || it == "ROLE" } ?: "PER"
                        val maxProb = o["maxAvgProb"]?.jsonPrimitive?.floatOrNull ?: 0f
                        val cnt = o["mentionCount"]?.jsonPrimitive?.intOrNull ?: 1
                        val chs = o["chapters"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty()
                        val rec = entry.nerEntities.getOrPut(name) { NerEntityRecord(kind = kind) }
                        if (rec.kind != "PER" && kind == "PER") rec.kind = "PER"
                        rec.maxAvgProb = maxOf(rec.maxAvgProb, maxProb)
                        rec.mentionCount = maxOf(rec.mentionCount, cnt)
                        rec.chapters.addAll(chs)
                    }
                    genderObj?.forEach { (nameRaw, el) ->
                        val name = sanitizeName(nameRaw)
                        if (name.isEmpty() || name in entry.ignoredNames) return@forEach
                        val o = el.jsonObject
                        val ev = entry.genderEvidence.getOrPut(name) { GenderEvidence() }
                        ev.scoreSum = o["score"]?.jsonPrimitive?.floatOrNull ?: 0f
                        ev.effSum = o["eff"]?.jsonPrimitive?.floatOrNull ?: 0f
                        ev.count = o["count"]?.jsonPrimitive?.intOrNull ?: 0
                        ev.priorDeltaSum = o["prior"]?.jsonPrimitive?.floatOrNull ?: 0f
                        ev.femaleVotes = o["vf"]?.jsonPrimitive?.intOrNull ?: 0
                        ev.maleVotes = o["vm"]?.jsonPrimitive?.intOrNull ?: 0
                    }
                    onnxSpeakersObj?.forEach { (nameRaw, el) ->
                        val name = sanitizeName(nameRaw)
                        val cnt = el.jsonPrimitive.intOrNull ?: 0
                        if (name.isNotEmpty() && cnt > 0 && name !in entry.ignoredNames) {
                            entry.onnxSpeakerCounts[name] = maxOf(entry.onnxSpeakerCounts[name] ?: 0, cnt)
                        }
                    }
                    if (warmed) entry.warmedUp = true
                    entry.modelPackId = filePackId.ifEmpty { expectedModelPackId }
                    entry.dirty = false
                } else {
                    clearAutoEvidenceForModelUpgradeLocked(entry, expectedModelPackId)
                }
                entry.loadedFromDisk = true
                entry.invalidateCache()
            }
            !packMismatch && warmed
        }.getOrDefault(false)
    }

    /** 将整书角色表原子落盘为单一干净 JSON */
    fun saveToFile(bookId: String, file: File) {
        if (bookId.isBlank()) return
        synchronized(fileWriteLock) {
            val snapshot = serializeJsonWithVersion(bookId) ?: return
            val (content, snapVersion) = snapshot
            val ok = runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.${System.nanoTime()}.tmp")
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
            }.isSuccess
            if (ok) {
                synchronized(lock) {
                    val entry = books[bookId]
                    if (entry != null && entry.dirtyVersion == snapVersion) {
                        entry.dirty = false
                    }
                }
            }
        }
    }

    private fun serializeJsonWithVersion(bookId: String): Pair<String, Long>? = synchronized(lock) {
        val entry = books[bookId] ?: return null
        val obj = buildJsonObject {
            put("version", SCHEMA_VERSION)
            if (entry.modelPackId.isNotEmpty()) put("modelPackId", entry.modelPackId)
            put("warmedUp", entry.warmedUp)
            put("scannedChapters", buildJsonArray { entry.scannedChapters.sorted().forEach { add(JsonPrimitive(it)) } })
            put("nerScannedChapters", buildJsonArray { entry.nerScannedChapters.sorted().forEach { add(JsonPrimitive(it)) } })
            put("targetedGenderScanned", buildJsonArray { entry.targetedGenderScanned.sorted().forEach { add(JsonPrimitive(it)) } })
            put(
                "manualOverrides",
                buildJsonObject {
                    entry.manualOverrides.entries.sortedBy { it.key }.forEach { (k, role) ->
                        val clean = sanitizeName(k)
                        if (clean.isNotEmpty()) put(clean, if (role == DialogRole.FEMALE) "F" else "M")
                    }
                }
            )
            if (entry.manualVoices.isNotEmpty()) {
                put(
                    "manualVoices",
                    buildJsonObject {
                        entry.manualVoices.entries.sortedBy { it.key }.forEach { (k, modelId) ->
                            val clean = sanitizeName(k)
                            if (clean.isNotEmpty() && modelId.isNotBlank() && clean !in entry.ignoredNames) {
                                put(clean, modelId)
                            }
                        }
                    }
                )
            }
            put("ignoredNames", buildJsonArray { entry.ignoredNames.sorted().forEach { add(JsonPrimitive(it)) } })
            put(
                "cannotLink",
                buildJsonArray {
                    entry.cannotLink.sorted().forEach { key ->
                        val parts = key.split('\u0000')
                        if (parts.size == 2) {
                            add(JsonArray(listOf(JsonPrimitive(parts[0]), JsonPrimitive(parts[1]))))
                        }
                    }
                }
            )
            put(
                "manualAliases",
                buildJsonObject {
                    entry.manualAliases.entries.sortedBy { it.key }.forEach { (a, c) -> put(a, c) }
                }
            )
            put(
                "nerEntities",
                buildJsonObject {
                    entry.nerEntities.entries.sortedBy { it.key }.forEach { (name, rec) ->
                        if (name in entry.ignoredNames) return@forEach
                        put(
                            name,
                            buildJsonObject {
                                put("kind", rec.kind)
                                put("maxAvgProb", rec.maxAvgProb)
                                put("mentionCount", rec.mentionCount)
                                put("chapters", buildJsonArray { rec.chapters.sorted().forEach { add(JsonPrimitive(it)) } })
                            }
                        )
                    }
                }
            )
            put(
                "genderEvidence",
                buildJsonObject {
                    entry.genderEvidence.entries.sortedBy { it.key }.forEach { (name, ev) ->
                        if (name in entry.ignoredNames) return@forEach
                        put(
                            name,
                            buildJsonObject {
                                put("score", ev.scoreSum)
                                put("eff", ev.effSum)
                                put("count", ev.count)
                                put("prior", ev.priorDeltaSum)
                                put("vf", ev.femaleVotes)
                                put("vm", ev.maleVotes)
                            }
                        )
                    }
                }
            )
            put(
                "regexSpeakerCounts",
                buildJsonObject {
                    entry.regexSpeakerCounts.entries.sortedBy { it.key }.forEach { (name, cnt) ->
                        if (name !in entry.ignoredNames && cnt > 0) put(name, cnt)
                    }
                }
            )
            put(
                "onnxSpeakerCounts",
                buildJsonObject {
                    entry.onnxSpeakerCounts.entries.sortedBy { it.key }.forEach { (name, cnt) ->
                        if (name !in entry.ignoredNames && cnt > 0) put(name, cnt)
                    }
                }
            )
            put(
                "explicitlyNamed",
                buildJsonArray {
                    entry.explicitlyNamed.sorted().filter { it !in entry.ignoredNames }.forEach { add(JsonPrimitive(it)) }
                }
            )
            put(
                "votes",
                buildJsonObject {
                    entry.votes.entries.sortedBy { it.key }.forEach { (name, v) ->
                        if (name in entry.ignoredNames) return@forEach
                        put(
                            name,
                            buildJsonObject {
                                put("sf", v.strongFemale)
                                put("wf", v.weakFemale)
                                put("sm", v.strongMale)
                                put("tf", v.titleFemale)
                                put("tm", v.titleMale)
                                put("pf", v.pronounFemale)
                                put("pm", v.pronounMale)
                            }
                        )
                    }
                }
            )
        }
        obj.toString() to entry.dirtyVersion
    }

    fun ingestChapter(bookId: String, chapterKey: String, rawText: String) {
        if (bookId.isBlank() || rawText.isBlank()) return
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            if (chapterKey.isNotEmpty() && !entry.scannedChapters.add(chapterKey)) return
            scanTextInto(
                text = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(rawText)),
                votes = entry.votes,
                speakerCounts = entry.regexSpeakerCounts,
                explicitlyNamed = entry.explicitlyNamed,
            )
            if (entry.ignoredNames.isNotEmpty()) {
                entry.ignoredNames.forEach {
                    entry.votes.remove(it)
                    entry.regexSpeakerCounts.remove(it)
                    entry.onnxSpeakerCounts.remove(it)
                    entry.explicitlyNamed.remove(it)
                }
            }
            entry.markDirty()
            entry.invalidateCache()
        }
    }

    /**
     * 收录单章 5 类 NER 抽取的实体（`PER` / `ROLE`，不依赖姓氏白名单）及同句共现的禁并实体对 [cannotLinkPairs]。
     */
    fun recordNerChapterEntities(
        bookId: String,
        chapterIndex: Int,
        entities: List<NerChunkTokenizer.BioSpan>,
        cannotLinkPairs: List<Pair<String, String>> = emptyList(),
    ) {
        if (bookId.isBlank()) return
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            entry.nerScannedChapters.add(chapterIndex)
            for (span in entities) {
                val name = NerChunkTokenizer.cleanEntityName(span.text, span.kind) ?: continue
                if (name in entry.ignoredNames) continue
                val kindStr = if (span.kind == NerChunkTokenizer.EntityKind.ROLE) "ROLE" else "PER"
                val rec = entry.nerEntities.getOrPut(name) { NerEntityRecord(kind = kindStr) }
                if (rec.kind != "PER" && kindStr == "PER") rec.kind = "PER"
                if (span.avgProb > rec.maxAvgProb) rec.maxAvgProb = span.avgProb
                rec.mentionCount++
                rec.chapters.add(chapterIndex)
            }
            for ((aRaw, bRaw) in cannotLinkPairs) {
                val a = sanitizeName(aRaw)
                val b = sanitizeName(bRaw)
                if (a.isNotEmpty() && b.isNotEmpty() && a != b) {
                    entry.cannotLink.add(cannotLinkKey(a, b))
                }
            }
            entry.markDirty()
            entry.invalidateCache()
        }
    }

    /** 输出指定实体的性别证据明细摘要，便于运行日志直接核对误判原因 */
    fun formatEvidenceSummary(bookId: String, names: Collection<String>, limit: Int = 12): String {
        if (bookId.isBlank() || names.isEmpty()) return ""
        synchronized(lock) {
            val entry = books[bookId] ?: return ""
            val aliasMap = buildAliasMapLocked(entry)
            val membersByCanon = aliasMap.entries.groupBy({ it.value }, { it.key })
            return names.asSequence()
                .map { aliasMap[it] ?: it }
                .distinct()
                .filter { it !in entry.ignoredNames }
                .sortedByDescending { canon ->
                    membersOfLocked(membersByCanon, canon).sumOf { (entry.genderEvidence[it]?.count ?: 0) * 10 + (entry.nerEntities[it]?.mentionCount ?: 0) }
                }
                .take(limit)
                .joinToString("；") { canon ->
                    val members = membersOfLocked(membersByCanon, canon)
                    var scoreSum = 0f
                    var effSum = 0f
                    var evCount = 0
                    var femaleVotes = 0
                    var maleVotes = 0
                    var priorSum = 0f
                    var tf = 0
                    var tm = 0
                    var pf = 0
                    var pm = 0
                    for (m in members) {
                        entry.genderEvidence[m]?.let { ev ->
                            scoreSum += ev.scoreSum
                            effSum += ev.effSum
                            evCount += ev.count
                            femaleVotes += ev.femaleVotes
                            maleVotes += ev.maleVotes
                            priorSum += ev.priorDeltaSum
                        }
                        entry.votes[m]?.let { v ->
                            tf += v.titleFemale
                            tm += v.titleMale
                            pf += v.pronounFemale
                            pm += v.pronounMale
                        }
                    }
                    val g = resolvedGenderForRawLocked(entry, canon)
                    val gTag = when (g) {
                        CharacterGender.FEMALE -> "F"
                        CharacterGender.MALE -> "M"
                        CharacterGender.UNKNOWN -> "U"
                    }
                    val scoreStr = String.format(java.util.Locale.US, "%.2f", scoreSum)
                    val effStr = String.format(java.util.Locale.US, "%.2f", effSum)
                    val priorStr = String.format(java.util.Locale.US, "%.1f", priorSum)
                    "$canon($gTag,s=$scoreStr,n=$evCount,vf=$femaleVotes/vm=$maleVotes,e=$effStr,p=$priorStr,tf=$tf/tm=$tm/pf=$pf/pm=$pm)"
                }
        }
    }

    /** 累积单条 `gender.int8.onnx` 校准证据与保守先验增量（统一按规范名写入；仅在新增或性别变化时刷新别名图，杜绝 O(N²) 抖动） */
    fun recordGenderEvidence(
        bookId: String,
        rawName: String,
        delta: GenderScorer.EvidenceDelta,
        priorDelta: Float = 0f,
    ) {
        if (bookId.isBlank()) return
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return
        if (delta.skipped && priorDelta == 0f) return
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            val aliasMap = buildAliasMapLocked(entry)
            val canon = aliasMap[name] ?: name
            if (name in entry.ignoredNames || canon in entry.ignoredNames) return
            val existed = canon in entry.genderEvidence
            val prevGender = if (existed) resolvedGenderForRawLocked(entry, canon) else CharacterGender.UNKNOWN
            val ev = entry.genderEvidence.getOrPut(canon) { GenderEvidence() }
            if (!delta.skipped) {
                ev.scoreSum += delta.scoreDelta
                ev.effSum += delta.effWeight
                ev.count++
                if (delta.scoreDelta > 0f) ev.femaleVotes++
                else if (delta.scoreDelta < 0f) ev.maleVotes++
            }
            ev.priorDeltaSum += priorDelta
            entry.markDirty()
            val newGender = resolvedGenderForRawLocked(entry, canon)
            if (!existed || newGender != prevGender) {
                entry.invalidateCache()
            } else {
                entry.invalidateResolvedCache()
            }
        }
    }

    /** 标记某角色已完成定向性别扫描（含全书 0 命中场景），统一按规范名写入避免反复重读全书 */
    fun markTargetedGenderScanned(bookId: String, rawName: String) {
        if (bookId.isBlank()) return
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            val aliasMap = buildAliasMapLocked(entry)
            val canon = aliasMap[name] ?: name
            if (name in entry.ignoredNames || canon in entry.ignoredNames) return
            val members = aliasMap.filterValues { it == canon }.keys
            entry.targetedGenderScanned.removeAll(members)
            entry.targetedGenderScanned.remove(name)
            entry.targetedGenderScanned.add(canon)
            entry.markDirty()
            entry.invalidateResolvedCache()
        }
    }

    /** 用全书 3 桶定向采样结果整体替换某角色的模型性别证据（统一按规范名存储并清理旧别名键） */
    fun replaceGenderEvidence(
        bookId: String,
        rawName: String,
        deltas: List<GenderScorer.EvidenceDelta>,
        priorDeltaSum: Float = 0f,
    ) {
        if (bookId.isBlank()) return
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            val aliasMap = buildAliasMapLocked(entry)
            val canon = aliasMap[name] ?: name
            if (name in entry.ignoredNames || canon in entry.ignoredNames) return
            val ev = GenderEvidence(priorDeltaSum = priorDeltaSum)
            for (d in deltas) {
                if (!d.skipped) {
                    ev.scoreSum += d.scoreDelta
                    ev.effSum += d.effWeight
                    ev.count++
                    if (d.scoreDelta > 0f) ev.femaleVotes++
                    else if (d.scoreDelta < 0f) ev.maleVotes++
                }
            }
            val members = aliasMap.filterValues { it == canon }.keys
            for (m in members) {
                if (m != canon) {
                    entry.genderEvidence.remove(m)
                    entry.targetedGenderScanned.remove(m)
                }
            }
            if (name != canon) {
                entry.genderEvidence.remove(name)
                entry.targetedGenderScanned.remove(name)
            }
            entry.genderEvidence[canon] = ev
            entry.targetedGenderScanned.add(canon)
            entry.markDirty()
            entry.invalidateCache()
        }
    }

    private fun membersOfLocked(membersByCanon: Map<String, List<String>>, canon: String): Set<String> =
        LinkedHashSet<String>().apply {
            add(canon)
            addAll(membersByCanon[canon].orEmpty())
        }

    /** 返回已确认角色（含 NER 合格实体 / 手动项 / 高置信 ONNX 说话人，排除纯泛称）中尚未做全书 3 桶定向性别采样的角色名（按热度排序） */
    fun untargetedConfirmedSpeakers(bookId: String, limit: Int = 15): List<String> {
        if (bookId.isBlank() || limit <= 0) return emptyList()
        synchronized(lock) {
            val entry = books[bookId] ?: return emptyList()
            val aliasMap = buildAliasMapLocked(entry)
            val membersByCanon = aliasMap.entries.groupBy({ it.value }, { it.key })
            val candidates = LinkedHashSet<String>()
            candidates.addAll(entry.onnxSpeakerCounts.keys)
            candidates.addAll(entry.nerEntities.keys)
            candidates.removeAll(entry.ignoredNames)
            return candidates.asSequence()
                .map { aliasMap[it] ?: it }
                .distinct()
                .filter { canon ->
                    val members = membersOfLocked(membersByCanon, canon)
                    !isPureGenericTitle(canon) &&
                        canon !in entry.ignoredNames &&
                        canon !in entry.manualOverrides &&
                        members.none { it in entry.manualOverrides } &&
                        canon !in entry.targetedGenderScanned &&
                        members.any { isConfirmedCharacter(entry, it) }
                }
                .sortedWith(
                    compareBy<String> { canon ->
                        val members = membersOfLocked(membersByCanon, canon)
                        val spk = members.sumOf { effectiveSpeakerCountLocked(entry, it) }
                        val mentions = members.sumOf { entry.nerEntities[it]?.mentionCount ?: 0 }
                        val chapters = members.flatMapTo(HashSet()) { entry.nerEntities[it]?.chapters.orEmpty() }.size
                        val kind = if (members.any { entry.nerEntities[it]?.kind == "PER" }) "PER"
                        else entry.nerEntities[canon]?.kind ?: "PER"
                        val minor = spk == 0 && (kind == "ROLE" || isDescriptiveGenericTitle(canon) || (mentions < 2 && chapters < 2))
                        if (minor) 1 else 0
                    }.thenByDescending { canon ->
                        membersOfLocked(membersByCanon, canon).sumOf { (entry.onnxSpeakerCounts[it] ?: 0) * 10 + (entry.nerEntities[it]?.mentionCount ?: 0) }
                    }
                )
                .take(limit)
                .toList()
        }
    }

    /** 手动合并别名：[aliasRaw] 并入 [targetCanonicalRaw]，持久化且不被后续自动重扫覆盖 */
    fun mergeAlias(bookId: String, aliasRaw: String, targetCanonicalRaw: String): Boolean {
        if (bookId.isBlank()) return false
        val alias = sanitizeName(aliasRaw)
        val target = sanitizeName(targetCanonicalRaw)
        if (alias.isEmpty() || target.isEmpty() || alias == target) return false
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            val resolvedTarget = followManualAliasLocked(entry, target)
            if (alias == resolvedTarget) return false
            entry.manualAliases[alias] = resolvedTarget
            // 清除环或旧二级映射指向 alias 的条目
            for ((k, v) in entry.manualAliases.entries.toList()) {
                if (v == alias) entry.manualAliases[k] = resolvedTarget
            }
            val movedVoice = entry.manualVoices.remove(alias)
            if (movedVoice != null && resolvedTarget !in entry.manualVoices) {
                entry.manualVoices[resolvedTarget] = movedVoice
            }
            entry.cannotLink.remove(cannotLinkKey(alias, resolvedTarget))
            entry.markDirty()
            entry.invalidateCache()
        }
        return true
    }

    /** 手动拆分别名：移除映射并加入禁并集，防止自动归并再次误并 */
    fun splitAlias(bookId: String, aliasRaw: String): Boolean {
        if (bookId.isBlank()) return false
        val alias = sanitizeName(aliasRaw)
        if (alias.isEmpty()) return false
        synchronized(lock) {
            val entry = books[bookId] ?: return false
            val map = buildAliasMapLocked(entry)
            val prevCanon = entry.manualAliases.remove(alias) ?: map[alias] ?: return false
            entry.cannotLink.add(cannotLinkKey(alias, prevCanon))
            entry.markDirty()
            entry.invalidateCache()
        }
        return true
    }

    /**
     * 仅收录 ONNX 高置信度对白说话人作为候选角色（绝不直接注入性别票）：
     * - M1 已启用时彻底移除 `COMMON_SURNAMES` 拦截，兼容外文名/冷门姓/昵称（反向补链！）；
     * - M1 未启用（纯规则兜底）时继续走 `isPlausibleName` 防脏词。
     */
    fun recordOnnxSpeaker(
        bookId: String,
        rawSpan: String,
        contextText: String = "",
        spanCharStart: Int = -1,
    ): String? {
        if (bookId.isBlank()) return null
        val span = sanitizeName(rawSpan)
        if (span.isEmpty() || span == "她" || span == "他" || span == "她们" || span == "他们" || span == "它们") return null

        val useWhitelistFree = synchronized(lock) { books[bookId]?.nerScannedChapters?.isNotEmpty() == true }
        var candidate: String? = null
        if (useWhitelistFree) {
            if (span.length in 2..3 && spanCharStart > 0 && spanCharStart <= contextText.length) {
                val prevCh = contextText[spanCharStart - 1]
                if (isCjk(prevCh)) {
                    val extended = "$prevCh$span"
                    synchronized(lock) {
                        val entry = books[bookId]
                        if (entry != null && (extended in entry.nerEntities || extended in entry.manualOverrides)) {
                            candidate = extended
                        }
                    }
                }
            }
            if (candidate == null) {
                val knownKind = synchronized(lock) {
                    if (books[bookId]?.nerEntities?.get(span)?.kind == "ROLE") NerChunkTokenizer.EntityKind.ROLE
                    else NerChunkTokenizer.EntityKind.PER
                }
                val cleaned = NerChunkTokenizer.cleanEntityName(span, knownKind)
                if (cleaned != null && !isPureGenericTitle(cleaned)) {
                    candidate = cleaned
                }
            }
        } else {
            if (span.length in 2..3 && spanCharStart > 0 && spanCharStart <= contextText.length) {
                val prevCh = contextText[spanCharStart - 1]
                if (isCjk(prevCh)) {
                    val extended = "$prevCh$span"
                    if (isPlausibleName(extended) && !isPureGenericTitle(extended)) {
                        candidate = extended
                    }
                }
            }
            if (candidate == null) {
                if (isPlausibleName(span) && !isPureGenericTitle(span)) {
                    candidate = span
                } else {
                    val stripped = NEUTRAL_TITLE_SUFFIX_REGEX.replace(span, "")
                    if (stripped.length in 2..4 && stripped != span && isPlausibleName(stripped) && !isPureGenericTitle(stripped)) {
                        candidate = stripped
                    }
                }
            }
        }
        val finalName = candidate ?: return null
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            if (finalName in entry.ignoredNames) return null
            val existed = (entry.onnxSpeakerCounts[finalName] ?: 0) > 0
            entry.onnxSpeakerCounts[finalName] = (entry.onnxSpeakerCounts[finalName] ?: 0) + 1
            entry.markDirty()
            if (existed) entry.invalidateResolvedCache() else entry.invalidateCache()
        }
        return finalName
    }

    /** 手动设置/新增角色性别（最高优先级，不会被后续自动扫章覆盖） */
    fun setManualRole(bookId: String, rawName: String, role: DialogRole): Boolean {
        if (bookId.isBlank() || role == DialogRole.NARRATION) return false
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return false
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            entry.ignoredNames.remove(name)
            entry.manualOverrides[name] = role
            entry.markDirty()
            entry.invalidateCache()
        }
        return true
    }

    /** 撤销某角色的手动更正（若有自动票数则恢复自动识别结果，否则从列表移除） */
    fun clearManualRole(bookId: String, rawName: String): Boolean {
        if (bookId.isBlank()) return false
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return false
        synchronized(lock) {
            val entry = books[bookId] ?: return false
            val removed = entry.manualOverrides.remove(name) != null
            if (removed) {
                entry.markDirty()
                entry.invalidateCache()
            }
            return removed
        }
    }

    /** 删除并屏蔽某条角色记录（防止非人名脏词在后续扫章中重新出现） */
    fun removeCharacter(bookId: String, rawName: String): Boolean {
        if (bookId.isBlank()) return false
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return false
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            val aliasMap = buildAliasMapLocked(entry)
            val targets = LinkedHashSet<String>(4).apply {
                add(name)
                for ((a, c) in aliasMap) {
                    if (c == name) add(a)
                }
            }
            for (t in targets) {
                entry.manualOverrides.remove(t)
                entry.manualVoices.remove(t)
                entry.votes.remove(t)
                entry.regexSpeakerCounts.remove(t)
                entry.onnxSpeakerCounts.remove(t)
                entry.explicitlyNamed.remove(t)
                entry.nerEntities.remove(t)
                entry.genderEvidence.remove(t)
                entry.targetedGenderScanned.remove(t)
                entry.manualAliases.remove(t)
                entry.manualAliases.entries.removeAll { it.value == t }
                entry.ignoredNames.add(t)
            }
            entry.markDirty()
            entry.invalidateCache()
        }
        return true
    }

    /** 批量删除并屏蔽多条角色记录（连带清理其下自动归并别名，防止删完次要主名后别名重新冒出） */
    fun removeCharacters(bookId: String, rawNames: Collection<String>): Int {
        if (bookId.isBlank() || rawNames.isEmpty()) return 0
        val cleanNames = rawNames.map { sanitizeName(it) }.filter { it.isNotEmpty() }.distinct()
        if (cleanNames.isEmpty()) return 0
        var removed = 0
        synchronized(lock) {
            val entry = getOrCreateBookLocked(bookId)
            val aliasMap = buildAliasMapLocked(entry)
            val toPurge = LinkedHashSet<String>(cleanNames.size * 2)
            for (name in cleanNames) {
                toPurge.add(name)
                for ((a, c) in aliasMap) {
                    if (c == name) toPurge.add(a)
                }
            }
            for (name in toPurge) {
                entry.manualOverrides.remove(name)
                entry.manualVoices.remove(name)
                entry.votes.remove(name)
                entry.regexSpeakerCounts.remove(name)
                entry.onnxSpeakerCounts.remove(name)
                entry.explicitlyNamed.remove(name)
                entry.nerEntities.remove(name)
                entry.genderEvidence.remove(name)
                entry.targetedGenderScanned.remove(name)
                entry.manualAliases.remove(name)
                entry.manualAliases.entries.removeAll { it.value == name }
                entry.ignoredNames.add(name)
            }
            removed = cleanNames.size
            if (removed > 0) {
                entry.markDirty()
                entry.invalidateCache()
            }
        }
        return removed
    }

    /** 手动绑定或清除某角色的专属离线音色（传入 null/空串表示取消绑定，恢复跟随默认男/女对白音色） */
    fun setManualVoice(bookId: String, rawName: String, modelId: String?): Boolean {
        if (bookId.isBlank()) return false
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return false
        val cleanModel = modelId?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { TtsModels.normalizeId(it) }
            ?.takeIf { it != TtsModels.SYSTEM }
        synchronized(lock) {
            val entry = if (cleanModel == null) {
                books[bookId] ?: return false
            } else {
                getOrCreateBookLocked(bookId)
            }
            val canon = buildAliasMapLocked(entry)[name] ?: name
            if (cleanModel == null) {
                val removedDirect = entry.manualVoices.remove(name) != null
                val removedCanon = if (canon != name) entry.manualVoices.remove(canon) != null else false
                if (!removedDirect && !removedCanon) return false
            } else {
                entry.ignoredNames.remove(name)
                entry.ignoredNames.remove(canon)
                entry.manualVoices[canon] = cleanModel
                if (canon != name) entry.manualVoices.remove(name)
            }
            entry.markDirty()
            entry.invalidateCache()
        }
        return true
    }

    /** 查询指定角色名（支持别名归并）是否绑定了专属离线音色 ID */
    fun lookupVoiceModel(bookId: String, rawName: String): String? {
        val name = sanitizeName(rawName)
        if (bookId.isBlank() || name.isEmpty()) return null
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized null
            if (name in entry.ignoredNames) return@synchronized null
            entry.manualVoices[name]?.let { return@synchronized it }
            val canon = buildAliasMapLocked(entry)[name] ?: return@synchronized null
            if (canon in entry.ignoredNames) return@synchronized null
            entry.manualVoices[canon]
        }
    }

    /** 本书是否至少有一个角色绑定了专属离线音色 */
    fun hasAnyManualVoice(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        return synchronized(lock) { books[bookId]?.manualVoices?.isNotEmpty() == true }
    }

    /** 返回本书所有生效的角色专属音色映射（含别名展开），供剧本引擎和合成路由快速查表 */
    fun resolvedVoiceModelsMap(bookId: String): Map<String, String> {
        if (bookId.isBlank()) return emptyMap()
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized emptyMap()
            if (entry.manualVoices.isEmpty()) return@synchronized emptyMap()
            val aliasMap = buildAliasMapLocked(entry)
            val out = HashMap<String, String>(entry.manualVoices.size * 2)
            for ((name, modelId) in entry.manualVoices) {
                if (name in entry.ignoredNames) continue
                val canon = aliasMap[name] ?: name
                if (canon in entry.ignoredNames) continue
                out[name] = modelId
                out[canon] = modelId
            }
            for ((alias, canon) in aliasMap) {
                if (alias in entry.ignoredNames || canon in entry.ignoredNames) continue
                val modelId = out[canon] ?: entry.manualVoices[canon]
                if (modelId != null) out[alias] = modelId
            }
            out
        }
    }

    internal fun directTitleRole(name: String): DialogRole? = directTitleRoleStatic(name)

    private fun followManualAliasLocked(entry: BookEntry, start: String): String {
        var cur = start
        val seen = HashSet<String>()
        while (seen.add(cur)) {
            cur = entry.manualAliases[cur] ?: break
        }
        return cur
    }

    private fun resolveCombinedGenderLocked(
        entry: BookEntry,
        members: List<String>,
        canonicalName: String,
    ): Pair<CharacterGender, Boolean> {
        var scoreSum = 0f
        var effSum = 0f
        var evCount = 0
        var priorSum = 0f
        var femaleVotes = 0
        var maleVotes = 0
        var sf = 0
        var wf = 0
        var sm = 0
        var tf = 0
        var tm = 0
        var pf = 0
        var pm = 0
        for (m in members) {
            entry.genderEvidence[m]?.let { ev ->
                scoreSum += ev.scoreSum
                effSum += ev.effSum
                evCount += ev.count
                priorSum += ev.priorDeltaSum
                femaleVotes += ev.femaleVotes
                maleVotes += ev.maleVotes
            }
            entry.votes[m]?.let { v ->
                sf += v.strongFemale
                wf += v.weakFemale
                sm += v.strongMale
                tf += v.titleFemale
                tm += v.titleMale
                pf += v.pronounFemale
                pm += v.pronounMale
            }
        }
        val nameTitleG = when (directTitleRole(canonicalName)) {
            DialogRole.FEMALE -> CharacterGender.FEMALE
            DialogRole.MALE -> CharacterGender.MALE
            DialogRole.NARRATION, null -> CharacterGender.UNKNOWN
        }
        val aggVotes = GenderVotes(sf, wf, sm, tf, tm, pf, pm)
        val hasRuleConflict = aggVotes.hasConflict()

        // 注意：modelNetMarginRatio 是净差比 |F-M|/(F+M)，不是胜方占比 max(F,M)/(F+M)
        // （0.70f ≈ 85%:15%，0.20f ≈ 60%:40%）
        val modelVoteTotal = femaleVotes + maleVotes
        val modelNetMarginRatio = if (modelVoteTotal > 0) abs(femaleVotes - maleVotes).toFloat() / modelVoteTotal.toFloat() else 0f
        val isModelSwing = modelVoteTotal >= MODEL_SWING_MIN_VOTES && modelNetMarginRatio < MODEL_SWING_MIN_NET_MARGIN

        // 1. 名称本身自带明确性别称谓（如 临安公主 / 族长夫人 / 阿宝叔 / 二小姐）：
        //    仅当 100M 性别模型具备高置信反向共识时才允许覆盖（绝不让全文旧正则 tf/tm 压死 100M 性别模型）
        if (nameTitleG != CharacterGender.UNKNOWN) {
            val strongOppositeConsensus = !isModelSwing &&
                evCount >= MODEL_OVERRIDE_TITLE_MIN_COUNT &&
                modelNetMarginRatio >= MODEL_OVERRIDE_TITLE_MIN_NET_MARGIN &&
                abs(scoreSum) >= MODEL_OVERRIDE_TITLE_MIN_ABS_SCORE &&
                ((nameTitleG == CharacterGender.FEMALE && scoreSum < 0f) ||
                    (nameTitleG == CharacterGender.MALE && scoreSum > 0f))
            if (!strongOppositeConsensus) {
                return nameTitleG to false
            }
        }

        // 2. gender.int8.onnx（A1-Clean-Drop）校准聚合（带五五开摇摆保护：票数>=4 且净差比<0.20 [≈60%:40%以内] 时不硬锁）
        val modelGender = GenderScorer.decideGender(scoreSum = scoreSum, effSum = effSum, minEff = 0f)
        if (modelGender != CharacterGender.UNKNOWN && !isModelSwing) {
            return modelGender to false
        }

        // 3. 模型证据不足/UNKNOWN 或五五开摇摆（及纯规则模式）时，走严格无冲突规则证据（显式称谓/自称/呼语/双主语代词）
        val ruleGender = aggVotes.resolvedGenderStrict()
        if (ruleGender != CharacterGender.UNKNOWN) {
            return ruleGender to false
        }

        // 4. 保守称谓/自称先验救援（仅在模型 UNKNOWN 且无反向规则冲突时生效；对名称自身最多计一次，不逐提及累加）
        if (!hasRuleConflict) {
            val effectivePrior = if (abs(priorSum) >= 1f) priorSum else GenderScorer.priorScoreText(canonicalName)
            if (abs(effectivePrior) >= 1f) {
                val rescued = if (effectivePrior > 0f) CharacterGender.FEMALE else CharacterGender.MALE
                return rescued to false
            }
            // 仅允许「手动归并别名」或「完整主名+称谓后缀」（如 许七安公子 / 林清寒师姐）反推救援主名性别；
            // 严禁单姓自动归并别名参与反推，杜绝冷启动阶段把未知性别主角误反转为异性
            val memberTitleRoles = members.asSequence()
                .filter { m ->
                    m != canonicalName && (
                        m in entry.manualAliases ||
                            (m.startsWith(canonicalName) && m.length > canonicalName.length)
                        )
                }
                .mapNotNull { directTitleRole(it) }
                .distinct()
                .toList()
            if (memberTitleRoles.size == 1 && !isModelSwing) {
                return when (memberTitleRoles[0]) {
                    DialogRole.FEMALE -> CharacterGender.FEMALE to false
                    DialogRole.MALE -> CharacterGender.MALE to false
                    DialogRole.NARRATION -> CharacterGender.UNKNOWN to false
                }
            }
        }

        return CharacterGender.UNKNOWN to (hasRuleConflict || isModelSwing)
    }

    private fun resolvedGenderForRawLocked(entry: BookEntry, name: String): CharacterGender {
        entry.manualOverrides[name]?.let {
            return if (it == DialogRole.FEMALE) CharacterGender.FEMALE else CharacterGender.MALE
        }
        return resolveCombinedGenderLocked(entry, listOf(name), name).first
    }

    /**
     * 六重高精度确定性别名候选匹配（每条均受“全书唯一 + 性别不冲突 + 不在 cannotLink”三重保护）：
     * 1. 昵称前缀：`阿X / 小X / 老X` -> 唯一以 `X` 结尾的 2..4 字人名（如 `阿澈` -> `褚澈`）；
     * 2. 完整名+称谓/职业后缀：`林清寒师姐` / `许七安大人` / `陈野峰主` -> 已在池中的完整名（及 `宝叔` -> `阿宝叔`）；
     * 3. 唯一 2 字尾名：`清寒` -> `林清寒`、`七安` -> `许七安`、`晓晓` -> `周晓晓`；
     * 4. 唯一“单姓+称谓/官职”：`林师姐` / `林姑娘` -> `林清寒`、`许大人` / `许银锣` -> `许七安`、`魏公` -> `魏渊`；
     * 5. 外文译名中点简称：`克莱恩` -> `克莱恩·莫雷蒂`、`奥黛丽` -> `奥黛丽·霍尔`；
     * 6. NER 低频 2 字前缀切碎残片吸收：`许七`（极低频）-> 主导 3 字全名 `许七安`（仅当全书唯一且主导频次 >= 3x）。
     */
    private fun aliasCoreCandidateLocked(
        entry: BookEntry,
        alias: String,
        candidates: Set<String>,
        includeSurnameTitle: Boolean = true,
    ): List<String> {
        val gAlias = resolvedGenderForRawLocked(entry, alias)
        fun isCompatible(cand: String): Boolean {
            if (cand == alias) return false
            if (cannotLinkKey(alias, cand) in entry.cannotLink) return false
            val gCand = resolvedGenderForRawLocked(entry, cand)
            if (gAlias != CharacterGender.UNKNOWN && gCand != CharacterGender.UNKNOWN && gAlias != gCand) return false
            return true
        }
        fun isBareFullPersonName(c: String): Boolean =
            c.length in 2..4 &&
                c.all(::isCjk) &&
                c[0] !in NICKNAME_PREFIXES &&
                !isPureGenericTitle(c) &&
                !isDescriptiveGenericTitle(c) &&
                directTitleRoleStatic(c) == null &&
                !SURNAME_TITLE_ALIAS_REGEX.matches(c)

        // 规则 1：阿X / 小X / 老X -> 完整名以 X 结尾（长度 2..4，如 阿澈 -> 褚澈）
        if (alias.length == 2 && alias[0] in NICKNAME_PREFIXES) {
            val tail = alias[1]
            val matches = ArrayList<String>(2)
            for (c in candidates) {
                if (c != alias && c.length in 2..4 && c.endsWith(tail) && c[0] !in NICKNAME_PREFIXES &&
                    !isPureGenericTitle(c) && !isDescriptiveGenericTitle(c) && isCompatible(c)
                ) {
                    matches.add(c)
                }
            }
            if (matches.isNotEmpty()) return matches
        }

        // 规则 2：完整名 + 称谓/职业后缀（如 林清寒师姐 -> 林清寒、陈野峰主 -> 陈野、宝叔 -> 阿宝叔）
        val stripped = EXPANDED_TITLE_SUFFIX_REGEX.replace(alias, "")
        if (stripped != alias && stripped.length >= 2 && stripped in candidates && isCompatible(stripped)) {
            return listOf(stripped)
        }
        if (alias.length == 2 && alias.last() in KINSHIP_SUFFIXES) {
            val matches = ArrayList<String>(2)
            for (c in candidates) {
                if (c != alias && c.length == 3 && c.endsWith(alias) && c[0] in NICKNAME_PREFIXES && isCompatible(c)) {
                    matches.add(c)
                }
            }
            if (matches.isNotEmpty()) return matches
        }

        // 规则 3：全书唯一 2 字尾名 -> 3 字完整人名（如 清寒 -> 林清寒、七安 -> 许七安、晓晓 -> 周晓晓）
        if (alias.length == 2 && alias.all(::isCjk) && alias[0] !in NICKNAME_PREFIXES &&
            !isPureGenericTitle(alias) && directTitleRoleStatic(alias) == null && !SURNAME_TITLE_ALIAS_REGEX.matches(alias)
        ) {
            val matches = ArrayList<String>(2)
            for (c in candidates) {
                if (c.length == 3 && c.endsWith(alias) && isBareFullPersonName(c) && isCompatible(c)) {
                    matches.add(c)
                }
            }
            if (matches.size == 1) return matches
        }

        // 规则 4：全书唯一“单姓 + 称谓/尊称/官职” -> 同姓 2..3 字完整人名（如 林师姐 -> 林清寒、许大人 -> 许七安、魏公 -> 魏渊）
        // 安全锁：若称谓自身带明确性别（如 林师姐=女 / 许公子=男），严格要求目标主名已具备同性别确认（拒绝与 UNKNOWN 盲并），
        // 彻底杜绝冷启动期同姓异性配角（林师姐）误并到尚未定性的男主角（林动）身上！
        if (includeSurnameTitle) {
            val surnameMatch = SURNAME_TITLE_ALIAS_REGEX.matchEntire(alias)
            if (surnameMatch != null && !isPureGenericTitle(alias) && !isDescriptiveGenericTitle(alias)) {
                val surname = surnameMatch.groupValues[1][0]
                if (surname in COMMON_SURNAMES) {
                    val titleGender = when (directTitleRoleStatic(alias)) {
                        DialogRole.FEMALE -> CharacterGender.FEMALE
                        DialogRole.MALE -> CharacterGender.MALE
                        DialogRole.NARRATION, null -> CharacterGender.UNKNOWN
                    }
                    val matches = ArrayList<String>(2)
                    for (c in candidates) {
                        if (c.length in 2..3 && c[0] == surname && isBareFullPersonName(c) && isCompatible(c)) {
                            if (titleGender != CharacterGender.UNKNOWN &&
                                resolvedGenderForRawLocked(entry, c) != titleGender
                            ) {
                                continue
                            }
                            matches.add(c)
                        }
                    }
                    if (matches.size == 1) return matches
                }
            }
        }

        // 规则 5：外文译名中点简称 -> 唯一完整译名（如 克莱恩 -> 克莱恩·莫雷蒂、奥黛丽 -> 奥黛丽·霍尔）
        if (alias.length >= 2 && '·' !in alias && '・' !in alias) {
            val matches = ArrayList<String>(2)
            for (c in candidates) {
                if (('·' in c || '・' in c) && isCompatible(c)) {
                    val segs = c.split('·', '・')
                    if (segs.any { it == alias }) {
                        matches.add(c)
                    }
                }
            }
            if (matches.size == 1) return matches
        }

        // 规则 6：NER 2 字前缀切碎残片吸收（如 许七 -> 许七安；仅当全书唯一 3 字前缀匹配且低频残片 score <= 2、主名主导 >= 3x）
        if (alias.length == 2 && alias.all(::isCjk) &&
            alias !in entry.manualOverrides && alias !in entry.manualVoices &&
            alias[0] !in NICKNAME_PREFIXES && !isPureGenericTitle(alias) &&
            directTitleRoleStatic(alias) == null && !SURNAME_TITLE_ALIAS_REGEX.matches(alias)
        ) {
            val aliasScore = effectiveSpeakerCountLocked(entry, alias) * 4 + (entry.nerEntities[alias]?.mentionCount ?: 0)
            if (aliasScore in 1..2) {
                val prefixCandidates = ArrayList<String>(2)
                for (c in candidates) {
                    if (c.length == 3 && c.startsWith(alias) && isBareFullPersonName(c)) {
                        prefixCandidates.add(c)
                    }
                }
                if (prefixCandidates.size == 1) {
                    val only = prefixCandidates[0]
                    val targetScore = effectiveSpeakerCountLocked(entry, only) * 4 + (entry.nerEntities[only]?.mentionCount ?: 0)
                    if (targetScore >= maxOf(4, aliasScore * 3) && isCompatible(only)) {
                        return listOf(only)
                    }
                }
            }
        }

        return emptyList()
    }

    /** 计算确定性别名归并映射（manualAliases 优先；自动合并须同时满足：唯一候选 + 性别不冲突 + 不在 cannotLink） */
    private fun buildAliasMapLocked(entry: BookEntry): Map<String, String> {
        entry.autoAliasCache?.let { return it }
        val result = HashMap<String, String>()
        for ((a, c) in entry.manualAliases) {
            if (a in entry.ignoredNames || c in entry.ignoredNames) continue
            val root = followManualAliasLocked(entry, c)
            if (root != a) result[a] = root
        }
        val pool = LinkedHashSet<String>()
        val nerActive = entry.nerScannedChapters.isNotEmpty()
        pool.addAll(entry.manualOverrides.keys)
        pool.addAll(entry.manualVoices.keys)
        pool.addAll(entry.onnxSpeakerCounts.keys)
        pool.addAll(entry.nerEntities.keys)
        if (!nerActive) {
            pool.addAll(entry.regexSpeakerCounts.keys)
            pool.addAll(entry.explicitlyNamed)
        }
        pool.removeAll(entry.ignoredNames)

        fun resolveRoot(start: String): String {
            var cur = start
            val seen = HashSet<String>(4)
            while (seen.add(cur)) {
                cur = result[cur] ?: break
            }
            return cur
        }

        if (pool.size >= 2) {
            // Pass 1：先执行高确定性结构归并（昵称前缀 / 完整名后缀 / 2字尾名 / 外文译名中点 / NER 2字切碎前缀吸收），
            // 确保诸如「许七 -> 许七安」「许七安大人 -> 许七安」先收敛为单一规范主名，避免干扰 Pass 2 的单姓称谓匹配。
            for (name in pool) {
                if (name in result || name in entry.manualOverrides) continue
                val targets = aliasCoreCandidateLocked(entry, name, pool, includeSurnameTitle = false)
                    .map { resolveRoot(it) }
                    .distinct()
                if (targets.size != 1) continue // 候选不唯一（如林澈与褚澈共存），严禁误并！
                val target = targets[0]
                if (target == name || cannotLinkKey(name, target) in entry.cannotLink) continue
                val gA = resolvedGenderForRawLocked(entry, name)
                val gB = resolvedGenderForRawLocked(entry, target)
                if (gA != CharacterGender.UNKNOWN && gB != CharacterGender.UNKNOWN && gA != gB) continue
                val nameScore = effectiveSpeakerCountLocked(entry, name) + (entry.nerEntities[name]?.mentionCount ?: 0)
                val targetScore = effectiveSpeakerCountLocked(entry, target) + (entry.nerEntities[target]?.mentionCount ?: 0)
                val nameIsTitledOrNick = name[0] in NICKNAME_PREFIXES ||
                    SURNAME_TITLE_ALIAS_REGEX.matches(name) ||
                    EXPANDED_TITLE_SUFFIX_REGEX.containsMatchIn(name)
                val targetIsFull = (target.length >= name.length && target[0] !in NICKNAME_PREFIXES) || nameIsTitledOrNick
                if (targetIsFull || targetScore >= nameScore) {
                    result[name] = target
                }
            }
            for (k in result.keys.toList()) {
                val root = resolveRoot(k)
                if (root != k) result[k] = root
            }

            // Pass 2：在已收敛的活跃规范主名集合上执行「单姓 + 称谓/官职」归并（如 许银锣/许公子 -> 许七安、林师姐 -> 林清寒）
            val activeRoots = pool.filterTo(LinkedHashSet(pool.size)) { it !in result }
            for (name in activeRoots) {
                if (name in result || name in entry.manualOverrides || !SURNAME_TITLE_ALIAS_REGEX.matches(name)) continue
                val targets = aliasCoreCandidateLocked(entry, name, activeRoots, includeSurnameTitle = true)
                    .map { resolveRoot(it) }
                    .distinct()
                if (targets.size != 1) continue
                val target = targets[0]
                if (target == name || cannotLinkKey(name, target) in entry.cannotLink) continue
                val gA = resolvedGenderForRawLocked(entry, name)
                val gB = resolvedGenderForRawLocked(entry, target)
                if (gA != CharacterGender.UNKNOWN && gB != CharacterGender.UNKNOWN && gA != gB) continue
                result[name] = target
            }
            // 拍平传递链（确保 alias -> 最终规范主名，一步直达）
            for (k in result.keys.toList()) {
                val root = resolveRoot(k)
                if (root != k) result[k] = root
            }
        }
        entry.autoAliasCache = result
        return result
    }

    /** NER 模型启用时仅统计真实 speaker ONNX 说话次数；纯规则模式统计 regex + ONNX */
    private fun effectiveSpeakerCountLocked(entry: BookEntry, name: String): Int {
        val onnxSc = entry.onnxSpeakerCounts[name] ?: 0
        return if (entry.nerScannedChapters.isNotEmpty()) onnxSc else (entry.regexSpeakerCounts[name] ?: 0) + onnxSc
    }

    /**
     * NER 合格门槛（`ner-6L` 泛称误收仅 0.82%，无需强等角色先开口翻车才入表）：
     * - 说话 >= 2 次：`maxAvgProb >= 0.85f`；
     * - 说话 == 1 次：`maxAvgProb >= 0.90f`，或 `PER` 且提及 >= 2 次且 `>= 0.85f`；
     * - 尚未开口（`speakerCount == 0`）：`PER` 满足单次 `>= 0.90f` 或高频提及（`mentionCount >= 2`）`>= 0.85f` 即入表；
     *   `ROLE` 保持严格 `>= 0.90f` 且跨 >= 2 章或提及 >= 2 次。
     */
    private fun isNerQualified(entry: BookEntry, name: String, speakerCount: Int): Boolean {
        val rec = entry.nerEntities[name] ?: return false
        return when {
            speakerCount >= 2 -> rec.maxAvgProb >= NerChunkTokenizer.HIGH_FREQ_PROB_THRESHOLD
            speakerCount == 1 -> rec.maxAvgProb >= NerChunkTokenizer.SINGLE_SHOT_PROB_THRESHOLD ||
                (rec.kind == "PER" && rec.mentionCount >= 2 && rec.maxAvgProb >= NerChunkTokenizer.HIGH_FREQ_PROB_THRESHOLD)
            rec.kind == "PER" ->
                (rec.mentionCount >= 2 && rec.maxAvgProb >= NerChunkTokenizer.HIGH_FREQ_PROB_THRESHOLD) ||
                    rec.maxAvgProb >= NerChunkTokenizer.SINGLE_SHOT_PROB_THRESHOLD
            else -> rec.maxAvgProb >= NerChunkTokenizer.SINGLE_SHOT_PROB_THRESHOLD &&
                (rec.chapters.size >= 2 || rec.mentionCount >= 2)
        }
    }

    /** 只有“手动项 / 经 NER 合格确认的角色 / 高置信 speaker ONNX 说话人”才进入角色表与定向采样（排除纯泛称；NER 启用后严禁 regex-only 绕过） */
    private fun isConfirmedCharacter(entry: BookEntry, name: String): Boolean {
        if (name in entry.manualOverrides) return true
        if (entry.nerScannedChapters.isNotEmpty()) {
            if (isPureGenericTitle(name)) return false
            val onnxSc = entry.onnxSpeakerCounts[name] ?: 0
            if (isNerQualified(entry, name, onnxSc)) return true
            if (onnxSc >= 1 && name !in entry.nerEntities && NerChunkTokenizer.cleanEntityName(name) != null) return true
            return false
        }
        val sc = (entry.regexSpeakerCounts[name] ?: 0) + (entry.onnxSpeakerCounts[name] ?: 0)
        if (name in entry.explicitlyNamed) return true
        if (sc >= 2) return true
        val v = entry.votes[name]
        if (sc >= 1 && v != null && (v.strongFemale + v.strongMale >= 1)) return true
        if (sc >= 1 && directTitleRole(name) != null) return true
        return false
    }

    /** 获取当前书维护的角色性别表快照：展示全部确认角色（NER 合格角色 + 高置信说话人 + 手动项） */
    fun listCharacters(bookId: String, includeUnspoken: Boolean = true): List<BookCharacterEntry> {
        if (bookId.isBlank()) return emptyList()
        synchronized(lock) {
            val entry = books[bookId] ?: return emptyList()
            val aliasMap = buildAliasMapLocked(entry)
            val groupedAliases = HashMap<String, MutableList<String>>()
            for ((a, c) in aliasMap) {
                groupedAliases.getOrPut(c) { ArrayList(2) }.add(a)
            }
            val nerActive = entry.nerScannedChapters.isNotEmpty()
            val allNames = LinkedHashSet<String>()
            allNames.addAll(entry.manualOverrides.keys)
            allNames.addAll(entry.manualVoices.keys)
            allNames.addAll(entry.onnxSpeakerCounts.keys)
            allNames.addAll(entry.nerEntities.keys)
            if (!nerActive) {
                allNames.addAll(entry.regexSpeakerCounts.keys)
                allNames.addAll(entry.explicitlyNamed)
            }

            val result = ArrayList<BookCharacterEntry>(allNames.size)
            val mentionWeight = HashMap<String, Int>(allNames.size)
            for (name in allNames) {
                if (name in entry.ignoredNames) continue
                if (name in aliasMap) continue
                val members = listOf(name) + (groupedAliases[name]?.sorted().orEmpty())
                val totalSpeakerCount = members.sumOf { effectiveSpeakerCountLocked(entry, it) }
                val isManual = name in entry.manualOverrides
                val boundVoice = entry.manualVoices[name]
                    ?: members.firstNotNullOfOrNull { entry.manualVoices[it] }
                val qualified = isManual || boundVoice != null || members.any { isConfirmedCharacter(entry, it) }
                if (!qualified) continue
                val totalMentionCount = members.sumOf { entry.nerEntities[it]?.mentionCount ?: 0 }
                val totalChapters = members.flatMapTo(HashSet()) { entry.nerEntities[it]?.chapters.orEmpty() }.size
                mentionWeight[name] = totalMentionCount

                val manual = entry.manualOverrides[name]
                var sf = 0
                var wf = 0
                var sm = 0
                for (m in members) {
                    val v = entry.votes[m] ?: continue
                    sf += v.strongFemale
                    wf += v.weakFemale
                    sm += v.strongMale
                }
                val (autoGender, conflict) = resolveCombinedGenderLocked(entry, members, name)
                val autoRole: DialogRole? = when (autoGender) {
                    CharacterGender.FEMALE -> DialogRole.FEMALE
                    CharacterGender.MALE -> DialogRole.MALE
                    CharacterGender.UNKNOWN -> null
                }
                val finalGender = when {
                    manual == DialogRole.FEMALE -> CharacterGender.FEMALE
                    manual == DialogRole.MALE -> CharacterGender.MALE
                    else -> autoGender
                }
                val finalRole: DialogRole? = manual ?: autoRole
                val hasNerEntity = members.any { it in entry.nerEntities }
                val hasOnnxSpeaker = members.any { (entry.onnxSpeakerCounts[it] ?: 0) > 0 }
                val hasModelGender = members.any { (entry.genderEvidence[it]?.count ?: 0) > 0 }
                val src = when {
                    isManual -> "manual"
                    hasModelGender -> "gender_model"
                    hasNerEntity -> "ner"
                    hasOnnxSpeaker -> "speaker"
                    else -> "rule"
                }
                val kind = if (members.any { entry.nerEntities[it]?.kind == "PER" }) "PER"
                else entry.nerEntities[name]?.kind ?: "PER"
                val isDescriptive = isDescriptiveGenericTitle(name)
                val isMinor = !isManual &&
                    boundVoice == null &&
                    totalSpeakerCount == 0 &&
                    (kind == "ROLE" || isDescriptive || (nerActive && totalMentionCount < 2 && totalChapters < 2))
                result.add(
                    BookCharacterEntry(
                        name = name,
                        role = finalRole,
                        isManual = isManual,
                        strongFemale = sf,
                        weakFemale = wf,
                        strongMale = sm,
                        hasAutoVotes = autoRole != null,
                        speakerCount = totalSpeakerCount,
                        gender = finalGender,
                        aliases = groupedAliases[name]?.sorted().orEmpty(),
                        source = src,
                        hasConflict = conflict && !isManual,
                        kind = kind,
                        voiceModelId = boundVoice,
                        mentionCount = totalMentionCount,
                        isMinor = isMinor,
                    )
                )
            }
            result.sortWith(
                compareByDescending<BookCharacterEntry> { it.isManual || it.voiceModelId != null }
                    .thenBy { it.isMinor }
                    .thenByDescending { it.speakerCount * 4 + (mentionWeight[it.name] ?: 0) + it.strongFemale + it.weakFemale + it.strongMale }
                    .thenBy { it.name }
            )
            return result
        }
    }

    /** 返回当前书生效角色映射（仅含手动项、已确认说话人或 >=2 条强证据的纯净角色），供规则引擎安全查表 */
    fun resolvedRolesMap(bookId: String): Map<String, DialogRole> {
        if (bookId.isBlank()) return emptyMap()
        synchronized(lock) {
            val entry = books[bookId] ?: return emptyMap()
            entry.resolvedCache?.let { return it }
            val aliasMap = buildAliasMapLocked(entry)
            val nerActive = entry.nerScannedChapters.isNotEmpty()
            val map = HashMap<String, DialogRole>(entry.votes.size + entry.manualOverrides.size + entry.genderEvidence.size)
            val candidates = LinkedHashSet<String>(
                entry.votes.size + entry.onnxSpeakerCounts.size + entry.manualOverrides.size + entry.genderEvidence.size
            )
            candidates.addAll(entry.onnxSpeakerCounts.keys)
            candidates.addAll(entry.nerEntities.keys)
            if (!nerActive) {
                candidates.addAll(entry.regexSpeakerCounts.keys)
                candidates.addAll(entry.explicitlyNamed)
                candidates.addAll(entry.votes.keys)
            }
            for (name in candidates) {
                if (name in entry.ignoredNames) continue
                val canon = aliasMap[name] ?: name
                val v = entry.votes[canon] ?: entry.votes[name]
                val strongTotal = (v?.strongFemale ?: 0) + (v?.strongMale ?: 0)
                if (!isConfirmedCharacter(entry, name) && !isConfirmedCharacter(entry, canon) && (nerActive || strongTotal < 2)) continue
                val role = when (resolvedGenderForRawLocked(entry, canon)) {
                    CharacterGender.FEMALE -> DialogRole.FEMALE
                    CharacterGender.MALE -> DialogRole.MALE
                    CharacterGender.UNKNOWN -> continue
                }
                map[name] = role
                map[canon] = role
            }
            for ((name, role) in entry.manualOverrides) {
                if (name in entry.ignoredNames) continue
                map[name] = role
            }
            entry.resolvedCache = map
            return map
        }
    }

    fun lookupRole(bookId: String, name: String): DialogRole? {
        if (bookId.isBlank() || name.isBlank()) return null
        synchronized(lock) {
            val entry = books[bookId] ?: return null
            if (name in entry.ignoredNames) return null
            val aliasMap = buildAliasMapLocked(entry)
            val canon = aliasMap[name] ?: name
            if (canon in entry.ignoredNames) return null
            entry.manualOverrides[name]?.let { return it }
            entry.manualOverrides[canon]?.let { return it }
            // 纯泛称不是角色表项；实时称谓由 resolveSpeakerWithTrace 的 title 兜底给出
            if (isPureGenericTitle(name)) return null
            val members = LinkedHashSet<String>(4).apply {
                add(canon)
                for ((a, c) in aliasMap) {
                    if (c == canon) add(a)
                }
                add(name)
            }.toList()
            return when (resolveCombinedGenderLocked(entry, members, canon).first) {
                CharacterGender.FEMALE -> DialogRole.FEMALE
                CharacterGender.MALE -> DialogRole.MALE
                CharacterGender.UNKNOWN -> null
            }
        }
    }

    private fun lookupManualOverride(bookId: String, name: String): DialogRole? {
        if (bookId.isBlank() || name.isBlank()) return null
        synchronized(lock) {
            val entry = books[bookId] ?: return null
            if (name in entry.ignoredNames) return null
            entry.manualOverrides[name]?.let { return it }
            val canon = buildAliasMapLocked(entry)[name] ?: return null
            if (canon in entry.ignoredNames) return null
            return entry.manualOverrides[canon]
        }
    }

    internal fun canonicalName(bookId: String, rawName: String): String {
        val name = sanitizeName(rawName)
        if (bookId.isBlank() || name.isEmpty()) return name
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized name
            buildAliasMapLocked(entry)[name] ?: name
        }
    }

    /** 返回某角色在同一别名簇下的全部已知名称（规范名 + 全部别名），供 Speaker v5.4 Fix-1 防自呼守卫使用 */
    internal fun aliasesOf(bookId: String, rawName: String): Set<String> {
        val name = sanitizeName(rawName)
        if (bookId.isBlank() || name.isEmpty()) return emptySet()
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized setOf(name)
            val aliasMap = buildAliasMapLocked(entry)
            val canon = aliasMap[name] ?: name
            val out = LinkedHashSet<String>(4)
            out.add(canon)
            out.add(name)
            for ((a, c) in aliasMap) {
                if (c == canon) out.add(a)
            }
            out
        }
    }

    /** 唯一 2 字尾名安全解析（仅当全书仅存在 1 个未屏蔽的 3 字规范角色以 `span` 结尾且未被 `cannotLink` 拆分时返回） */
    private fun findUniqueTail2Candidate(bookId: String, span: String): String? {
        if (bookId.isBlank() || span.length != 2) return null
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized null
            if (span in entry.ignoredNames) return@synchronized null
            val aliasMap = buildAliasMapLocked(entry)
            val allCanon = LinkedHashSet<String>()
            fun collect(keys: Iterable<String>) {
                for (raw in keys) {
                    if (raw in entry.ignoredNames) continue
                    val c = aliasMap[raw] ?: raw
                    if (c !in entry.ignoredNames) allCanon.add(c)
                }
            }
            collect(entry.manualOverrides.keys)
            collect(entry.nerEntities.keys)
            collect(entry.onnxSpeakerCounts.keys)
            collect(entry.regexSpeakerCounts.keys)
            collect(entry.explicitlyNamed)
            collect(entry.votes.keys)
            val cands = allCanon.filter { it.length == 3 && it.endsWith(span) }
            if (cands.size != 1) return@synchronized null
            val matched = cands[0]
            if (cannotLinkKey(span, matched) in entry.cannotLink) return@synchronized null
            matched
        }
    }

    internal fun hasKnownCharacter(bookId: String, rawName: String): Boolean {
        val name = sanitizeName(rawName)
        if (bookId.isBlank() || name.isEmpty()) return false
        return synchronized(lock) {
            val entry = books[bookId] ?: return@synchronized false
            if (name in entry.ignoredNames) return@synchronized false
            val aliasMap = buildAliasMapLocked(entry)
            val canon = aliasMap[name] ?: name
            if (canon in entry.ignoredNames) return@synchronized false
            name in entry.manualOverrides || canon in entry.manualOverrides ||
                name in entry.nerEntities || canon in entry.nerEntities ||
                (entry.onnxSpeakerCounts[name] ?: 0) > 0 || (entry.onnxSpeakerCounts[canon] ?: 0) > 0 ||
                (entry.regexSpeakerCounts[name] ?: 0) > 0 || (entry.regexSpeakerCounts[canon] ?: 0) > 0 ||
                name in entry.explicitlyNamed || canon in entry.explicitlyNamed ||
                name in entry.votes || canon in entry.votes
        }
    }

    /**
     * 该角色当前是否已有明确解析性别（含手动项、模型/规则已决性别或称谓直判，如“长腿少女”“阿宝叔”），
     * 供冷启动定向性别采样把尚未确定性别的角色排在最前、避免被已知称谓角色堵住首章对白。
     */
    internal fun hasResolvedGender(bookId: String, rawName: String): Boolean {
        val name = sanitizeName(rawName)
        if (bookId.isBlank() || name.isEmpty()) return false
        return lookupRole(bookId, name) != null || directTitleRole(name) != null
    }

    /**
     * 安全解析 Stage 1 抽出的说话人 Span，并返回诚实三态结果、规范名与判定来源供日志和状态机使用：
     * - 严禁 `span in key` 子串查表（杜绝 `青舟` 误命中 `青舟大姐`）；
     * - 经确定性别名映射后查表；未确认角色诚实返回 `role = null, source = "unknown"`（播放期统一退回旁白）。
     */
    fun resolveSpeakerWithTrace(
        bookId: String,
        rawSpan: String,
        contextText: String = "",
        spanCharStart: Int = -1,
    ): Resolution {
        val span = rawSpan.trim()
        if (span.isEmpty()) return Resolution(null, "empty", "")

        if (span == "她" || span == "她们") return Resolution(DialogRole.FEMALE, "pronoun", "")
        if (span == "他" || span == "他们") return Resolution(DialogRole.MALE, "pronoun", "")
        if (span == "它们") return Resolution(null, "pronoun", "")

        // 手动更正最高优先（即使角色名含称谓字样，用户手动指定也绝对生效）
        lookupManualOverride(bookId, span)?.let {
            return Resolution(it, "manual", canonicalName(bookId, span))
        }

        // 1. 原文前补 1 汉字精确查表（修复 3 字名少框首字，如 "青舟" -> "洛青舟"）
        if (span.length in 2..3 && spanCharStart > 0 && spanCharStart <= contextText.length) {
            val prevCh = contextText[spanCharStart - 1]
            if (isCjk(prevCh)) {
                val extended = "$prevCh$span"
                val allowExt = synchronized(lock) {
                    val entry = books[bookId]
                    (entry != null && (extended in entry.nerEntities || extended in entry.manualOverrides)) || isPlausibleName(extended)
                }
                if (allowExt) {
                    lookupManualOverride(bookId, extended)?.let {
                        return Resolution(it, "manual_ext", canonicalName(bookId, extended))
                    }
                    lookupRole(bookId, extended)?.let {
                        return Resolution(it, "table_ext", canonicalName(bookId, extended))
                    }
                }
            }
        }

        // 2. 精确 / 别名归并查表（保持与角色表展示口径一致）
        lookupRole(bookId, span)?.let {
            return Resolution(it, "table", canonicalName(bookId, span))
        }

        // 3. 安全称谓后缀剥离后再精确查表（不含性别词的一般后缀，如 峰主/长老/大人）
        val stripped = NEUTRAL_TITLE_SUFFIX_REGEX.replace(span, "")
        if (stripped.length in 2..4 && stripped != span) {
            lookupManualOverride(bookId, stripped)?.let {
                return Resolution(it, "manual_strip", canonicalName(bookId, stripped))
            }
            lookupRole(bookId, stripped)?.let {
                return Resolution(it, "table_strip", canonicalName(bookId, stripped))
            }
        }

        // 3.5 唯一 2 字尾名安全查表（如全书仅有 1 个 3 字名“周晓晓”以“晓晓”结尾；多候选歧义时严格拒判）
        if (span.length == 2 && !isPureGenericTitle(span) && directTitleRole(span) == null) {
            val unique3 = findUniqueTail2Candidate(bookId, span)
            if (unique3 != null) {
                lookupManualOverride(bookId, unique3)?.let {
                    return Resolution(it, "tail2", unique3)
                }
                lookupRole(bookId, unique3)?.let {
                    return Resolution(it, "tail2", unique3)
                }
            }
        }

        // 4. 兜底显式性别称谓（仅认严格无歧义称谓后缀与开源严格整词表，如 少女 / 二小姐 / 阿宝叔 / 贵妇 / 大爷）
        directTitleRole(span)?.let {
            return Resolution(it, "title", canonicalName(bookId, span))
        }
        if (span in GenderScorer.runtimeFemaleTitles) {
            return Resolution(DialogRole.FEMALE, "title", canonicalName(bookId, span))
        }
        if (span in GenderScorer.runtimeMaleTitles) {
            return Resolution(DialogRole.MALE, "title", canonicalName(bookId, span))
        }

        return Resolution(null, "unknown", canonicalName(bookId, span))
    }

    fun resolveSpeakerRole(
        bookId: String,
        rawSpan: String,
        contextText: String = "",
        spanCharStart: Int = -1,
    ): DialogRole? = resolveSpeakerWithTrace(bookId, rawSpan, contextText, spanCharStart).role

    private fun getOrCreateBookLocked(bookId: String): BookEntry {
        val existing = books[bookId]
        if (existing != null) return existing
        if (books.size >= MAX_BOOKS) {
            val eldestKey = books.keys.firstOrNull()
            if (eldestKey != null) books.remove(eldestKey)
        }
        return BookEntry().also { books[bookId] = it }
    }

    companion object {
        internal const val CACHE_FILE_NAME = "character_table.json"
        internal const val MODEL_PACK_RULE = "rule"
        private const val SCHEMA_VERSION = 1
        private const val MODEL_SWING_MIN_VOTES = 4
        /** 净差比 |F-M|/(F+M) 低于此值（≈ 60%:40% 以内）视作摇摆，不硬锁模型判定 */
        private const val MODEL_SWING_MIN_NET_MARGIN = 0.20f
        private const val MODEL_OVERRIDE_TITLE_MIN_COUNT = 5
        /** 净差比 |F-M|/(F+M) 达到此值（≈ 85%:15% 以上）才允许覆盖无冲突显式称谓 */
        private const val MODEL_OVERRIDE_TITLE_MIN_NET_MARGIN = 0.70f
        private const val MODEL_OVERRIDE_TITLE_MIN_ABS_SCORE = 4.0f
        private val JSON_CODEC = Json { ignoreUnknownKeys = true; isLenient = true }
        private const val MAX_BOOKS = 6

        private fun cannotLinkKey(a: String, b: String): String =
            if (a <= b) "$a\u0000$b" else "$b\u0000$a"

        /** 亲属称谓后缀（用于 阿宝叔 / 小华姐 / 王叔 等真实称呼锚定） */
        private const val KINSHIP_SUFFIXES = "叔伯爷哥弟姐妹姨婶"

        private fun sanitizeName(raw: String): String =
            raw.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim()

        /** 颜色/服饰/物品后缀保护（对齐 table_rules.md MODIFIER_AFTER）：紧跟这些字时不视为角色名 */
        internal const val COLOR_OR_ITEM_SUFFIXES = "色布衣裙袍衫服帽鞋袜巾帕带簪钗佩牌纸笔书扇杯碗盘盒袋包被帘帐光"

        /** 高精度常见中文单姓（剔除“时/能/空/相/经/连/冷/家/车/步/关/和/平/明/安/方/成”等高频常用词冲突字，杜绝普通词误判为人名） */
        private const val COMMON_SURNAMES =
            "赵钱孙李周吴郑王冯陈褚卫蒋沈韩杨朱秦尤许何吕施张孔曹严华金魏陶姜戚谢邹喻柏窦章苏潘葛奚范彭郎鲁韦昌马苗凤俞任袁柳酆鲍史唐费廉岑薛雷贺倪汤滕殷罗毕郝邬卞齐康伍余卜顾孟黄穆萧尹姚邵湛汪祁毛禹狄米贝臧戴宋茅庞熊纪舒屈项祝董梁杜阮蓝闵席季麻贾娄危江童颜郭梅盛林刁钟徐邱骆高夏蔡田樊胡凌霍虞万支柯昝管卢莫裘缪宗丁宣贲邓郁杭洪诸崔吉钮龚程嵇邢滑裴陆荣翁荀羊惠甄曲封芮羿储靳汲邴糜松井段巫乌焦巴弓牧隗侯宓蓬郗班仰仲伊宫宁仇栾甘钭厉戎祖武符刘景詹束龙叶幸韶郜黎蓟薄宿白怀蒲邰鄂索咸籍赖卓蔺屠蒙池乔胥苍莘党翟谭贡逄姬申扶堵冉宰郦雍郤璩桑桂濮牛寿扈燕冀郏浦农温庄晏柴瞿阎充慕茹习宦艾容古易慎戈廖庾暨寇欧蔚巩厍聂晁勾敖融訾辛阚简饶毋沙乜鞠巢蒯荆竺权逯盖益桓洛楚肖傅石"

        /** 2 字昵称前缀（阿/小/老 + 合法名尾字，如 阿宝/阿澈/小华/老王） */
        private const val NICKNAME_PREFIXES = "阿小老"

        /** 昵称第 2 字禁词：阻断 小手/小心/小声/小跑/老头/老太/老大/老汉/阿姨/小妹/小姐 等非人名 */
        private const val NICKNAME_BLOCKED_SECOND =
            "手身脸头心声步事姐妹妹哥弟女男孩人姑太婆爷叔伯姨娘猫狗车屋路门窗吃喝睡跑笑哭说道看听来去大小老新一二三四五六七八九十个下上前左右里外中边旁会点块片气子儿伙鬼家区镇村城店馆院学校队组班号米斤元钱时分秒天年月日汉妇翁妪家伙东西玩意玩儿伙计伙子"

        /** 几乎不会出现在真实中文人名中的结构字（阻断 手中/身上/身子/老头老/邻家小/一个老/一甩手 等脏词） */
        private const val NON_NAME_CHARS =
            "的了是在有和与也都就不很太又再把被让给向从到对为以着过之乎者也" +
                "一二三四五六七八九十两半几多每各个位名些这那哪谁啥什怎" +
                "手身脚腿腰胸背脖头脸眼眉嘴唇耳鼻牙骨皮肉" +
                "甩拍推拉抱抓捏拿举放扔丢踢踩跑跳站坐躺跪趴蹲靠冲扑钻爬滚滑摔倒吃喝睡醒盯瞧喊骂怕急忙" +
                "辆艘架座栋层间室厅厨厕卫袋箱盒瓶杯碗盘锅勺筷菜饭汤药钱币票卡证" +
                "邻尾底顶侧角堆批伙帮里外上下前后左右中旁边内面"

        private val COMPOUND_SURNAMES = setOf(
            "令狐", "南宫", "欧阳", "慕容", "上官", "司徒", "皇甫", "诸葛",
            "端木", "独孤", "东方", "西门", "轩辕", "公孙", "夏侯", "百里",
            "司马", "长孙", "宇文", "尉迟", "澹台", "闻人", "赫连", "纳兰",
        )

        private val NAME_STOP_WORDS = setOf(
            "说道", "笑道", "轻笑", "冷笑", "沉声", "低声", "开口", "问道", "答道", "微皱",
            "转身", "点头", "摇头", "看向", "望向", "此时", "这时", "突然", "忽然", "已经",
            "不由", "不禁", "还是", "只是", "可是", "没有", "不是", "什么", "怎么", "这样",
            "那样", "众人", "大家", "两人", "二人", "三人", "几人", "自己", "心中", "眼里",
            "脸上", "声音", "语气", "眉头", "眼神", "嘴角", "双手", "身体", "一时", "一旁",
            "随后", "随即", "接着", "同时", "连忙", "缓缓", "轻轻", "微微", "默默", "悄悄",
            "少女", "女子", "姑娘", "女人", "女孩", "少年", "男子", "男人", "大汉", "老者",
            "公子", "少爷", "小姐", "夫人", "仙子", "师姐", "师妹", "师兄", "师弟", "丫鬟",
            "长老", "皇帝", "皇子", "王爷", "公主", "郡主", "将军", "系统", "提示", "他们",
            "她们", "我们", "你们", "这个", "那个", "一个", "几个", "所有", "知道", "听见",
            "手中", "身上", "身子", "手里", "老头", "太太", "邻家", "此刻", "眼前", "门外",
            "窗外", "车里", "车队", "长寿", "回头", "连忙", "立刻", "顿时", "果然", "其实",
            "不过", "可惜", "甚至", "结果", "最后", "难怪", "总之", "而且", "毕竟", "但是",
            "于是", "现在", "刚才", "今天", "昨天", "明天", "晚上", "早上", "中午", "下午",
            "高声", "高兴", "高大", "白眼", "白天", "白光", "白色", "金光", "金色", "黄昏",
            "林间", "林子", "马路", "马上", "周围", "周末", "周身", "余光", "叶子", "任务",
            "任何", "任意", "万一", "完全", "严肃", "严重", "温暖", "温度", "容易", "莫名",
            "莫非", "管理", "景色", "夏天", "苏醒", "许久", "许多", "陈旧", "陆续", "胡说",
            "胡乱", "江边", "江湖", "石块", "石头", "田野", "钱财", "毛病", "雷鸣", "大声",
            "冷声", "低声", "轻声", "沉声", "抱怨",
            "白衣", "白袍", "白裙", "白发", "白雾", "白雪", "黑衣", "黑袍", "黑影", "黑雾",
            "黑夜", "红衣", "红袍", "红光", "红颜", "青衣", "青袍", "青衫", "青铜", "青石",
            "青山", "金丹", "金币", "金银", "金牌", "黄袍", "黄金", "黄河", "马车", "马匹",
            "马蹄", "马背", "周遭", "四周", "高处", "高空", "高手", "高墙", "高山", "高速",
            "高楼", "张嘴", "张口", "张望", "张开", "王国", "王府", "王宫", "王座", "王冠",
            "王位", "石碑", "石门", "石柱", "石阶", "石桌", "石凳", "石壁", "石室", "林中",
            "林木", "林海", "钱庄", "钱袋", "钱包", "金钱", "田地", "田间", "叶落", "叶片",
            "江河", "江水", "江面", "江山", "水面", "水流", "水花", "水滴", "风云", "风暴",
            "风声", "雷电", "雷声", "雷霆", "阳光", "日光", "月光", "月色", "星光", "星空",
            "火光", "火焰", "云雾", "云层", "云端", "山峰", "山谷", "山门", "山顶", "山下",
            "山上", "方才", "方向", "方面", "方法", "方式", "时间", "时候", "时刻", "柳树",
            "杨柳", "陈设", "谢礼", "谢谢", "感谢", "胡闹", "胡扯", "万分", "万物", "万里",
            "万丈", "安稳", "安全", "安静", "安心", "平安", "平时", "平常", "平静", "明白",
            "明显", "明亮", "明了", "成功", "成就", "成熟", "成长", "成本", "成群", "关门",
            "关闭", "关键", "关心", "关系", "关于", "和平", "和气", "和尚", "温和", "连连",
            "连续", "连接", "冷漠", "冷静", "冷风", "冷气", "冷汗", "空旷", "空中", "空气",
            "空间", "空手", "能够", "能力", "能量", "经过", "经验", "经常", "经理", "相信",
            "相反", "相同", "相当", "相对", "相连", "相视", "相处", "相见", "家伙", "家族",
            "家人", "家主", "家丁", "车厢", "车窗", "车门", "车夫", "步伐", "步子", "脚步",
        )

        private val PURE_GENERIC_TITLE_REGEX = Regex(
            """^(?:[大二三四五小老]?)(?:少女|姑娘|仙子|小姐|姐姐|妹妹|师姐|师妹|夫人|丫鬟|女修|女侠|女鬼|圣女|魔女|公主|郡主|王妃|皇后|太后|姨娘|师娘|师母|婆婆|老妇|老妪|大姐|大娘|阿姨|女士|太太|娘子|丫头|女子|女孩|女人|美人|少年|男子|男人|大汉|老者|老头|师兄|师弟|兄长|公子|少爷|老爷|长老|汉子|壮汉|男修|皇子|王爷|将军|皇帝|大侠|先生|师叔|师伯|道长|和尚|大师|大叔|大哥|老弟|男孩|男生|老板|队长|前辈|道友|同学|老太太|小姑娘|小伙子)$"""
        )

        /** 带颜色/外貌/年龄/服饰修饰词的泛称路人（如 白衣少女 / 黑袍老者 / 中年大汉 / 胖掌柜 / 长腿少女） */
        private val DESCRIPTIVE_GENERIC_TITLE_REGEX = Regex(
            """^(?:黑衣|白衣|红衣|青衣|蓝衣|紫衣|绿衣|灰衣|黄衣|玄衣|素衣|锦衣|布衣|麻衣|黑袍|白袍|红袍|青袍|紫袍|灰袍|蓝袍|黄袍|长袍|道袍|青衫|白衫|长衫|白裙|红裙|青裙|粉裙|绿裙|紫裙|黑纱|白纱|红纱|金甲|银甲|黑甲|铁甲|白发|黑发|红发|金发|银发|长发|短发|粉毛|黄毛|红毛|蓝毛|银毛|绿毛|长腿|大胸|纤细|年轻|年迈|年老|年幼|年长|中年|老年|高大|魁梧|矮胖|微胖|瘦削|精瘦|清瘦|瘦小|独眼|断臂|瘸腿|秃头|光头|蒙面|神秘|陌生|冷面|冷峻|威严|凶狠|阴鸷|醉酒|持刀|带剑|背剑|黑脸|红脸|白面|俊美|美貌|貌美|绝美|娇小|胖|瘦|矮|高|老|小|大)+(?:少女|姑娘|仙子|小姐|女子|女孩|女人|美人|妇人|老妇|老妪|老太|老太太|婆婆|丫头|丫鬟|少妇|贵妇|魔女|圣女|女修|女侠|少年|男子|男人|男孩|男生|青年|中年|大汉|壮汉|汉子|老者|老人|老头|书生|公子|少爷|老爷|大叔|大爷|小伙|小伙子|小孩|孩子|掌柜|管家|小二|伙计|侍卫|护卫|士兵|兵卒|衙役|捕快|差役|太监|宫女|仆人|下人|奴仆|家丁|门房|车夫|船夫|渔夫|农夫|猎户|樵夫|乞丐|和尚|尼姑|道士|道长|僧人|侠客|剑客|刀客|刺客|杀手|贼人|强盗|山贼|土匪|魔头|魔修|散修|修士|武者|强者|高手|长老|执事|弟子|师兄|师姐|师弟|师妹|人|客|者|徒|贼|匪|兵|卒|卫|女|男)$"""
        )

        internal fun isPureGenericTitle(name: String): Boolean = PURE_GENERIC_TITLE_REGEX.matches(name)

        internal fun isDescriptiveGenericTitle(name: String): Boolean =
            name.length >= 3 && DESCRIPTIVE_GENERIC_TITLE_REGEX.matches(name)

        private val QUOTE_SPAN_REGEX = Regex("""“[^”]*”""")
        private val SENTENCE_SPLIT_REGEX = Regex("""[。！？!?\n]+""")
        private val CLAUSE_SPLIT_REGEX = Regex("""[，,；;：:]+""")

        private val DIRECT_FEMALE_TITLE_REGEX = Regex(
            """(?:少女|姑娘|仙子|小姐|姐姐|妹妹|师姐|师妹|夫人|丫鬟|女修|女侠|女鬼|圣女|魔女|公主|郡主|王妃|皇后|太后|姨娘|师娘|师母|婆婆|老妇|老妪|大姐|大娘|阿姨|女士|太太|岳母|娘子|丫头|女子|女孩|女人|美人)$"""
        )
        private val DIRECT_MALE_TITLE_REGEX = Regex(
            """(?:少年|男子|男人|大汉|老者|老头|师兄|师弟|兄长|公子|少爷|老爷|长老|汉子|壮汉|男修|皇子|王爷|将军|皇帝|大侠|先生|师叔|师伯|道长|和尚|大师|大叔|大哥|老弟|男孩|男生|[\u4e00-\u9fff](?:叔|伯|爷|哥))$"""
        )
        private val NEUTRAL_TITLE_SUFFIX_REGEX = Regex("""(?:等人|身影|本人|峰主|宗主|掌门|阁主|城主|殿主|大人|前辈|道友|同学|队长|老板)$""")

        /** 完整名后接常见称谓/职业后缀（用于归并 `林清寒师姐 -> 林清寒`、`许七安大人 -> 许七安`；刻意不含封号类 公主/王爷/皇后 防误伤独立封号） */
        private val EXPANDED_TITLE_SUFFIX_REGEX = Regex(
            """(?:等人|身影|本人|峰主|宗主|掌门|阁主|城主|殿主|谷主|帮主|门主|楼主|堂主|坛主|舵主|家主|族长|村长|镇长|县令|大人|前辈|道友|同学|队长|老板|先生|大师|长老|护法|使者|统领|将军|校尉|银锣|金锣|铜锣|侍郎|尚书|学士|博士|教授|医生|大夫|警官|警长|督察|船长|团长|营长|连长|班长|主任|经理|总监|总裁|董事长|律师|记者|老师|教练|师傅|师父|道长|真人|上人|仙人|圣人|大帝|至尊|老祖|圣女|圣子|神女|神子|师兄|师弟|师姐|师妹|公子|少爷|小姐|姑娘|仙子)$"""
        )

        /** 单姓 + 称谓/尊称/官职（如 `林师姐` / `林姑娘` / `许大人` / `许银锣` / `魏公` / `陈哥`） */
        private val SURNAME_TITLE_ALIAS_REGEX = Regex(
            """^([\u4e00-\u9fff])(?:师姐|师妹|师兄|师弟|姑娘|小姐|仙子|夫人|太太|女士|姐姐|妹妹|大姐|阿姨|公子|少爷|老爷|大爷|先生|大人|长老|宗主|峰主|掌门|阁主|城主|殿主|家主|族长|帮主|门主|老祖|真人|道长|大师|前辈|将军|统领|校尉|银锣|金锣|铜锣|老板|队长|主任|经理|总监|总裁|老师|教授|博士|医生|大夫|警官|警长|公|老|叔|伯|爷|哥|姐|妹|弟|总|导|董)$"""
        )

        internal fun directTitleRoleStatic(name: String): DialogRole? {
            val isMale = DIRECT_MALE_TITLE_REGEX.containsMatchIn(name)
            val isFemale = DIRECT_FEMALE_TITLE_REGEX.containsMatchIn(name)
            return when {
                isFemale && !isMale -> DialogRole.FEMALE
                isMale && !isFemale -> DialogRole.MALE
                else -> null
            }
        }

        internal fun stripNeutralTitleSuffix(name: String): String =
            NEUTRAL_TITLE_SUFFIX_REGEX.replace(name, "")

        // Rule 1: 显式称谓与命名（不跨逗号，姓名止于常见动词/助词边界，且严格要求姓氏锚定）
        private const val NAME_ATOM =
            """(?:(?:令狐|南宫|欧阳|慕容|上官|司徒|皇甫|诸葛|端木|独孤|东方|西门|轩辕|公孙|夏侯|百里|司马|长孙|宇文|尉迟|澹台|闻人|赫连|纳兰)[\u4e00-\u9fff]{1,2}|[\u4e00-\u9fff]{2,3}?)"""
        private const val NAME_BOUNDARY =
            """(?=[微轻冷淡沉声突忽连缓静默看望转起走坐点摇笑道说问叹哼抬低皱盯松递拉抱搂冲朝向对听见闻觉想正已便就却也又还只刚才一不没被把从在于这那频的了着过，,。！？!?；;：:“”\s]|$)"""
        private const val LEFT_BOUNDARY =
            """(?:^|[，,。！？!?；;：:“”\s的了是在有和与也都就不很太又再把被让给向从到对为以着过看望见找问叫称])"""
        private const val CLEAN_NAME_CHAR =
            """(?:(?![的了是在有和与也都就不很太又再把被让给向从到对为以着过看望见找问叫称一二三四五六七八九十个这那老小大手身头邻家])[\u4e00-\u9fff])"""

        private val FEMALE_TITLE_PREFIX_REGEX = Regex(
            """(?:少女|姑娘|仙子|小姐|姐姐|妹妹|师姐|师妹|夫人|丫鬟|女修|女侠|女鬼|圣女|魔女|公主|郡主|王妃|皇后|太后|女士|太太)($NAME_ATOM)$NAME_BOUNDARY"""
        )
        private val FEMALE_TITLE_SUFFIX_REGEX = Regex(
            """$LEFT_BOUNDARY($CLEAN_NAME_CHAR{2,3})(?:姑娘|仙子|小姐|师姐|师妹|夫人|女侠|女修|圣女|魔女|公主|郡主|王妃)"""
        )
        private val FEMALE_NAMED_REGEX = Regex(
            """(?:(?:名叫|叫作|叫做|名为)($NAME_ATOM)的(?:丫鬟|少女|女子|女孩|女人|姑娘|美人|仙子|女修|女玩家)|她(?:叫|名叫|名为|唤作)($NAME_ATOM)$NAME_BOUNDARY)"""
        )
        private val MALE_TITLE_PREFIX_REGEX = Regex(
            """(?:少年|男子|大汉|老者|老头|师兄|师弟|公子|少爷|老爷|长老|汉子|壮汉|男修|皇子|王爷|将军|皇帝|大侠|先生|师叔|师伯|道长|和尚|大师)($NAME_ATOM)$NAME_BOUNDARY"""
        )
        private val MALE_TITLE_SUFFIX_REGEX = Regex(
            """$LEFT_BOUNDARY($CLEAN_NAME_CHAR{2,3})(?:公子|少爷|师兄|师弟|老爷|长老|将军|王爷|皇子|大侠|先生|师叔|师伯|道长|大师)"""
        )
        private val MALE_NAMED_REGEX = Regex(
            """(?:(?:名叫|叫作|叫做|名为)($NAME_ATOM)的(?:少年|男子|男人|男孩|青年|大汉|老者|男修)|他(?:叫|名叫|名为|唤作)($NAME_ATOM)$NAME_BOUNDARY)"""
        )

        // Rule 2: 严格紧邻下一分句主语代词绑定
        private val LEADING_SUBJECT_REGEX = Regex("""^($NAME_ATOM)$NAME_BOUNDARY""")
        private val ADJ_CLAUSE_PRONOUN_SUBJECT_REGEX = Regex(
            """^(?:但|却|又|也|便|就|则|只见|于是|然后|随后|接着|此时|这时|顿时|突然|忽然|随即|连忙|急忙|不禁|不由|忍不住|这才|终于|只是|悄悄|偷偷|暗暗)?(她|他)(?![的们])(?:也|又|便|却|还|都|正|刚|已经|已|立刻|马上|随即|顿时|微微|轻轻|缓缓|默默|不由|不禁|忍不住|连忙|急忙|淡淡|冷冷|轻声|低声|沉声|轻哼|冷笑|笑着|皱眉|点头|摇头|这才|终于|突然|忽然|继续|接着|一边|只是|悄悄|偷偷|暗暗)*[说道笑问喊冷淡沉轻叹点头摇抬低转看望起走坐微皱哼回哭怒骂想觉知听见垂柔温羞气急愣怔蹙撇抿眨咧捂颤咳冲扑抓扯拍摸捏递送拿掏开答继接]"""
        )
        private val OBJECT_PRONOUN_PREFIX_REGEX = Regex(
            """(?:对|向|朝|给|把|被|让|看|望|见|松开|递给|拉着|盯着|搂着|抱着|理|问|冲|冲着|对着)了?着?[他她]$"""
        )

        // Rule 3: 主语绑定高纯度女性描写词（排除所有格与视觉/接触动词前缀）
        private val FEMALE_DESC_REGEX = Regex(
            """俏脸|玉手|黛眉|娇躯|裙摆|红唇|杏眼|玉足|酥胸|娇声|美眸|莲步|凤眸|纤腰|粉颈|樱唇|秀发|青丝"""
        )
        private val DESC_OTHER_OWNER_REGEX = Regex(
            """(?:她的|少女的|女子的|姑娘的|女人的|盯着|看着|望着|打量着|落在|捧着|握着|捏着|抚着|摸着|吻着|拉着|揽着|搂着)[^，,。！？\n]{0,4}$"""
        )

        // 说话人锚定（前置归属：句首/分句首主语 + 说话动词 + 开引号；天然排除“陈野对阿宝叔说道”中的宾语阿宝叔）
        private val PRE_QUOTE_SPEAKER_REGEX = Regex(
            """(?:^|[。！？!?\n，,]|(?<=[”」』]))\s*(?:(?:少女|少年|姑娘|仙子|小姐|老者|大汉|公子|少爷|师姐|师妹|师兄|师弟))?($NAME_ATOM)$NAME_BOUNDARY[^。！？!?“”\n]{0,18}?(?:说道|笑道|问道|答道|喊道|叫道|喝道|抱怨道|解释道|提醒道|催促道|叹道|哼道|怒道|骂道|开口|回应|反问|追问|插嘴|补充|嘀咕|喃喃|[道说笑问喊叫喝答叹哼嚷])[：:]?\s*“"""
        )

        // 说话人锚定（后置归属：闭引号后紧跟主语 + 声音/说话/抱怨等谓语，如 “阿澈！”\n阿宝叔的声音在耳边响起 / 周晓晓一边开着车一边抱怨道）
        private val POST_QUOTE_SPEAKER_REGEX = Regex(
            """”[\s\n]{0,4}($NAME_ATOM)$NAME_BOUNDARY([^。！？!?“”\n]{0,24})"""
        )
        private val POST_QUOTE_SPEECH_CUE_REGEX = Regex(
            """的声音|开口|说道|笑道|问道|答道|喊道|叫道|喝道|抱怨道|解释道|提醒道|催促道|叹道|哼道|怒道|骂道|轻声|低声|沉声|冷声|大声|高声|嘀咕|喃喃|回应|反问|追问|插嘴|补充|抱怨|解释|提醒|催促|摆了摆手|点了点头|摇了摇头|[道说笑问喊叫喝答叹哼嚷]"""
        )

        // Rule 4: 引号内性别自称绑定显式说话人
        private val EXPLICIT_SPEAKER_QUOTE_REGEX = Regex(
            """(?:^|[。！？!?\n，,]|(?<=[”」』]))($NAME_ATOM)$NAME_BOUNDARY[^。！？!?“”\n]{0,14}[道说笑问喊冷轻叹回哼][：:]?“([^”]{1,120})”"""
        )
        private val FEMALE_SELF_REF_REGEX = Regex("""本姑娘|本小姐|奴家|妾身|老娘|本宫|岳母|姑奶奶|师姐我|姐姐我|妹妹我""")
        private val MALE_SELF_REF_REGEX = Regex("""老子|本公子|本少爷|老夫|本王|本座|在下|师兄我|师弟我|为父""")

        // Rule 5: 宾语呼语线索（把女性称谓票记给宾语 Y 而非说话人 X）
        private val OBJECT_VOCATIVE_FEMALE_REGEX = Regex(
            """(?:对|向|朝|看着|望着|看向|望向|冲着|冲|对着)($NAME_ATOM)$NAME_BOUNDARY[^。！？!?“”\n]{0,16}[道说笑问喊冷轻叹回][：:]?“[\u4e00-\u9fff]{0,2}(?:姑娘|小姐|师姐|师妹|仙子|夫人|丫头|娘子|圣女|公主|郡主|大姐|妹妹|姐姐)[，,！!？?…]"""
        )

        internal fun isCjk(ch: Char): Boolean {
            val cp = ch.code
            return cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF
        }

        internal fun hasBlockedSuffix(text: String, endExclusive: Int): Boolean {
            if (endExclusive >= text.length) return false
            return text[endExclusive] in COLOR_OR_ITEM_SUFFIXES
        }

        internal fun isPlausibleName(candidate: String, allowNickname: Boolean = true): Boolean {
            val len = candidate.length
            if (len !in 2..4) return false
            if (candidate in NAME_STOP_WORDS) return false
            if (candidate.any { it in NON_NAME_CHARS || !isCjk(it) }) return false
            if (len == 4) {
                return candidate.substring(0, 2) in COMPOUND_SURNAMES
            }
            if (len == 3 && candidate.substring(0, 2) in COMPOUND_SURNAMES) {
                return true
            }
            val first = candidate[0]
            if (first in COMMON_SURNAMES) return true
            if (allowNickname && first in NICKNAME_PREFIXES) {
                // 2 字昵称（阿宝/阿澈/小华/老王）
                if (len == 2 && candidate[1] !in NICKNAME_BLOCKED_SECOND) return true
                // 3 字亲属称谓昵称（阿宝叔/小华姐/老王叔）
                if (len == 3 && candidate[1] !in NICKNAME_BLOCKED_SECOND && candidate[2] in KINSHIP_SUFFIXES) {
                    return true
                }
            }
            return false
        }

        internal fun normalizeCandidateName(raw: String, allowNickname: Boolean = true): String? {
            val s = raw.trim()
            if (s.length == 4 && s.substring(0, 2) !in COMPOUND_SURNAMES) {
                val tail3 = s.substring(1)
                if (isPlausibleName(tail3, allowNickname = false)) return tail3
                val head3 = s.substring(0, 3)
                if (isPlausibleName(head3, allowNickname = false)) return head3
                return null
            }
            return s.takeIf { isPlausibleName(it, allowNickname = allowNickname) }
        }

        private fun voteOf(map: MutableMap<String, GenderVotes>, name: String): GenderVotes =
            map.getOrPut(name) { GenderVotes() }

        internal fun scanTextInto(
            text: String,
            votes: MutableMap<String, GenderVotes>,
            speakerCounts: MutableMap<String, Int> = HashMap(),
            explicitlyNamed: MutableSet<String> = HashSet(),
        ) {
            fun bumpSpeaker(name: String) {
                if (!isPureGenericTitle(name)) {
                    speakerCounts[name] = (speakerCounts[name] ?: 0) + 1
                }
            }

            // 0. 说话人锚定（前置归属 + 后置归属）：仅认真正开口说过话的角色，排除宾语位
            for (m in PRE_QUOTE_SPEAKER_REGEX.findAll(text)) {
                val g = m.groups[1] ?: continue
                if (hasBlockedSuffix(text, g.range.last + 1)) continue
                val name = normalizeCandidateName(g.value, allowNickname = true) ?: continue
                bumpSpeaker(name)
            }
            for (m in POST_QUOTE_SPEAKER_REGEX.findAll(text)) {
                val g = m.groups[1] ?: continue
                val pred = m.groupValues[2]
                if (!POST_QUOTE_SPEECH_CUE_REGEX.containsMatchIn(pred)) continue
                if (hasBlockedSuffix(text, g.range.last + 1)) continue
                val name = normalizeCandidateName(g.value, allowNickname = true) ?: continue
                bumpSpeaker(name)
            }

            // 1. 含引号规则（Rule 4 自称 + Rule 5 宾语呼语）
            for (m in EXPLICIT_SPEAKER_QUOTE_REGEX.findAll(text)) {
                val g = m.groups[1] ?: continue
                if (hasBlockedSuffix(text, g.range.last + 1)) continue
                val name = normalizeCandidateName(g.value) ?: continue
                val quote = m.groupValues[2]
                if (FEMALE_SELF_REF_REGEX.containsMatchIn(quote)) {
                    voteOf(votes, name).apply {
                        strongFemale++
                        titleFemale++
                    }
                }
                if (MALE_SELF_REF_REGEX.containsMatchIn(quote)) {
                    voteOf(votes, name).apply {
                        strongMale++
                        titleMale++
                    }
                }
            }
            for (m in OBJECT_VOCATIVE_FEMALE_REGEX.findAll(text)) {
                val g = m.groups[1] ?: continue
                if (hasBlockedSuffix(text, g.range.last + 1)) continue
                val targetName = normalizeCandidateName(g.value) ?: continue
                voteOf(votes, targetName).apply {
                    strongFemale++
                    titleFemale++
                }
            }

            // 2. 剥离引号内部文本，仅在叙述句上运行 Rule 1 / Rule 2 / Rule 3
            val narrationOnly = QUOTE_SPAN_REGEX.replace(text, " ")

            // Rule 1: 显式称谓与命名（称谓前缀/后缀严格要求姓氏锚定，杜绝“少女手中/老头老太太/邻家小妹妹”误捕）
            fun applyTitleRegex(regex: Regex, isFemale: Boolean, allowNickname: Boolean, markNamed: Boolean = false) {
                for (m in regex.findAll(narrationOnly)) {
                    val g = m.groups[1] ?: m.groups[2] ?: continue
                    if (hasBlockedSuffix(narrationOnly, g.range.last + 1)) continue
                    val name = normalizeCandidateName(g.value, allowNickname = allowNickname) ?: continue
                    val v = voteOf(votes, name)
                    if (isFemale) {
                        v.strongFemale++
                        v.titleFemale++
                    } else {
                        v.strongMale++
                        v.titleMale++
                    }
                    if (markNamed && !isPureGenericTitle(name)) {
                        explicitlyNamed.add(name)
                    }
                }
            }
            applyTitleRegex(FEMALE_TITLE_PREFIX_REGEX, isFemale = true, allowNickname = false)
            applyTitleRegex(FEMALE_TITLE_SUFFIX_REGEX, isFemale = true, allowNickname = false)
            applyTitleRegex(FEMALE_NAMED_REGEX, isFemale = true, allowNickname = true, markNamed = true)
            applyTitleRegex(MALE_TITLE_PREFIX_REGEX, isFemale = false, allowNickname = false)
            applyTitleRegex(MALE_TITLE_SUFFIX_REGEX, isFemale = false, allowNickname = false)
            applyTitleRegex(MALE_NAMED_REGEX, isFemale = false, allowNickname = true, markNamed = true)

            // Rule 2 & Rule 3: 按句扫描
            for (rawSent in SENTENCE_SPLIT_REGEX.split(narrationOnly)) {
                val sent = rawSent.trim()
                if (sent.length < 4) continue
                val clauses = CLAUSE_SPLIT_REGEX.split(sent).map { it.trim() }.filter { it.isNotEmpty() }
                if (clauses.isEmpty()) continue

                // Rule 2: 仅绑定紧邻下一分句主语位 她/他
                for (ci in 0 until clauses.lastIndex) {
                    val c1 = clauses[ci]
                    val c2 = clauses[ci + 1]
                    val subjMatch = LEADING_SUBJECT_REGEX.find(c1) ?: continue
                    val subjRaw = subjMatch.groupValues[1]
                    if (hasBlockedSuffix(c1, subjMatch.range.last + 1)) continue
                    val subjName = normalizeCandidateName(subjRaw) ?: continue
                    if (OBJECT_PRONOUN_PREFIX_REGEX.containsMatchIn(c1)) continue
                    val pronMatch = ADJ_CLAUSE_PRONOUN_SUBJECT_REGEX.find(c2) ?: continue
                    val pron = pronMatch.groupValues[1]
                    val v = voteOf(votes, subjName)
                    if (pron == "她") {
                        v.strongFemale++
                        v.pronounFemale++
                    } else {
                        v.strongMale++
                        v.pronounMale++
                    }
                }

                // Rule 3: 句首主语绑定高纯度女性描写词（排除所有格/视觉动词干扰）
                val firstClause = clauses[0]
                val leadMatch = LEADING_SUBJECT_REGEX.find(firstClause) ?: continue
                if (hasBlockedSuffix(firstClause, leadMatch.range.last + 1)) continue
                val leadName = normalizeCandidateName(leadMatch.groupValues[1]) ?: continue
                for (dm in FEMALE_DESC_REGEX.findAll(sent)) {
                    val prefixStart = (dm.range.first - 8).coerceAtLeast(0)
                    val prefix = sent.substring(prefixStart, dm.range.first)
                    if (DESC_OTHER_OWNER_REGEX.containsMatchIn(prefix)) continue
                    voteOf(votes, leadName).weakFemale++
                    break
                }
            }
        }
    }
}
