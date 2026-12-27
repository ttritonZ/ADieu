package com.gameadshield

import android.content.Context
import android.content.Intent
import android.os.SystemClock

/** Decides which apps ADieu filters ads for. These are the apps whose DNS lookups go through the VPN. */
object Protected {

    /**
     * Pure rule: every app the person ticked, plus (when auto-detect is on) every installed game that
     * the person has never seen in the picker, so newly installed games are covered automatically.
     */
    fun select(chosen: Set<String>, known: Set<String>, auto: Boolean, installedGames: Set<String>): Set<String> {
        val out = HashSet(chosen)
        if (auto) for (g in installedGames) if (g !in known) out.add(g)
        return out
    }

    private var cached: Set<String> = emptySet()
    private var cachedAt = 0L

    /** Same as [select] but reads the saved choices and asks Android which installed apps are games. Cached for 20 s. */
    @Synchronized
    fun resolve(ctx: Context, force: Boolean = false): Set<String> {
        val now = SystemClock.elapsedRealtime()
        if (!force && cachedAt != 0L && now - cachedAt < CACHE_MS) return cached
        val chosen = Prefs.games(ctx)
        val auto = Prefs.autoDetect(ctx)
        val games = if (auto) installedGames(ctx) else emptySet()
        cached = select(chosen, Prefs.known(ctx), auto, games) - ctx.packageName
        cachedAt = now
        return cached
    }

    @Synchronized
    fun invalidate() {
        cachedAt = 0L
    }

    private fun installedGames(ctx: Context): Set<String> {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val out = HashSet<String>()
        try {
            for (ri in pm.queryIntentActivities(launcher, 0)) {
                val ai = ri.activityInfo.applicationInfo
                if (Games.isMarked(ai)) out.add(ai.packageName)
            }
        } catch (_: Exception) {
        }
        return out
    }

    private const val CACHE_MS = 20_000L
}
