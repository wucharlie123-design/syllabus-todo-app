package com.group7.eventtodo

import android.app.Activity
import android.app.AlertDialog

internal object NotificationWelcome {
    fun shouldAsk(seen: Boolean, enabled: Boolean, installed: Long, updated: Long) =
        !seen && !enabled && installed == updated

    fun needsSettings(requestedBefore:Boolean, showRationale:Boolean) = requestedBefore && !showRationale

    fun maybeShow(activity: Activity, request: () -> Unit) {
        val prefs = activity.getSharedPreferences("permission_welcome", Activity.MODE_PRIVATE)
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val seen = prefs.getBoolean("notifications_seen", false)
        if (seen) return
        val show = shouldAsk(seen, ReminderScheduler.allowed(activity), info.firstInstallTime, info.lastUpdateTime)
        // An existing installation is not a new first install; don't surprise upgraded users.
        prefs.edit().putBoolean("notifications_seen", true).apply()
        if (!show || activity.isFinishing || activity.isDestroyed) return
        dialog(activity,request).show()
    }

    fun dialog(activity: Activity, request: () -> Unit): AlertDialog =
        AlertDialog.Builder(activity).setTitle("開啟活動提醒？")
            .setMessage("允許通知後，SnaPlan 才能在你設定的時間提醒活動。你可以選擇提前多久通知，也能稍後到提醒設定開啟。")
            .setPositiveButton("開啟通知") { _, _ -> request() }
            .setNegativeButton("暫時不要", null).create()
}
