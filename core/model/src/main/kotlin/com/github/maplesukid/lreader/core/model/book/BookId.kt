package com.github.maplesukid.lreader.core.model.book

import kotlin.jvm.JvmInline

/** Stable identity of a book. Never reuse an id for a different book. */
@JvmInline
value class BookId(val value: String) {
    init {
        require(value.isNotBlank()) { "BookId must not be blank" }
    }
}
