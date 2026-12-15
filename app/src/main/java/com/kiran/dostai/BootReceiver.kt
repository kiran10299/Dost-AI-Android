package com.kiran.dostai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = Prefs(context)
            if (prefs.wakeEnabled) {
                try {
                    ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
                } catch (_: Exception) {}
            }
        }
    }
}
