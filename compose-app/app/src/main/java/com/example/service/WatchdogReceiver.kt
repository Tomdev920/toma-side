package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.SettingsStore
import com.example.data.TLog

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SettingsStore.load(context)
        if (!SettingsStore.armed(context)) return
        if (SideService.state.value.running) return
        TLog.line(context, "SIDE", "watchdog-restart", "")
        runCatching { SideService.start(context) }
            .onFailure { TLog.line(context, "SIDE", "watchdog-failed", (it.message ?: "").take(120)) }
    }
}
