package com.github.maplesukid.lreader.core.audio.api

import com.github.maplesukid.lreader.core.model.settings.SleepMode
import kotlinx.coroutines.flow.StateFlow

/** Sleep-timer port consumed by feature:listen; implementation lives in core:audio. */
interface SleepController {
    val sleepMinutes: StateFlow<Int>
    val mode: StateFlow<SleepMode>

    fun setSleepTimer(minutes: Int)
    fun sleepAtChapterEnd()
    fun sleepAtGroupEnd(fromGroup: Int)
    fun disarmForResume()
}
