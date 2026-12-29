package com.gameadshield

import android.content.Context

/**
 * A set of ad domains. A name is blocked if it, or any parent domain, is in the set,
 * so "ads.example.com" also blocks "x.y.ads.example.com" but not "example.com".
 *
 * [domains] is your own list shipped inside the app, active at every protection level. [extra] supplies
 * domains the person confirmed in the log screen; it is read on every lookup, so new ticks apply
 * immediately. [fallback] is used only until the HaGeZi lists have been downloaded.
 */
class Blocklist(
    private val domains: Set<String>,
    private val extra: () -> Set<String> = { emptySet() },
    private val fallback: Set<String> = emptySet(),
    /** App-specific exceptions: domain -> packages that may still reach it (and its subdomains). */
    private val exempt: Map<String, Set<String>> = emptyMap(),
) {
    /** The downloaded HaGeZi lists (the chosen level, plus pop-up and fake-site lists). Swapped in when loaded. */
    @Volatile
    private var lists: DomainHashSet = DomainHashSet.EMPTY

    fun setLists(set: DomainHashSet) {
        lists = set
    }

    val size: Int get() = domains.size

    /** Number of domains in the downloaded lists (0 until the first download finishes). */
    val downloadedSize: Int get() = lists.size

    /**
     * Blocked without the person's own log choices: your own list (always on), the downloaded HaGeZi lists,
     * and, only while no HaGeZi list has been downloaded yet, the fallback copy of the domains that
     * HaGeZi's lowest level normally covers.
     */
    fun isBuiltInBlocked(name: String): Boolean {
        if (matches(domains, name)) return true
        val l = lists
        if (l.contains(name)) return true
        return l.isEmpty() && matches(fallback, name)
    }

    /** True if this app-exception list has an entry for [name] (or a parent domain); cheap, so the owner lookup can wait. */
    fun hasExemption(name: String): Boolean = exempt.isNotEmpty() && exemptPackages(name) != null

    /**
     * True if [name] is on the app-exception list for one of [packages]: that app needs the domain to work,
     * so it is let through for that app only. Every other app is still blocked.
     */
    fun isExemptFor(name: String, packages: Collection<String>): Boolean {
        val allowed = exemptPackages(name) ?: return false
        return packages.any { it in allowed }
    }

    private fun exemptPackages(name: String): Set<String>? {
        var d = name
        var found: MutableSet<String>? = null
        while (true) {
            val e = exempt[d]
            if (e != null) (found ?: HashSet<String>().also { found = it }).addAll(e)
            val dot = d.indexOf('.')
            if (dot < 0) return found
            d = d.substring(dot + 1)
        }
    }

    /** Blocked by any of the above or by a domain the person confirmed in the log. */
    fun isBlocked(name: String): Boolean = isBuiltInBlocked(name) || matches(extra(), name)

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
        /**
         * Accepts one domain per line; '#' starts a comment; hosts-file lines ("0.0.0.0 domain") work too.
         * Words starting with '@' name apps that need the domain: "x.com @com.twitter.android" blocks x.com
         * for every protected app except Twitter/X.
         */
        fun parse(
            lines: Sequence<String>,
            extra: () -> Set<String> = { emptySet() },
            fallbackLines: Sequence<String> = emptySequence(),
        ): Blocklist {
            val exempt = HashMap<String, MutableSet<String>>()
            return Blocklist(parseSet(lines, exempt), extra, parseSet(fallbackLines, exempt), exempt)
        }

        private fun parseSet(lines: Sequence<String>, exempt: MutableMap<String, MutableSet<String>>): Set<String> {
            val set = HashSet<String>()
            for (raw in lines) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val words = line.split(Regex("\\s+"))
                val domain = words.lastOrNull { !it.startsWith("@") }?.trimEnd('.')?.lowercase() ?: continue
                if (domain.isEmpty()) continue
                set.add(domain)
                for (w in words) {
                    if (w.length > 1 && w.startsWith("@")) exempt.getOrPut(domain) { HashSet() }.add(w.substring(1))
                }
            }
            return set
        }

        /** Your own list (assets/blocklist.txt) plus the fallback copy (assets/blocklist-fallback.txt). */
        fun load(ctx: Context, extra: () -> Set<String> = { emptySet() }): Blocklist {
            val own = ctx.assets.open("blocklist.txt").bufferedReader().use { it.readLines() }
            val fallback = try {
                ctx.assets.open("blocklist-fallback.txt").bufferedReader().use { it.readLines() }
            } catch (_: java.io.IOException) {
                emptyList()
            }
            return parse(own.asSequence(), extra, fallback.asSequence())
        }
    }
}
