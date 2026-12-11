package com.github.maplesukid.common.utils

import android.content.res.Resources

object SizeUtils {
    fun dp2px(dpValue: Float): Int {
        val scale: Float = Resources.getSystem().displayMetrics.density
        return (dpValue * scale + 0.5f).toInt()
    }

    fun px2dp(pxValue: Float): Int {
        val scale: Float = Resources.getSystem().displayMetrics.density
        return (pxValue / scale + 0.5f).toInt()
    }
}

val Int.dp: Int get() = SizeUtils.dp2px(this.toFloat())
val Int.px: Int get() = SizeUtils.px2dp(this.toFloat())
