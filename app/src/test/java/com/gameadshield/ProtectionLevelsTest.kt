package com.gameadshield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionLevelsTest {

    private fun set(vararg domains: String) = DomainHashSet.fromLines(domains.asSequence())

    @Test
    fun domainAndSubdomainsMatch() {
        val s = set("ads.example.com", "tracker.net")
        assertTrue(s.contains("ads.example.com"))
        assertTrue(s.contains("x.y.ads.example.com"))
        assertTrue(s.contains("tracker.net"))
        assertTrue(s.contains("cdn.tracker.net"))
    }

    @Test
    fun parentAndLookalikeDoNotMatch() {
        val s = set("ads.example.com")
        assertFalse(s.contains("example.com"))
        assertFalse(s.contains("com"))
        assertFalse(s.contains("notads.example.com")) // a longer label is not a subdomain
        assertFalse(s.contains("ads.example.com.evil.org"))
        assertFalse(s.contains(""))
    }

    @Test
    fun emptySetMatchesNothing() {
        assertTrue(DomainHashSet.EMPTY.isEmpty())
        assertFalse(DomainHashSet.EMPTY.contains("anything.com"))
    }

    @Test
    fun linesAreParsedLikeTheBlocklistFormat() {
        val s = DomainHashSet.fromLines(sequenceOf("# comment", "", "  Ads.Example.COM  ", "0.0.0.0 hosts.style  # trailing", "*.wild.org", "dot.end.com."))
        assertEquals(4, s.size)
        assertTrue(s.contains("ads.example.com"))
        assertTrue(s.contains("hosts.style"))
        assertTrue(s.contains("sub.wild.org"))
        assertTrue(s.contains("dot.end.com"))
    }

    @Test
    fun bigSetStaysCorrect() {
        val b = DomainHashSet.Builder()
        for (i in 0 until 200_000) b.add("host$i.bulk.test")
        val s = b.build()
        assertEquals(200_000, s.size)
        assertTrue(s.contains("host0.bulk.test"))
        assertTrue(s.contains("a.host199999.bulk.test"))
        assertFalse(s.contains("host200000.bulk.test"))
        assertFalse(s.contains("bulk.test"))
    }

    @Test
    fun fallbackListWorksOnlyUntilHageziIsLoaded() {
        val list = Blocklist.parse(sequenceOf("own.com"), fallbackLines = sequenceOf("old-covered.com"))
        assertTrue(list.isBlocked("own.com"))
        assertTrue(list.isBlocked("old-covered.com")) // no download yet: fallback protects
        list.setLists(set("hagezi.com"))
        assertTrue(list.isBlocked("own.com")) // your own list stays on at every level
        assertTrue(list.isBlocked("x.hagezi.com"))
        assertFalse(list.isBlocked("old-covered.com")) // HaGeZi is loaded now, the fallback is retired
    }

    @Test
    fun ticksFromTheLogStayActiveWithLists() {
        var confirmed = emptySet<String>()
        val list = Blocklist(setOf("own.com"), { confirmed })
        list.setLists(set("hagezi.com"))
        assertFalse(list.isBlocked("ticked.com"))
        confirmed = setOf("ticked.com")
        assertTrue(list.isBlocked("ticked.com"))
        assertTrue(list.isBuiltInBlocked("hagezi.com"))
        assertFalse(list.isBuiltInBlocked("ticked.com")) // log-only names are still shown in the log
    }

    @Test
    fun levelSettingsPickTheRightLists() {
        assertEquals(listOf(HageziList.PRO, HageziList.POPUP, HageziList.FAKE, HageziList.NSFW), Level.listsFor(Level.PRO, true, true))
        assertEquals(listOf(HageziList.LIGHT), Level.listsFor(Level.LIGHT, false, false))
        assertEquals(listOf(HageziList.NORMAL, HageziList.NSFW), Level.listsFor(Level.NORMAL, false, true))
        assertEquals(5, Level.entries.size)
        assertEquals(Level.PRO, Level.fromId(null))
        assertEquals(Level.PRO_PLUS, Level.fromId("proplus"))
        assertEquals(Level.PRO, Level.fromId("nonsense"))
    }

    @Test
    fun downloadAddressesAreHttpsAndPointAtTheDomainsFiles() {
        for (l in HageziList.entries) for (u in l.urls()) {
            assertTrue(u.startsWith("https://"))
            assertTrue(u.endsWith("/wildcard/${l.id}-onlydomains.txt"))
        }
    }

    @Test
    fun appExceptionsLetOnlyTheNamedAppThrough() {
        val b = Blocklist.parse(sequenceOf("x.com  @com.twitter.android @com.twitter.lite # note", "ads.example.com", "0.0.0.0 old.example.net"))
        assertTrue(b.isBlocked("x.com"))
        assertTrue(b.isBlocked("api.x.com"))
        assertTrue(b.isBlocked("ads.example.com"))
        assertTrue(b.isBlocked("old.example.net"))
        assertTrue(b.hasExemption("api.x.com"))
        assertTrue(b.isExemptFor("api.x.com", listOf("com.twitter.android")))
        assertTrue(b.isExemptFor("x.com", listOf("com.other", "com.twitter.lite")))
        assertFalse(b.isExemptFor("x.com", listOf("com.other.game")))
        assertFalse(b.isExemptFor("x.com", emptyList()))
        assertFalse(b.hasExemption("ads.example.com"))
        assertFalse(b.isExemptFor("notx.com", listOf("com.twitter.android")))
    }

    @Test
    fun packageNamesKeepTheirCase() {
        val b = Blocklist.parse(sequenceOf("Www.GoFundMe.com @com.GoFundMe.GoFundMe"))
        assertTrue(b.isBlocked("www.gofundme.com"))
        assertTrue(b.isExemptFor("www.gofundme.com", listOf("com.GoFundMe.GoFundMe")))
    }
}
