package com.gameadshield

import java.util.Arrays

/**
 * A big set of domains stored as sorted 64-bit hashes instead of strings, so a list of 300,000 domains
 * takes about 2.5 MB of memory instead of 40 MB or more.
 *
 * A name matches if it, or any parent domain, is in the set ("ads.example.com" is blocked by
 * "example.com"). Hashes are computed from the end of the name, so every parent is checked in a single
 * pass without building substrings. With 64-bit hashes, the chance that a name is wrongly blocked by a
 * hash collision is below one in a billion for lists of this size.
 */
class DomainHashSet private constructor(private val hashes: LongArray) {

    val size: Int get() = hashes.size

    fun isEmpty(): Boolean = hashes.isEmpty()

    fun contains(name: String): Boolean {
        if (hashes.isEmpty()) return false
        var h = OFFSET
        var i = name.length - 1
        while (i >= 0) {
            h = (h xor name[i].code.toLong()) * PRIME
            if (i == 0 || name[i - 1] == '.') { // a whole suffix ends here: "com", "example.com", "ads.example.com"
                if (Arrays.binarySearch(hashes, mix(h)) >= 0) return true
            }
            i--
        }
        return false
    }

    /** Collects domains, then sorts them once. */
    class Builder {
        private var data = LongArray(1024)
        private var n = 0

        fun add(domain: String) {
            if (domain.isEmpty()) return
            if (n == data.size) data = data.copyOf(n * 2)
            data[n++] = hashOf(domain)
        }

        /** Adds one list line: blank lines and '#' comments are skipped, hosts-file lines are accepted. */
        fun addLine(raw: String) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return
            val last = line.substring(line.lastIndexOf(' ') + 1).lowercase().trimEnd('.')
            val domain = if (last.startsWith("*.")) last.substring(2) else last
            add(domain)
        }

        fun build(): DomainHashSet {
            val out = data.copyOf(n)
            Arrays.sort(out)
            return DomainHashSet(out)
        }
    }

    companion object {
        val EMPTY = DomainHashSet(LongArray(0))

        private const val OFFSET = -3750763034362895579L // FNV-1a 64-bit offset basis (0xcbf29ce484222325)
        private const val PRIME = 1099511628211L

        /** Hash of a whole domain, computed from its last character to its first (see [contains]). */
        fun hashOf(domain: String): Long {
            var h = OFFSET
            for (i in domain.length - 1 downTo 0) h = (h xor domain[i].code.toLong()) * PRIME
            return mix(h)
        }

        /** Final scrambling step so similar names do not give similar hashes. */
        private fun mix(x: Long): Long {
            var z = x
            z = (z xor (z ushr 30)) * -4658895280553007687L
            z = (z xor (z ushr 27)) * -7723592293110705685L
            return z xor (z ushr 31)
        }

        fun fromLines(lines: Sequence<String>): DomainHashSet {
            val b = Builder()
            for (l in lines) b.addLine(l)
            return b.build()
        }
    }
}
