package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesNumericParts() {
        assertTrue(UpdateChecker.isNewer("1.19.10", "1.19.9"))
        assertTrue(UpdateChecker.isNewer("1.20.0", "1.19.7"))
        assertTrue(UpdateChecker.isNewer("2.0", "1.99.99"))
        assertFalse(UpdateChecker.isNewer("1.19.7", "1.19.7"))
        assertFalse(UpdateChecker.isNewer("1.19.7", "1.19.8"))
    }

    @Test
    fun acceptsTagPrefixes() {
        assertTrue(UpdateChecker.isNewer("v1.19.7", "1.19.6"))
        assertFalse(UpdateChecker.isNewer("v1.19.6", "1.19.7"))
    }

    @Test
    fun ignoresNonsense() {
        assertFalse(UpdateChecker.isNewer("", "1.19.7"))
        assertFalse(UpdateChecker.isNewer("nonsense", "1.19.7"))
    }

    @Test
    fun experimentalSuffixSortsByItsNumbers() {
        assertTrue(UpdateChecker.isNewer("2.3.5-experimental", "2.0.8"))
        assertFalse(UpdateChecker.isNewer("2.3.5-experimental", "2.3.5"))
        assertTrue(UpdateChecker.isNewer("2.3.6-experimental", "2.3.5"))
    }

    @Test
    fun picksNewestAcrossChannelsAndPrefersStableOnTie() {
        val stable = UpdateChecker.Release("2.0.8", "stable", 431, false)
        val experimental = UpdateChecker.Release("2.3.5", "experimental", 443, true)
        assertEquals(experimental, UpdateChecker.pickRelease(stable, experimental))
        assertEquals(stable, UpdateChecker.pickRelease(stable, null))
        assertEquals(experimental, UpdateChecker.pickRelease(null, experimental))
        assertNull(UpdateChecker.pickRelease(null, null))
        val sameStable = UpdateChecker.Release("2.3.5", "stable", 450, false)
        assertEquals(sameStable, UpdateChecker.pickRelease(sameStable, experimental))
    }

    @Test
    fun versionCodeBreaksTiesWhenNamesMatch() {
        val current = UpdateChecker.Release("2.3.5", "old", 443, true)
        assertTrue(
            UpdateChecker.isNewerRelease(
                UpdateChecker.Release("2.3.5", "new", 444, true),
                "2.3.5",
                443
            )
        )
        assertFalse(UpdateChecker.isNewerRelease(current, "2.3.5", 443))
        assertFalse(
            UpdateChecker.isNewerRelease(
                UpdateChecker.Release("2.0.8", "old", 431, false),
                "2.3.5",
                443
            )
        )
    }
}
