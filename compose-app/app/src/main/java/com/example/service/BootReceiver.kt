package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.SettingsStore
import com.example.data.TLog

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SettingsStore.load(context)
        if (!SettingsStore.armed(context)) return
        TLog.line(context, "SIDE", "boot-start", intent.action ?: "")
        runCatching { SideService.start(context) }
            .onFailure { TLog.line(context, "SIDE", "boot-start-failed", (it.message ?: "").take(120)) }
    }
}
