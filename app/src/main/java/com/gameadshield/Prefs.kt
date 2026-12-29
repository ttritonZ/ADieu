package com.gameadshield

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("shield", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("enabled", v).apply()

    /** Apps the person ticked as games in the picker. */
    fun games(c: Context): Set<String> = HashSet(sp(c).getStringSet("games", emptySet()) ?: emptySet())

    /** Every app that was listed in the picker when the selection was last saved. */
    fun known(c: Context): Set<String> = HashSet(sp(c).getStringSet("known", emptySet()) ?: emptySet())

    fun hasSelection(c: Context): Boolean = sp(c).contains("known")

    fun saveSelection(c: Context, games: Set<String>, known: Set<String>) {
        sp(c).edit().putStringSet("games", games).putStringSet("known", known).apply()
    }

    /** Also treat apps that Android itself marks as games as games (unless unticked in the picker). */
    fun autoDetect(c: Context): Boolean = sp(c).getBoolean("auto", true)
    fun setAutoDetect(c: Context, v: Boolean) = sp(c).edit().putBoolean("auto", v).apply()

    fun bubbleRight(c: Context): Boolean = sp(c).getBoolean("bubbleRight", true)
    fun bubbleYFraction(c: Context): Float = sp(c).getFloat("bubbleY", 0.35f)
    fun saveBubble(c: Context, right: Boolean, yFraction: Float) {
        sp(c).edit().putBoolean("bubbleRight", right).putFloat("bubbleY", yFraction).apply()
    }

    /** Remove the floating head while the app in front is full screen (video). On by default. */
    fun hideInFullscreen(c: Context): Boolean = sp(c).getBoolean("hideFullscreen", true)
    fun setHideInFullscreen(c: Context, v: Boolean) = sp(c).edit().putBoolean("hideFullscreen", v).apply()

    /** Whether the notification permission prompt has been shown before (see MainActivity.askNotifications). */
    fun askedNotifications(c: Context): Boolean = sp(c).getBoolean("askedNotifications", false)
    fun setAskedNotifications(c: Context, v: Boolean) = sp(c).edit().putBoolean("askedNotifications", v).apply()

    /** The first-run tutorial has been seen (or skipped). */
    fun onboarded(c: Context): Boolean = sp(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context, v: Boolean) = sp(c).edit().putBoolean("onboarded", v).apply()

    /** Last known answer to "has the person approved ADieu's VPN?" (see Perms.vpn). */
    fun vpnConsented(c: Context): Boolean = sp(c).getBoolean("vpnConsented", false)
    fun setVpnConsented(c: Context, v: Boolean) = sp(c).edit().putBoolean("vpnConsented", v).apply()

    /** The chosen protection level (see [Level]). Pro unless the person picks another. */
    fun level(c: Context): Level = Level.fromId(sp(c).getString("level", null))
    fun setLevel(c: Context, v: Level) = sp(c).edit().putString("level", v.id).apply()

    /** Also use HaGeZi's pop-up ad and fake-site lists. On by default. */
    fun popupFake(c: Context): Boolean = sp(c).getBoolean("popupFake", true)
    fun setPopupFake(c: Context, v: Boolean) = sp(c).edit().putBoolean("popupFake", v).apply()

    /** Also block adult (NSFW) sites with HaGeZi's NSFW list. On by default. */
    fun nsfw(c: Context): Boolean = sp(c).getBoolean("nsfw", true)
    fun setNsfw(c: Context, v: Boolean) = sp(c).edit().putBoolean("nsfw", v).apply()

    /** When the HaGeZi lists were last downloaded completely (epoch milliseconds, 0 = never) and how many domains they hold. */
    fun listsUpdatedAt(c: Context): Long = sp(c).getLong("listsAt", 0L)
    fun listsCount(c: Context): Int = sp(c).getInt("listsCount", 0)
    fun setListsUpdated(c: Context, at: Long, count: Int) = sp(c).edit().putLong("listsAt", at).putInt("listsCount", count).apply()
}
