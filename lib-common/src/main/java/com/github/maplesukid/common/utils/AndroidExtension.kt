package com.github.maplesukid.common.utils

import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import androidx.core.app.NotificationManagerCompat
import timber.log.Timber
import kotlin.jvm.Throws

private const val TAG = "AndroidExtension"

@SuppressLint("MissingPermission")
@Throws(ForegroundServiceStartNotAllowedException::class)
fun Service.startForegroundCompat(
    notificationId: Int,
    notification: Notification,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { // A14
        try {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "startForegroundCompat")
            NotificationManagerCompat.from(this)
                .notify(notificationId, notification)
        }
    } else {
        startForeground(notificationId, notification)
    }
}

fun Context.startForegroundServiceCompat(intent: Intent) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { // A12
        try {
            startForegroundService(intent)
        } catch (e: ForegroundServiceStartNotAllowedException/* S */) {
            Timber.tag(TAG).e(e, "startForegroundServiceCompat")
            startService(intent)
        }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) { // A8
        startForegroundService(intent)
    } else {
        startService(intent)
    }
}

fun View.performLongPress() {
    this.isHapticFeedbackEnabled = true
    this.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

fun Context.startActivity(clz: Class<*>) {
    startActivity(Intent(this, clz).apply { action = Intent.ACTION_VIEW })
}

val Context.layoutInflater: LayoutInflater
    get() = LayoutInflater.from(this)
