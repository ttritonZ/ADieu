package com.gameadshield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedTest {

    @Test
    fun choosingAppsProtectsExactlyThose() {
        val out = Protected.select(setOf("a", "b"), known = setOf("a", "b", "c"), auto = true, installedGames = setOf("c"))
        assertEquals(setOf("a", "b"), out) // "c" was seen in the picker and left unticked
    }

    @Test
    fun newGamesAreAddedWhenAutoDetectIsOn() {
        val out = Protected.select(setOf("a"), known = setOf("a"), auto = true, installedGames = setOf("a", "new"))
        assertEquals(setOf("a", "new"), out)
    }

    @Test
    fun autoDetectOffMeansOnlyChosenApps() {
        val out = Protected.select(setOf("a"), known = emptySet(), auto = false, installedGames = setOf("new"))
        assertEquals(setOf("a"), out)
    }

    @Test
    fun nothingChosenAndNoGamesIsEmpty() {
        assertTrue(Protected.select(emptySet(), emptySet(), true, emptySet()).isEmpty())
    }
}
