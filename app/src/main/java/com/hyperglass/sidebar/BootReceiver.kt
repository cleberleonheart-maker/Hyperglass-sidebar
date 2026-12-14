package com.hyperglass.sidebar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.getBoolean(context, Prefs.AUTOSTART, false)) return
        if (!Settings.canDrawOverlays(context)) return
        ContextCompat.startForegroundService(
            context,
            Intent(context, SidebarService::class.java).setAction(SidebarService.ACTION_START)
        )
    }
}
