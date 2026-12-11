package com.sfl.browser.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeveloperAccessTest {
    @Test
    fun availableForDebugBuildOrExplicitUnlock() {
        assertFalse(DeveloperAccess.allowed(debugBuild = false, developerMode = false))
        assertTrue(DeveloperAccess.allowed(debugBuild = true, developerMode = false))
        assertTrue(DeveloperAccess.allowed(debugBuild = false, developerMode = true))
        assertTrue(DeveloperAccess.allowed(debugBuild = true, developerMode = true))
    }

    @Test
    fun onlyTheTenthTapCompletesTheSequence() {
        val counter = DeveloperUnlockCounter()
        repeat(9) { assertFalse(counter.tap()) }
        assertTrue(counter.tap())
    }

    @Test
    fun tapCountSurvivesRecreation() {
        val original = DeveloperUnlockCounter()
        repeat(7) { assertFalse(original.tap()) }
        val restored = DeveloperUnlockCounter(original.taps)
        repeat(2) { assertFalse(restored.tap()) }
        assertTrue(restored.tap())
    }
}
