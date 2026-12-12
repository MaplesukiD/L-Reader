package com.github.maplesukid.lreader.core.diagnostics

import kotlinx.coroutines.flow.Flow

enum class DiagnosticLevel { VERBOSE, DEBUG, INFO, WARN, ERROR }

/** A diagnostic event is a plain value; storage/Timber/file sinks are app-side adapters. */
data class DiagnosticEvent(
    val timestampEpochMillis: Long,
    val level: DiagnosticLevel,
    val tag: String,
    val message: String,
    val error: Throwable? = null,
)

/** Emit side used by data/audio/tts/usecase modules. */
fun interface DiagnosticSink {
    fun emit(event: DiagnosticEvent)
}

object NoopDiagnosticSink : DiagnosticSink {
    override fun emit(event: DiagnosticEvent) = Unit
}

/** Observe side used by the settings/diagnostics UI. */
interface DiagnosticStream {
    val events: Flow<DiagnosticEvent>
}
