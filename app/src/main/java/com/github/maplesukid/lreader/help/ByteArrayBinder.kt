package com.github.maplesukid.lreader.help

import android.os.Binder

// Binder 用于传递大数据
class ByteArrayBinder(val data: ByteArray) : Binder()