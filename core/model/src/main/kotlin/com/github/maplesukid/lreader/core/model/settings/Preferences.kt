package com.github.maplesukid.lreader.core.model.settings

/** Script conversion preference; storage uses [wireValue]. */
enum class Script(val wireValue: String) {
    ORIGINAL("orig"),
    SIMPLIFIED("hans"),
    TRADITIONAL("hant"),
    ;

    companion object {
        fun fromWire(value: String): Script =
            entries.firstOrNull { it.wireValue == value } ?: ORIGINAL
    }
}

/** Sleep timer mode; minutes/chapter/group are persisted as a preference value. */
enum class SleepMode {
    OFF,
    MINUTES,
    CHAPTER_END,
    GROUP_END,
}
