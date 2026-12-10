package com.gameadshield

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the shield after a reboot if it was switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.enabled(context) || !Perms.allGranted(context)) return
        try {
            ShieldService.start(context)
        } catch (_: Exception) {
            // Background start was refused; the shield starts next time the app is opened.
        }
    }
}
