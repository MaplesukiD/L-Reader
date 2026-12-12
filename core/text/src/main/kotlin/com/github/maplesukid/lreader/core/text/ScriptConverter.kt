package com.github.maplesukid.lreader.core.text

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.github.maplesukid.lreader.core.model.settings.Script

/**
 * Offline simplified/traditional conversion.
 *
 * The database always stores original text; conversion happens only when producing
 * display/speech/search values.
 */
object ScriptConverter {

    fun convert(text: String, script: Script): String {
        if (script == Script.ORIGINAL || text.isEmpty()) return text
        return runCatching {
            when (script) {
                Script.TRADITIONAL -> ZhConverterUtil.toTraditional(text)
                Script.SIMPLIFIED -> ZhConverterUtil.toSimple(text)
                Script.ORIGINAL -> text
            }
        }.getOrElse { text }
    }

    /**
     * Search query variants: because the source script is unknown, query both
     * simplified and traditional forms and merge result sets at the data layer.
     */
    fun queryVariants(query: String, displayScript: Script): List<String> {
        if (displayScript == Script.ORIGINAL) return listOf(query)
        val other = when (displayScript) {
            Script.TRADITIONAL -> convert(query, Script.SIMPLIFIED)
            Script.SIMPLIFIED -> convert(query, Script.TRADITIONAL)
            Script.ORIGINAL -> query
        }
        return if (other == query) listOf(query) else listOf(query, other)
    }
}
