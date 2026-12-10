package com.gameadshield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import android.os.SystemClock
import android.util.Log
import java.net.InetAddress

/**
 * Runs in the background while "Protect my games" is on. Every ~1.5 s it checks which app is on
 * screen. When that is a game it turns the ad filter on and shows the floating head; when the
 * game is left it turns both off again.
 */
class ShieldService : VpnService() {

    companion object {
        private const val TAG = "ShieldService"
        const val ACTION_START = "com.gameadshield.action.START"
        const val ACTION_STOP = "com.gameadshield.action.STOP"

        private const val CHANNEL = "shield_status"
        private const val NOTIF_ID = 1
        private const val POLL_MS = 1500L
        private const val AWAY_LIMIT = 3 // polls (~4.5 s) away from the game before the session ends
        private const val RETRY_MS = 10_000L

        // A private /24 that exists only inside the tunnel. Only the DNS address is routed into it.
        private const val CLIENT_IP = "10.111.222.2"
        private const val DNS_IP = "10.111.222.1"
        private val FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8")

        @Volatile
        var running = false
            private set

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ShieldService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ShieldService::class.java))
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
    @Volatile // read by the DNS thread when logging lookups
    private var activeGame: String? = null
    private var awayPolls = 0
    private var lastForeground: String? = null
    private var nextAttempt = 0L
    private var statusText = ""

    @Volatile
    private var blockAds = true

    private var dnsCache: List<InetAddress> = emptyList()
    private var dnsCacheAt = 0L

    // ---- lifecycle -----------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        running = true
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Ad Shield status", NotificationManager.IMPORTANCE_LOW),
        )
        QueryLog.init(this)
        detector = GameDetector(this)
        // Built-in list plus whatever the person has ticked in the log screen (read live on every lookup).
        blocklist = Blocklist.load(this) { QueryLog.confirmed }
        bubble = Bubble(this) { block ->
            blockAds = block
            refreshNotification()
        }
        statusText = "Waiting for a chosen app"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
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
        if (!polling) {
            polling = true
            detector.refreshSettings()
            handler.post(tick)
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bubble.reposition()
    }

    /** Another VPN took over, or the person revoked VPN access. Keep watching; we will retry. */
    override fun onRevoke() {
        // Called on a binder thread; the overlay window and notification must be touched on the main thread.
        handler.post {
            endSession()
            setStatus("Another VPN took over - open ADieu to re-approve")
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        polling = false
        endSession()
        QueryLog.flush()
        running = false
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
        // Session already running but the filter died (tunnel closed, etc.): tear down, retry shortly.
        if (activeGame != null && filter?.isAlive == false) {
            endSession()
            nextAttempt = SystemClock.elapsedRealtime() + 3000
        }

        val power = getSystemService(PowerManager::class.java)
        if (!power.isInteractive) return // screen off: hold the current state

        if (!Perms.usage(this)) {
            setStatus("Usage access is off - open ADieu")
            return
        }

        val fg = detector.poll() ?: return
        if (fg != lastForeground) {
            lastForeground = fg
            detector.refreshSettings()
        }

        when {
            detector.isGame(fg) -> {
                awayPolls = 0
                if (activeGame == null) {
                    beginSession(fg)
                } else if (activeGame != fg) {
                    activeGame = fg
                    refreshNotification()
                }
                applyBubbleRules()
            }
            detector.isIgnorable(fg) -> Unit // keyboard / system UI over the game: stay put
            activeGame != null -> if (++awayPolls >= AWAY_LIMIT) endSession()
        }
    }

    // ---- session -------------------------------------------------------------------------

    private fun beginSession(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now < nextAttempt) return
        if (!Perms.vpn(this)) {
            setStatus("VPN permission needed - open ADieu")
            nextAttempt = now + RETRY_MS
            return
        }
        blockAds = true
        if (!startFilter()) {
            setStatus("Couldn't start the ad filter - will retry")
            nextAttempt = now + RETRY_MS
            return
        }
        activeGame = pkg
        awayPolls = 0
        applyBubbleRules()
        bubble.setMode(block = true)
        bubble.show()
        refreshNotification()
    }

    /** Full-screen hiding applies to apps Android does not list as games; games run full screen all the time. */
    private fun applyBubbleRules() {
        val pkg = activeGame ?: return
        bubble.hideInFullscreen = Prefs.hideInFullscreen(this) && !detector.isMarkedGame(pkg)
    }

    private fun endSession() {
        bubble.hide()
        filter?.stop()
        filter = null
        tun = null // the filter thread closes the tunnel itself
        QueryLog.flush()
        if (activeGame != null) {
            activeGame = null
            setStatus("Waiting for a chosen app")
        }
    }

    private fun startFilter(): Boolean {
        val pfd = try {
            Builder()
                .setSession("ADieu")
                .setMtu(1500)
                .addAddress(CLIENT_IP, 24)
                .addDnsServer(DNS_IP)
                .addRoute(DNS_IP, 32) // only DNS goes through us; game traffic is untouched
                .establish()
        } catch (e: Exception) {
            Log.e(TAG, "establish failed", e)
            null
        } ?: return false
        tun = pfd
        filter = DnsFilter(
            tun = pfd,
            blocklist = blocklist,
            upstream = { upstreamDns() },
            protect = { socket -> protect(socket) },
            isBlocking = { blockAds },
            onQuery = { name -> QueryLog.record(name, activeGame) },
        ).also { it.start() }
        return true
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
        val game = activeGame
        statusText = if (game == null) {
            "Waiting for a chosen app"
        } else {
            val name = labelOf(game)
            if (blockAds) "Blocking ads in $name" else "Ads allowed in $name"
        }
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun setStatus(text: String) {
        statusText = text
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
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
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ShieldService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("ADieu")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_shield), "Turn off", stop).build())
            .build()
    }
}
