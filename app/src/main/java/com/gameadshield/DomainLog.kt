package com.gameadshield

/**
 * Table of domains that games looked up while the shield was active, each tagged
 * "checked" (confirmed to be an ad source, blocked from now on) or "unchecked" (not tested yet).
 *
 * Pure Kotlin with no Android dependencies, so it can be unit-tested on the JVM.
 * All methods are thread-safe: the DNS thread records lookups while the screen reads them.
 */
class DomainLog(private val maxUnchecked: Int = 2000) {

    data class Entry(
        val domain: String,
        val checked: Boolean,
        val count: Int,
        val lastSeen: Long,
        /** Package name of the game that was on screen at the time, or "" if unknown. */
        val game: String,
    )

    private val map = HashMap<String, Entry>()
    private var dirty = false

    /** Checked domains. Replaced (never modified) so the DNS thread can read it without locking. */
    @Volatile
    var confirmed: Set<String> = emptySet()
        private set

    /** Notes one lookup of [domain]. Lookups already covered by a checked domain only bump its counter. */
    @Synchronized
    fun record(domain: String, game: String?, now: Long) {
        if (!isLoggable(domain)) return

        // Covered by a confirmed domain (itself or a parent)? Count it there, don't clutter the list.
        var d = domain
        while (true) {
            val e = map[d]
            if (e != null && e.checked) {
                map[d] = e.copy(count = e.count + 1, lastSeen = now, game = game ?: e.game)
                dirty = true
                return
            }
            val dot = d.indexOf('.')
            if (dot < 0) break
            d = d.substring(dot + 1)
        }

        val existing = map[domain]
        if (existing == null) {
            map[domain] = Entry(domain, false, 1, now, game ?: "")
            trimUnchecked()
        } else {
            map[domain] = existing.copy(count = existing.count + 1, lastSeen = now, game = game ?: existing.game)
        }
        dirty = true
    }

    /**
     * Ticks or unticks a domain. Ticking also drops unchecked subdomains of it from the list,
     * since the checked domain now covers them.
     */
    @Synchronized
    fun setChecked(domain: String, checked: Boolean) {
        val e = map[domain] ?: return
        if (e.checked == checked) return
        map[domain] = e.copy(checked = checked)
        if (checked) {
            val suffix = ".$domain"
            map.values.removeAll { !it.checked && it.domain.endsWith(suffix) }
        }
        rebuildConfirmed()
        dirty = true
    }

    /** Entries sorted by most recent first. [checked] = true/false filters, null returns all. */
    @Synchronized
    fun entries(checked: Boolean?): List<Entry> =
        map.values.filter { checked == null || it.checked == checked }.sortedByDescending { it.lastSeen }

    @Synchronized
    fun countChecked(): Int = confirmed.size

    @Synchronized
    fun countUnchecked(): Int = map.size - confirmed.size

    @Synchronized
    fun clearUnchecked() {
        if (map.values.removeAll { !it.checked }) dirty = true
    }

    enum class ExportKind { CHECKED, UNCHECKED, BOTH }

    /**
     * The log as plain text: one domain per line, sorted, with '#' comment headers.
     * CHECKED output is ready to paste into blocklist.txt; UNCHECKED output is a review list.
     */
    @Synchronized
    fun exportText(dateLabel: String, kind: ExportKind = ExportKind.CHECKED): String {
        val checked = confirmed.sorted()
        val unchecked = map.values.filter { !it.checked }.map { it.domain }.sorted()
        val sb = StringBuilder()
        when (kind) {
            ExportKind.CHECKED -> {
                sb.append("# Confirmed (checked) ad domains exported from ADieu on ").append(dateLabel).append('\n')
                sb.append("# Paste these lines into app/src/main/assets/blocklist.txt\n")
                checked.forEach { sb.append(it).append('\n') }
            }
            ExportKind.UNCHECKED -> {
                sb.append("# Unchecked (not tested yet) domains exported from ADieu on ").append(dateLabel).append('\n')
                sb.append("# Review before use. Do NOT paste these into blocklist.txt unless you have confirmed each one serves ads.\n")
                unchecked.forEach { sb.append(it).append('\n') }
            }
            ExportKind.BOTH -> {
                sb.append("# ADieu domain log exported on ").append(dateLabel).append("\n\n")
                sb.append("# === CHECKED: confirmed ad domains (safe to paste into blocklist.txt) ===\n")
                checked.forEach { sb.append(it).append('\n') }
                sb.append("\n# === UNCHECKED: not tested yet (review first, do NOT paste blindly) ===\n")
                unchecked.forEach { sb.append(it).append('\n') }
            }
        }
        return sb.toString()
    }

    // ---- persistence ----------------------------------------------------------------------

    /** Returns true (and resets the flag) if something changed since the last call. */
    @Synchronized
    fun takeDirty(): Boolean {
        val d = dirty
        dirty = false
        return d
    }

    @Synchronized
    fun markDirty() {
        dirty = true
    }

    @Synchronized
    fun isDirty(): Boolean = dirty

    @Synchronized
    fun serialize(): String {
        val sb = StringBuilder()
        for (e in map.values) {
            sb.append(e.domain).append('\t')
                .append(if (e.checked) '1' else '0').append('\t')
                .append(e.count).append('\t')
                .append(e.lastSeen).append('\t')
                .append(e.game).append('\n')
        }
        return sb.toString()
    }

    /** Replaces the table with [text] as written by [serialize]. Bad lines are skipped. */
    @Synchronized
    fun load(text: String) {
        map.clear()
        for (line in text.lineSequence()) {
            val p = line.split('\t')
            if (p.size < 4) continue
            val domain = p[0]
            if (!isLoggable(domain)) continue
            val count = p[2].toIntOrNull() ?: continue
            val last = p[3].toLongOrNull() ?: continue
            map[domain] = Entry(domain, p[1] == "1", count, last, if (p.size > 4) p[4] else "")
        }
        rebuildConfirmed()
        dirty = false
    }

    // ---- internals ------------------------------------------------------------------------

    private fun rebuildConfirmed() {
        confirmed = map.values.filter { it.checked }.map { it.domain }.toHashSet()
    }

    /** Drops the least recently seen unchecked entries once there are more than [maxUnchecked]. */
    private fun trimUnchecked() {
        var unchecked = map.size - confirmed.size
        while (unchecked > maxUnchecked) {
            val oldest = map.values.filter { !it.checked }.minByOrNull { it.lastSeen } ?: return
            map.remove(oldest.domain)
            unchecked--
        }
    }

    companion object {
        private val VALID = Regex("^[a-z0-9_-]+(\\.[a-z0-9_-]+)+$")

        /** Real hostnames only: no IPs, reverse lookups, local names or garbage. */
        fun isLoggable(d: String): Boolean {
            if (d.length > 253 || !VALID.matches(d)) return false
            if (d.endsWith(".arpa") || d.endsWith(".local") || d.endsWith(".lan")) return false
            return !d.substringAfterLast('.').all { it.isDigit() } // a numeric last label means an IP address
        }
    }
}
