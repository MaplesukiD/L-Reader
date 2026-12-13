package com.github.maplesukid.lreader.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.github.maplesukid.common.utils.longToast
import com.github.maplesukid.common.utils.toast
import com.github.maplesukid.lreader.R
import splitties.systemservices.powerManager


object MyTools {
    const val TAG = "MyTools"

    fun Context.isIgnoringBatteryOptimizations(): Boolean =
        powerManager.isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife")
    fun Context.killBattery() {
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) {
            toast(R.string.added_battery_optimization_whitelist)
        } else {
            kotlin.runCatching {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            }.onFailure {
                toast(R.string.system_not_support_please_manual_set)
            }
        }
    }

}

/** 顶层包装：MyTools 里的成员扩展不能直接 import */
fun Context.requestBatteryWhitelist() = with(MyTools) { killBattery() }
