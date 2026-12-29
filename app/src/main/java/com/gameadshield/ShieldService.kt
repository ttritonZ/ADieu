package com.gameadshield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.system.OsConstants
import android.util.Log
import android.widget.Toast
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs while ADieu is switched on.
 *
 * Per-app VPN: the tunnel is set up for the chosen apps only, so only their DNS lookups reach the
 * filter, and the filter works all the time without needing to know which app is on screen. The
 * optional extras are the floating ads on/off button, which is shown over the chosen apps when
 * Usage access is granted (and over every app when it isn't), and a Quick Settings tile.
 */
class ShieldService : VpnService() {

    companion object {
        private const val TAG = "ShieldService"
        const val ACTION_START = "com.gameadshield.action.START"
        const val ACTION_STOP = "com.gameadshield.action.STOP"
        const val ACTION_TOGGLE_ADS = "com.gameadshield.action.TOGGLE_ADS"

        private const val CHANNEL = "shield_status"
        private const val NOTIF_ID = 1
        private const val POLL_MS = 1500L
        private const val AWAY_LIMIT = 3 // polls (~4.5 s) outside the chosen apps before the button hides
        private const val RETRY_MS = 8_000L

        // A private /24 that exists only inside the tunnel. Only the DNS address is routed into it.
        private const val CLIENT_IP = "10.111.222.2"
        private const val DNS_IP = "10.111.222.1"
        private val FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8")

        @Volatile
        var running = false
            private set

        /** True while ads are being blocked. Reset to true each time the service starts. */
        @Volatile
        var blocking = true
            private set

        /** True while ADieu's own VPN tunnel is open. */
        @Volatile
        var tunnelUp = false
            private set

        @Volatile
        private var instance: ShieldService? = null

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ShieldService::class.java).setAction(ACTION_START))
        }

        /**
         * Fully shuts ADieu down: closes the VPN, removes the notification and ends the service.
         * stopService() alone is not enough: while the VPN is open, Android keeps the VpnService bound,
         * so the service is never destroyed and the VPN (and notification) would stay up.
         */
        fun stop(ctx: Context) {
            val s = instance
            if (s != null) s.handler.post { s.shutdown() } else ctx.stopService(Intent(ctx, ShieldService::class.java))
        }

        /** Switches ad blocking on or off for the chosen apps. Does nothing if the service is not running. */
        fun setBlocking(block: Boolean) {
            instance?.let { s -> s.handler.post { s.applyBlocking(block, announce = false) } }
        }

        /** The protection level or the downloaded lists changed: re-read them into the running filter. */
        fun reloadLists() {
            instance?.let { s -> s.loadListsAsync() }
        }

        /** The chosen apps changed: rebuild the tunnel for the new list. */
        fun reload() {
            Protected.invalidate()
            instance?.let { s -> s.handler.post { s.reloadIfChanged() } }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var nm: NotificationManager
    private lateinit var detector: GameDetector
    private lateinit var blocklist: Blocklist
    private lateinit var bubble: Bubble

    private var polling = false
    private var tun: ParcelFileDescriptor? = null
    private var filter: DnsFilter? = null
    private var activeApps: Set<String> = emptySet()
    private var nextAttempt = 0L
    private var nextListTry = 0L
    private var statusText = ""
    private var awayPolls = 0
    private var lastForeground: String? = null

    @Volatile // read by the DNS thread when logging lookups
    private var frontApp: String? = null

    private var dnsCache: List<InetAddress> = emptyList()
    private var dnsCacheAt = 0L
    private val uidNames = ConcurrentHashMap<Int, String>()

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // A game was installed or removed. Wait a moment: installs send several broadcasts.
            handler.removeCallbacks(reloadSoon)
            handler.postDelayed(reloadSoon, 1500)
        }
    }
    private val reloadSoon = Runnable {
        Protected.invalidate()
        reloadIfChanged()
    }

    // ---- lifecycle -----------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        blocking = true
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "ADieu status", NotificationManager.IMPORTANCE_LOW),
        )
        QueryLog.init(this)
        detector = GameDetector(this)
        // Built-in list plus whatever the person has ticked in the log screen (read live on every lookup).
        blocklist = Blocklist.load(this) { QueryLog.confirmed }
        bubble = Bubble(this) { block -> applyBlocking(block, announce = true) }
        statusText = "Starting"
        loadListsAsync()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(packageReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(packageReceiver, f)
        }
        refreshTile()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs.setEnabled(this, false)
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ADS -> {
                applyBlocking(!blocking, announce = false)
                return START_STICKY
            }
        }
        if (intent == null && !Prefs.enabled(this)) { // sticky restart after the person switched us off
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            promoteToForeground()
        } catch (e: Exception) {
            Log.e(TAG, "could not start in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        nextAttempt = 0L // a fresh start (e.g. the person pressed Turn on) never waits for an old retry timer
        if (!polling) {
            polling = true
            detector.refreshSettings()
            handler.post(tick)
        } else if (blocking && filter == null) {
            handler.post { step() }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bubble.reposition()
    }

    /**
     * Another VPN took over, or the person pressed Disconnect on the system VPN notification. ADieu keeps
     * running (button, notification, tile) but switches to "ads allowed" mode, since its VPN is gone.
     */
    override fun onRevoke() {
        // Called on a binder thread; the overlay window and notification must be touched on the main thread.
        handler.post {
            stopFilter()
            blocking = false
            bubble.setMode(false)
            setStatus("VPN disconnected - ads allowed")
            refreshNotification()
            refreshTile()
        }
    }

    /** Complete teardown, in an order that does not depend on the service being destroyed first. */
    private fun shutdown() {
        polling = false
        handler.removeCallbacks(tick)
        handler.removeCallbacks(reloadSoon)
        bubble.hide()
        stopFilter() // closes the tunnel: the VPN and its key icon go away now
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        nm.cancel(NOTIF_ID)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(reloadSoon)
        polling = false
        try {
            unregisterReceiver(packageReceiver)
        } catch (_: Exception) {
        }
        bubble.hide()
        stopFilter()
        nm.cancel(NOTIF_ID)
        QueryLog.flush()
        running = false
        instance = null
        refreshTile()
        super.onDestroy()
    }

    // ---- polling -------------------------------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            try {
                step()
            } catch (t: Throwable) {
                Log.e(TAG, "poll failed", t)
            }
            QueryLog.flushIfDirty()
            if (polling) handler.postDelayed(this, POLL_MS)
        }
    }

    private fun step() {
        if (!polling) return // shut down: never bring the VPN back from a late callback
        if (filter?.isAlive == false) { // tunnel closed underneath us
            stopFilter()
            nextAttempt = SystemClock.elapsedRealtime() + 3000
        }
        if (blocking && filter == null) startFilterIfPossible()
        refreshListsIfStale()
        updateButton()
    }

    /** Shows or hides the floating button. */
    private fun updateButton() {
        if (!Perms.overlay(this)) {
            bubble.hide()
            return
        }
        val power = getSystemService(PowerManager::class.java)
        if (!power.isInteractive) return // screen off: hold the current state

        if (!Perms.usage(this)) {
            // We can't tell which app is in front, so the button stays on screen. Games run full screen
            // all the time, so hiding it for full-screen video would hide it in games too: keep it.
            frontApp = null
            bubble.hideInFullscreen = false
            bubble.show()
            return
        }

        val fg = detector.poll()
        if (fg != null && fg != lastForeground) {
            lastForeground = fg
            detector.refreshSettings()
        }
        when {
            fg != null && fg in activeApps -> {
                awayPolls = 0
                frontApp = fg
                bubble.hideInFullscreen = Prefs.hideInFullscreen(this) && !detector.isMarkedGame(fg)
                bubble.show()
            }
            fg != null && detector.isIgnorable(fg) -> Unit // keyboard / system UI over the app: stay put
            else -> if (++awayPolls >= AWAY_LIMIT) {
                frontApp = null
                bubble.hide()
            }
        }
    }

    // ---- HaGeZi lists ----------------------------------------------------------------------

    /** Reads the downloaded lists on a background thread (about a second for the biggest level), then swaps them in. */
    private fun loadListsAsync() {
        Thread({
            try {
                val set = ListUpdater.load(this)
                blocklist.setLists(set)
                if (set.size > 0) Prefs.setListsUpdated(this, Prefs.listsUpdatedAt(this), set.size)
            } catch (t: Throwable) {
                Log.e(TAG, "could not load lists", t)
            }
        }, "list-load").start()
    }

    /** Once a day (and right after a level change), fetch fresh lists. Failures retry every 30 minutes. */
    private fun refreshListsIfStale() {
        val now = SystemClock.elapsedRealtime()
        if (now < nextListTry || ListUpdater.busy || !ListUpdater.isStale(this)) return
        nextListTry = now + 30 * 60 * 1000L
        ListUpdater.update(this) { ok -> if (ok) handler.post { loadListsAsync() } }
    }

    // ---- ad filter -----------------------------------------------------------------------

    private fun startFilterIfPossible() {
        val now = SystemClock.elapsedRealtime()
        if (now < nextAttempt) return
        if (!Perms.vpn(this)) {
            // A service can't show Android's VPN consent screen, so fall back to "ads allowed" until the app can.
            blocking = false
            bubble.setMode(false)
            setStatus("VPN permission needed - open ADieu, then tap Block ads")
            refreshTile()
            return
        }
        val apps = Protected.resolve(this, force = true)
        if (apps.isEmpty()) {
            // An empty allowed-apps list would mean "every app", so never start the tunnel without apps.
            setStatus("Choose the apps to protect - open ADieu")
            nextAttempt = now + RETRY_MS
            return
        }
        val pfd = try {
            establish(apps)
        } catch (e: Exception) {
            Log.e(TAG, "establish failed", e)
            null
        }
        if (pfd == null) {
            setStatus("Couldn't start the ad filter - will retry")
            nextAttempt = now + RETRY_MS
            return
        }
        tun = pfd
        tunnelUp = true
        activeApps = apps
        filter = DnsFilter(
            tun = pfd,
            blocklist = blocklist,
            upstream = { upstreamDns() },
            protect = { socket -> protect(socket) },
            isBlocking = { blocking },
            onQuery = { name, from -> QueryLog.record(name, ownerOf(from)) },
            ownersOf = { from -> packagesOf(from) },
        ).also { it.start() }
        refreshNotification()
    }

    private fun establish(apps: Set<String>): ParcelFileDescriptor? {
        val b = Builder()
            .setSession("ADieu")
            .setMtu(1500)
            .addAddress(CLIENT_IP, 24)
            .addDnsServer(DNS_IP)
            .addRoute(DNS_IP, 32) // only DNS goes through us; the apps' real traffic is untouched
        var added = 0
        for (pkg in apps) {
            try {
                b.addAllowedApplication(pkg) // per-app VPN: only these apps' lookups enter the tunnel
                added++
            } catch (_: PackageManager.NameNotFoundException) {
                // uninstalled since the list was built
            }
        }
        if (added == 0) return null
        return b.establish()
    }

    private fun stopFilter() {
        filter?.stop()
        filter = null
        // Close the tunnel right away so Android drops the VPN (and its key icon) now, not after the
        // filter thread's next wake-up. Closing twice is harmless; the filter thread closes it too.
        try {
            tun?.close()
        } catch (_: Exception) {
        }
        tun = null
        tunnelUp = false
        activeApps = emptySet()
        QueryLog.flush()
    }

    private fun reloadIfChanged() {
        if (!running || !blocking) return // in "ads allowed" mode there is no VPN; the list is read at the next Block
        val now = Protected.resolve(this, force = true)
        if (now == activeApps && filter?.isAlive == true) return
        stopFilter()
        nextAttempt = 0L
        step()
    }

    // ---- ads on / off --------------------------------------------------------------------

    /**
     * Block = the per-app VPN is up. Allow = the VPN is closed completely (so nothing is filtered and
     * no stale state is left), while the button, notification and tile keep running.
     */
    private fun applyBlocking(block: Boolean, announce: Boolean) {
        blocking = block
        statusText = ""
        if (block) {
            nextAttempt = 0L
            if (filter == null) startFilterIfPossible() // may fall back to allow mode, e.g. VPN consent missing
        } else {
            stopFilter()
        }
        bubble.setMode(blocking)
        if (announce) {
            val msg = when {
                blocking -> "Ads blocked"
                block -> "Open ADieu to allow the VPN"
                else -> "Ads allowed"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        refreshNotification()
        refreshTile()
    }

    private fun refreshTile() {
        try {
            TileService.requestListeningState(this, ComponentName(this, AdsTile::class.java))
        } catch (_: Exception) {
        }
    }

    /** Every package that shares the uid behind a lookup (or the app in front when Android can't say). */
    private fun packagesOf(p: DnsPacket.Udp): Collection<String> {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val cm = getSystemService(ConnectivityManager::class.java)
                val uid = cm.getConnectionOwnerUid(
                    OsConstants.IPPROTO_UDP,
                    InetSocketAddress(InetAddress.getByAddress(p.srcIp), p.srcPort),
                    InetSocketAddress(InetAddress.getByAddress(p.dstIp), p.dstPort),
                )
                if (uid != Process.INVALID_UID) {
                    val all = packageManager.getPackagesForUid(uid)
                    if (!all.isNullOrEmpty()) return all.toList()
                }
            } catch (_: Throwable) {
            }
        }
        return listOfNotNull(frontApp)
    }

    /** Which app a lookup came from: Android's connection owner for the tunnel packet, or the app in front. */
    private fun ownerOf(p: DnsPacket.Udp): String? {
        if (Build.VERSION.SDK_INT < 29) return frontApp
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val uid = cm.getConnectionOwnerUid(
                OsConstants.IPPROTO_UDP,
                InetSocketAddress(InetAddress.getByAddress(p.srcIp), p.srcPort),
                InetSocketAddress(InetAddress.getByAddress(p.dstIp), p.dstPort),
            )
            if (uid != Process.INVALID_UID) {
                return uidNames.getOrPut(uid) { packageManager.getPackagesForUid(uid)?.firstOrNull() ?: return frontApp }
            }
        } catch (_: Throwable) {
        }
        return frontApp
    }

    /** The real DNS servers of the phone's actual connection (Wi-Fi preferred), plus public fallbacks. */
    @Synchronized
    @Suppress("DEPRECATION")
    private fun upstreamDns(): List<InetAddress> {
        val now = SystemClock.elapsedRealtime()
        if (dnsCache.isNotEmpty() && now - dnsCacheAt < 5000) return dnsCache
        val cm = getSystemService(ConnectivityManager::class.java)
        val out = ArrayList<InetAddress>()
        try {
            val nets = cm.allNetworks
                .mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } }
                .filter { (_, c) ->
                    c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }
                .sortedByDescending { (_, c) ->
                    val wired = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    val valid = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    (if (valid) 2 else 0) + (if (wired) 1 else 0)
                }
            for ((n, _) in nets) {
                cm.getLinkProperties(n)?.dnsServers?.forEach { if (it !in out) out.add(it) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not read system DNS", e)
        }
        for (f in FALLBACK_DNS) {
            val a = InetAddress.getByName(f) // literal address, no lookup happens
            if (a !in out) out.add(a)
        }
        dnsCache = out
        dnsCacheAt = now
        return out
    }

    // ---- notification --------------------------------------------------------------------

    private fun refreshNotification() {
        if (!polling) return // after shutdown a late update would re-post a notification that nothing can remove
        val n = activeApps.size
        statusText = when {
            !blocking -> if (statusText.startsWith("VPN ")) statusText else "Ads allowed (VPN off)"
            filter == null -> statusText
            else -> "Blocking ads in $n ${if (n == 1) "app" else "apps"}"
        }
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun setStatus(text: String) {
        if (!polling) return
        if (statusText == text) return
        statusText = text
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun promoteToForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val toggle = PendingIntent.getService(
            this, 2, Intent(this, ShieldService::class.java).setAction(ACTION_TOGGLE_ADS), flags,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ShieldService::class.java).setAction(ACTION_STOP), flags,
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_shield)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("ADieu")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(icon, if (blocking) "Allow ads" else "Block ads", toggle).build())
            .addAction(Notification.Action.Builder(icon, "Turn off", stop).build())
            .build()
    }
}
