package com.gameadshield

import android.content.Context

/**
 * A set of ad domains. A name is blocked if it, or any parent domain, is in the set,
 * so "ads.example.com" also blocks "x.y.ads.example.com" but not "example.com".
 *
 * [domains] is the built-in list shipped inside the app. [extra] supplies domains the person
 * confirmed in the log screen; it is read on every lookup, so new ticks apply immediately.
 */
class Blocklist(
    private val domains: Set<String>,
    private val extra: () -> Set<String> = { emptySet() },
) {

    val size: Int get() = domains.size

    /** Blocked by the list that ships with the app. */
    fun isBuiltInBlocked(name: String): Boolean = matches(domains, name)

    /** Blocked by the built-in list or by a domain the person confirmed. */
    fun isBlocked(name: String): Boolean = matches(domains, name) || matches(extra(), name)

    private fun matches(set: Set<String>, name: String): Boolean {
        if (set.isEmpty()) return false
        var d = name
        while (true) {
            if (d in set) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }

    companion object {
        /** Accepts one domain per line; '#' starts a comment; hosts-file lines ("0.0.0.0 domain") work too. */
        fun parse(lines: Sequence<String>, extra: () -> Set<String> = { emptySet() }): Blocklist {
            val set = HashSet<String>()
            for (raw in lines) {
                val line = raw.substringBefore('#').trim().lowercase()
                if (line.isEmpty()) continue
                val domain = line.split(Regex("\\s+")).last().trimEnd('.')
                if (domain.isNotEmpty()) set.add(domain)
            }
            return Blocklist(set, extra)
        }

        fun load(ctx: Context, extra: () -> Set<String> = { emptySet() }): Blocklist =
            ctx.assets.open("blocklist.txt").bufferedReader().use { parse(it.lineSequence(), extra) }
    }
}
