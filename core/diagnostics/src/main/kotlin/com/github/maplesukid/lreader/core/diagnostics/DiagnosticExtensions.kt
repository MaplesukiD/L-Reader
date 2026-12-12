package com.github.maplesukid.lreader.core.diagnostics

fun DiagnosticSink.info(tag: String, message: String) {
    emit(DiagnosticEvent(System.currentTimeMillis(), DiagnosticLevel.INFO, tag, message))
}

fun DiagnosticSink.warn(tag: String, message: String, error: Throwable? = null) {
    emit(DiagnosticEvent(System.currentTimeMillis(), DiagnosticLevel.WARN, tag, message, error))
}

fun DiagnosticSink.error(tag: String, message: String, error: Throwable? = null) {
    emit(DiagnosticEvent(System.currentTimeMillis(), DiagnosticLevel.ERROR, tag, message, error))
}
