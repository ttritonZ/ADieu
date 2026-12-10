package com.gameadshield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainLogTest {

    @Test
    fun countsRepeatLookupsAndRemembersGame() {
        val log = DomainLog()
        log.record("ads.example.com", "com.game.one", 100L)
        log.record("ads.example.com", null, 200L)
        val e = log.entries(false).single()
        assertEquals("ads.example.com", e.domain)
        assertEquals(2, e.count)
        assertEquals(200L, e.lastSeen)
        assertEquals("com.game.one", e.game) // an unknown game never erases a known one
        assertFalse(e.checked)
    }

    @Test
    fun skipsNamesThatAreNotRealHostnames() {
        val log = DomainLog()
        for (bad in listOf("localhost", "4.3.2.1.in-addr.arpa", "192.168.1.1", "bad name.com", "printer.local", "", "a..b.com")) {
            log.record(bad, null, 1L)
        }
        assertEquals(0, log.entries(null).size)
        assertTrue(DomainLog.isLoggable("cdn-1.some_ad.example.co.uk"))
    }

    @Test
    fun checkingConfirmsDomainAndCoversSubdomains() {
        val log = DomainLog()
        log.record("ads.foo.com", "g", 1L)
        log.record("x.ads.foo.com", "g", 2L)
        log.record("api.foo.com", "g", 3L)
        log.setChecked("ads.foo.com", true)

        assertEquals(setOf("ads.foo.com"), log.confirmed)
        // The unchecked subdomain is now covered, so it leaves the unchecked list.
        assertEquals(listOf("api.foo.com"), log.entries(false).map { it.domain })

        // New lookups under a checked domain only bump its counter.
        log.record("y.ads.foo.com", "g", 4L)
        assertEquals(listOf("api.foo.com"), log.entries(false).map { it.domain })
        assertEquals(2, log.entries(true).single().count)
        assertEquals(1, log.countChecked())
        assertEquals(1, log.countUnchecked())
    }

    @Test
    fun uncheckingStopsBlocking() {
        val log = DomainLog()
        log.record("ads.foo.com", null, 1L)
        log.setChecked("ads.foo.com", true)
        log.setChecked("ads.foo.com", false)
        assertTrue(log.confirmed.isEmpty())
        assertEquals(1, log.countUnchecked())
    }

    @Test
    fun savesAndLoadsEverythingIncludingTags() {
        val log = DomainLog()
        log.record("ads.foo.com", "com.game.one", 10L)
        log.record("tracker.bar.net", "com.game.two", 20L)
        log.record("tracker.bar.net", "com.game.two", 30L)
        log.setChecked("tracker.bar.net", true)

        val copy = DomainLog()
        copy.load(log.serialize())
        assertEquals(log.entries(null), copy.entries(null))
        assertEquals(setOf("tracker.bar.net"), copy.confirmed)
        assertFalse(copy.isDirty())
    }

    @Test
    fun loadSkipsDamagedLines() {
        val log = DomainLog()
        log.load("good.example.com\t1\t3\t99\tcom.g\nnonsense\nbad.example.com\tx\tnotnumber\t5\n\n")
        assertEquals(listOf("good.example.com"), log.entries(null).map { it.domain })
        assertEquals(setOf("good.example.com"), log.confirmed)
    }

    @Test
    fun dirtyFlagTracksChanges() {
        val log = DomainLog()
        assertFalse(log.takeDirty())
        log.record("ads.foo.com", null, 1L)
        assertTrue(log.takeDirty())
        assertFalse(log.takeDirty())
    }

    @Test
    fun dropsOldestUncheckedButNeverCheckedOnes() {
        val log = DomainLog(maxUnchecked = 3)
        log.record("keep.example.com", null, 1L)
        log.setChecked("keep.example.com", true)
        for (i in 1..5) log.record("d$i.example.net", null, (10 + i).toLong())
        assertEquals(3, log.countUnchecked())
        assertEquals(listOf("d5.example.net", "d4.example.net", "d3.example.net"), log.entries(false).map { it.domain })
        assertEquals(setOf("keep.example.com"), log.confirmed)
    }

    @Test
    fun clearUncheckedKeepsChecked() {
        val log = DomainLog()
        log.record("a.example.com", null, 1L)
        log.record("b.example.com", null, 2L)
        log.setChecked("a.example.com", true)
        log.clearUnchecked()
        assertEquals(listOf("a.example.com"), log.entries(null).map { it.domain })
    }

    @Test
    fun exportListsOnlyCheckedDomainsSorted() {
        val log = DomainLog()
        log.record("zeta.example.com", null, 1L)
        log.record("alpha.example.com", null, 2L)
        log.record("unchecked.example.com", null, 3L)
        log.setChecked("zeta.example.com", true)
        log.setChecked("alpha.example.com", true)
        val lines = log.exportText("2026-11-24").lines().filter { it.isNotBlank() }
        assertEquals(
            listOf(
                "# Confirmed (checked) ad domains exported from ADieu on 2026-11-24",
                "# Paste these lines into app/src/main/assets/blocklist.txt",
                "alpha.example.com",
                "zeta.example.com",
            ),
            lines,
        )
        // The export is valid blocklist.txt input.
        val parsed = Blocklist.parse(lines.asSequence())
        assertTrue(parsed.isBlocked("alpha.example.com"))
        assertFalse(parsed.isBlocked("unchecked.example.com"))
    }

    @Test
    fun exportsUncheckedAndBothLists() {
        val log = DomainLog()
        log.record("zeta.example.com", null, 1L)
        log.record("beta.example.net", null, 2L)
        log.record("alpha.example.org", null, 3L)
        log.setChecked("alpha.example.org", true)

        val unchecked = log.exportText("2026-12-10", DomainLog.ExportKind.UNCHECKED)
        assertEquals(
            listOf("beta.example.net", "zeta.example.com"),
            unchecked.lines().filter { it.isNotBlank() && !it.startsWith("#") },
        )
        assertTrue(unchecked.contains("Do NOT paste"))

        val both = log.exportText("2026-12-10", DomainLog.ExportKind.BOTH)
        assertEquals(
            listOf("alpha.example.org", "beta.example.net", "zeta.example.com"),
            both.lines().filter { it.isNotBlank() && !it.startsWith("#") },
        )
    }

    @Test
    fun blocklistAppliesConfirmedDomainsLiveWithoutTouchingBuiltInCheck() {
        var extra = emptySet<String>()
        val list = Blocklist(setOf("builtin.com"), { extra })
        assertFalse(list.isBlocked("ads.foo.com"))

        extra = setOf("ads.foo.com") // the person ticks a domain
        assertTrue(list.isBlocked("ads.foo.com"))
        assertTrue(list.isBlocked("x.ads.foo.com"))
        assertFalse(list.isBuiltInBlocked("ads.foo.com"))

        assertTrue(list.isBlocked("sub.builtin.com"))
        assertTrue(list.isBuiltInBlocked("sub.builtin.com"))
        assertFalse(list.isBlocked("foo.com"))
    }
}
