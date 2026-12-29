package com.tamer.tomaside

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** بيشغّل الاستقبال لوحده بعد ما الموبايل يرستَرت أو التطبيق يتحدّث. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Settings.load(context)
        if (!Settings.armed(context)) return
        TLog.line(context, "SIDE", "boot-start", intent.action ?: "")
        try {
            SideService.start(context)
        } catch (e: Exception) {
            TLog.line(context, "SIDE", "boot-start-failed", (e.message ?: "").take(120))
        }
    }
}
