package com.gameadshield

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Process
import android.provider.Settings

object Perms {
    fun overlay(c: Context): Boolean = Settings.canDrawOverlays(c)

    @Suppress("DEPRECATION")
    fun usage(c: Context): Boolean {
        val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * True once the person has approved the VPN consent dialog for this app.
     *
     * Careful: VpnService.prepare() is not read-only. If the person already approved ADieu but another VPN
     * app is running, calling it makes ADieu take over and knocks the other VPN off. So while another VPN
     * is up we answer from a remembered result instead of asking Android.
     */
    fun vpn(c: Context): Boolean {
        if (otherVpnActive(c)) return Prefs.vpnConsented(c)
        val ok = VpnService.prepare(c) == null
        Prefs.setVpnConsented(c, ok)
        return ok
    }

    /** A VPN network exists that is not ADieu's own tunnel. */
    private fun otherVpnActive(c: Context): Boolean {
        if (ShieldService.tunnelUp) return false
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            @Suppress("DEPRECATION")
            cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        } catch (_: Exception) {
            false
        }
    }

    fun notifications(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
                c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * Everything the shield cannot work without: VPN consent and at least one app to protect.
     * Display over other apps (the floating button) and Usage access (show the button only in
     * protected apps) are optional, as are notifications.
     */
    fun allGranted(c: Context): Boolean = vpn(c) && Protected.resolve(c).isNotEmpty()
}