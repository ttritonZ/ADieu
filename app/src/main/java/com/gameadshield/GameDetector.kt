package com.gameadshield

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager

/** Works out which app is on screen and whether it counts as a game. */
class GameDetector(private val ctx: Context) {

    private val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val pm = ctx.packageManager

    private var lastQuery = 0L
    private var foreground: String? = null

    private var games: Set<String> = emptySet()
    private var known: Set<String> = emptySet()
    private var auto = true
    private var ignorable: Set<String> = emptySet()
    private val markedCache = HashMap<String, Boolean>()

    /** Re-reads the game list and the keyboard apps; cheap enough to call when the foreground app changes. */
    fun refreshSettings() {
        games = Prefs.games(ctx)
        known = Prefs.known(ctx)
        auto = Prefs.autoDetect(ctx)
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val set = HashSet<String>()
        set.add(ctx.packageName)
        set.add("com.android.systemui")
        imm.enabledInputMethodList.forEach { set.add(it.packageName) }
        ignorable = set
    }

    /** Latest app to come to the foreground, or null if unknown (e.g. no usage access). */
    @Suppress("DEPRECATION")
    fun poll(): String? {
        val now = System.currentTimeMillis()
        val from = if (lastQuery == 0L) now - 3 * 60 * 60 * 1000L else lastQuery - 2000L
        try {
            val events = usm.queryEvents(from, now)
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) foreground = e.packageName
            }
        } catch (_: SecurityException) {
            return null
        }
        lastQuery = now
        return foreground
    }

    fun isGame(pkg: String): Boolean {
        if (pkg in games) return true
        // Apps the person has seen in the picker and left unticked stay excluded.
        if (!auto || pkg in known || pkg in ignorable) return false
        return isMarkedGame(pkg)
    }

    /** True if Android itself lists [pkg] as a game. Games always run full screen, so the head stays visible in them. */
    fun isMarkedGame(pkg: String): Boolean = markedCache.getOrPut(pkg) {
        try {
            Games.isMarked(pm.getApplicationInfo(pkg, 0))
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Apps that may briefly be on top during play (keyboard, system UI, this app) without meaning the game was left. */
    fun isIgnorable(pkg: String): Boolean = pkg in ignorable
}

object Games {
    @Suppress("DEPRECATION")
    fun isMarked(ai: ApplicationInfo): Boolean =
        ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
}
