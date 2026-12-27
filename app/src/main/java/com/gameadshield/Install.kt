package com.gameadshield

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** Helpers for the install-related roadblocks newer Android versions put in front of the person. */
object Install {

    /** Installer apps that only copy a downloaded file. Anything else (Play, F-Droid, a store app) counts as a store. */
    private val FILE_INSTALLERS = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.miui.packageinstaller",
    )

    /**
     * True when the app was installed from a downloaded file (browser, chat app, file manager) instead of a store.
     * Android 15+ then blocks "Display over other apps" and "Usage access" until the person allows
     * restricted settings from the app info page.
     */
    fun isSideloaded(c: Context): Boolean {
        try {
            val pm = c.packageManager
            if (Build.VERSION.SDK_INT >= 30) {
                val info = pm.getInstallSourceInfo(c.packageName)
                if (Build.VERSION.SDK_INT >= 33) {
                    when (info.packageSource) {
                        PackageInstaller.PACKAGE_SOURCE_STORE -> return false
                        PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE,
                        PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE,
                        -> return true
                    }
                }
                return looksLikeFileInstaller(info.installingPackageName)
            }
            @Suppress("DEPRECATION")
            return looksLikeFileInstaller(pm.getInstallerPackageName(c.packageName))
        } catch (_: Exception) {
            return false
        }
    }

    private fun looksLikeFileInstaller(installer: String?): Boolean = installer == null || installer in FILE_INSTALLERS

    /** Opens this app's page in system settings (where "Allow restricted settings" lives in the top-right menu). */
    fun openAppInfo(c: Context) {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
    }

    /** Opens this app's notification settings. Used when Android will no longer show the permission prompt. */
    fun openNotificationSettings(c: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
        try {
            c.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            openAppInfo(c)
        }
    }

    /**
     * Starts the first intent this phone can open. Some phone makers have no screen for a given
     * settings page; if none opens, the app info page is the fallback.
     */
    fun startFirst(a: Activity, vararg intents: Intent) {
        for (intent in intents) {
            try {
                a.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        try {
            openAppInfo(a)
        } catch (_: Exception) {
        }
    }
}
