package com.gameadshield

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import android.widget.Toast

/** The "Grant" actions for each permission, shared by the setup screen and the tutorial. */
object Grants {
    const val REQ_VPN = 1
    const val REQ_NOTIF = 2

    fun vpn(a: Activity) {
        val intent = try {
            VpnService.prepare(a)
        } catch (_: Exception) {
            null
        }
        if (intent == null) return
        try {
            a.startActivityForResult(intent, REQ_VPN)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                a,
                "This phone can't show the VPN permission screen. Check that no other VPN or device policy is blocking it.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun overlay(a: Activity) {
        Install.startFirst(a, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${a.packageName}")))
    }

    fun usage(a: Activity) {
        Install.startFirst(
            a,
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${a.packageName}")),
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        )
    }

    /**
     * Android shows the notification prompt at most twice. After a second "Don't allow" it silently ignores
     * further requests, so from then on the only way is the notification settings page.
     */
    fun notifications(a: Activity) {
        if (Build.VERSION.SDK_INT < 33) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (Prefs.askedNotifications(a) && !a.shouldShowRequestPermissionRationale(permission)) {
            Install.openNotificationSettings(a)
        } else {
            Prefs.setAskedNotifications(a, true)
            a.requestPermissions(arrayOf(permission), REQ_NOTIF)
        }
    }

    /** Explains how to unlock a setting that Android greys out for apps installed from a file. */
    fun showBlockedHelp(a: Activity, what: String) {
        AlertDialog.Builder(a)
            .setTitle("Couldn't turn on \"$what\"?")
            .setMessage(
                "If Android said this setting is restricted, that is normal for an app installed from a file, " +
                    "a browser or a chat app. To allow it:\n\n" +
                    "1. Tap Open app info.\n" +
                    "2. Tap the three-dot menu at the top right.\n" +
                    "3. Tap \"Allow restricted settings\" and confirm with your PIN or fingerprint.\n" +
                    "4. Come back and tap Grant again.\n\n" +
                    "Don't see the menu or the option? Try Grant once more first, then check again: " +
                    "it only appears after Android has blocked an attempt.",
            )
            .setPositiveButton("Open app info") { _, _ -> Install.openAppInfo(a) }
            .setNegativeButton("Close", null)
            .show()
    }
}
