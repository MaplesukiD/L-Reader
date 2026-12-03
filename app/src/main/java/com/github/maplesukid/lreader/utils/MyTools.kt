package com.github.maplesukid.lreader.utils

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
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

    /* 添加快捷方式：minSdk 26，直接用 ShortcutManager 申请固定 */
    @Suppress("DEPRECATION")
    fun addShortcut(
        ctx: Context,
        name: String,
        id: String,
        iconResId: Int,
        launcherIntent: Intent
    ) {
        ctx.longToast(R.string.add_shortcut_if_fail_tips)
        val shortcutManager: ShortcutManager = ctx.getSystemService(ShortcutManager::class.java)
        if (!shortcutManager.isRequestPinShortcutSupported) return
        launcherIntent.action = Intent.ACTION_VIEW
        val pinShortcutInfo = ShortcutInfo.Builder(ctx, id)
            .setIcon(Icon.createWithResource(ctx, iconResId))
            .setIntent(launcherIntent)
            .setShortLabel(name)
            .build()
        val pinnedShortcutCallbackIntent =
            shortcutManager.createShortcutResultIntent(pinShortcutInfo)
        val pendingIntentFlags =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_IMMUTABLE else 0
        val successCallback = PendingIntent.getBroadcast(
            ctx, 0, pinnedShortcutCallbackIntent, pendingIntentFlags
        )
        shortcutManager.requestPinShortcut(pinShortcutInfo, successCallback.intentSender)
    }
}

/** 顶层包装：MyTools 里的成员扩展不能直接 import */
fun Context.requestBatteryWhitelist() = with(MyTools) { killBattery() }
