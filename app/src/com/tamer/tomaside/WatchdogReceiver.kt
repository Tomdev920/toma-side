package com.tamer.tomaside

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * منبه كل ربع ساعة: لو النظام قتل الخدمة (شاومي/إنفينكس بيعملوا كده)،
 * بترجع تشتغل من غير ما يحتاج يفتح التطبيق.
 */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Settings.load(context)
        if (!Settings.armed(context)) return
        if (SideService.running) return
        TLog.line(context, "SIDE", "watchdog-restart", "")
        try {
            SideService.start(context)
        } catch (e: Exception) {
            TLog.line(context, "SIDE", "watchdog-failed", (e.message ?: "").take(120))
        }
    }
}
