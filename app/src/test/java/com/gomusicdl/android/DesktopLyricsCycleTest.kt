package com.gomusicdl.android

import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.gomusicdl.android.player.DesktopLyricsCycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLyricsCycleTest {

    @Test
    fun cyclesShowLockUnlockHideRepeatedly() {
        var settings = AppSettings()
        assertEquals(DesktopLyricsCardStep.HIDDEN, settings.desktopLyricsCardStep)

        repeat(3) {
            // 1. Show lyrics (unlocked)
            settings = DesktopLyricsCycle.normalize(settings, DesktopLyricsCycle.applyCardTap(settings))
            assertEquals(DesktopLyricsCardStep.SHOWN, settings.desktopLyricsCardStep)
            assertTrue(settings.desktopLyricsEnabled)
            assertFalse(settings.desktopLyricsLocked)

            // 2. Lock lyrics
            settings = DesktopLyricsCycle.normalize(settings, DesktopLyricsCycle.applyCardTap(settings))
            assertEquals(DesktopLyricsCardStep.LOCKED, settings.desktopLyricsCardStep)
            assertTrue(settings.desktopLyricsEnabled)
            assertTrue(settings.desktopLyricsLocked)

            // 3. Unlock lyrics (still showing)
            settings = DesktopLyricsCycle.normalize(settings, DesktopLyricsCycle.applyCardTap(settings))
            assertEquals(DesktopLyricsCardStep.UNLOCKED, settings.desktopLyricsCardStep)
            assertTrue(settings.desktopLyricsEnabled)
            assertFalse(settings.desktopLyricsLocked)

            // 4. Hide lyrics
            settings = DesktopLyricsCycle.normalize(settings, DesktopLyricsCycle.applyCardTap(settings))
            assertEquals(DesktopLyricsCardStep.HIDDEN, settings.desktopLyricsCardStep)
            assertFalse(settings.desktopLyricsEnabled)
            assertFalse(settings.desktopLyricsLocked)
        }
    }

    @Test
    fun missingWindowIsShownAsOffAndNextTapIsShowRegardlessOfSavedStep() {
        DesktopLyricsCardStep.entries.forEach { saved ->
            val detached = DesktopLyricsCycle.visibleStep(saved, windowAttached = false)
            assertEquals(DesktopLyricsCardStep.HIDDEN, detached)
            val reopened = DesktopLyricsCycle.withStep(
                DesktopLyricsCycle.withStep(AppSettings(), saved),
                DesktopLyricsCycle.nextStep(detached),
            )
            assertEquals(DesktopLyricsCardStep.SHOWN, reopened.desktopLyricsCardStep)
            assertFalse(reopened.desktopLyricsLocked)
            assertFalse(reopened.desktopLyricsCloseOnNextTap)
            assertEquals(DesktopLyricsCardStep.LOCKED, DesktopLyricsCycle.nextStep(reopened.desktopLyricsCardStep))
            assertEquals(saved, DesktopLyricsCycle.visibleStep(saved, windowAttached = true))
        }
    }

    @Test
    fun externalChangesStayConsistentWithCycle() {
        val initial = AppSettings()

        // Enabled via Settings -> SHOWN -> next card tap locks
        val enabledInSettings = DesktopLyricsCycle.normalize(initial, initial.copy(desktopLyricsEnabled = true))
        assertEquals(DesktopLyricsCardStep.SHOWN, enabledInSettings.desktopLyricsCardStep)

        // Locked via overlay toolbar -> LOCKED -> next card tap unlocks -> next hides
        val lockedOnOverlay = DesktopLyricsCycle.normalize(enabledInSettings, enabledInSettings.copy(desktopLyricsLocked = true))
        assertEquals(DesktopLyricsCardStep.LOCKED, lockedOnOverlay.desktopLyricsCardStep)

        val unlockedViaSettings = DesktopLyricsCycle.normalize(lockedOnOverlay, lockedOnOverlay.copy(desktopLyricsLocked = false))
        assertEquals(DesktopLyricsCardStep.UNLOCKED, unlockedViaSettings.desktopLyricsCardStep)

        // Appearance edit while UNLOCKED keeps UNLOCKED step
        val resized = DesktopLyricsCycle.normalize(unlockedViaSettings, unlockedViaSettings.copy(desktopLyricsFontSizeSp = 24))
        assertEquals(DesktopLyricsCardStep.UNLOCKED, resized.desktopLyricsCardStep)

        // Closing via overlay X resets cleanly to HIDDEN
        val closed = DesktopLyricsCycle.normalize(resized, resized.copy(desktopLyricsEnabled = false))
        assertEquals(DesktopLyricsCardStep.HIDDEN, closed.desktopLyricsCardStep)
        assertFalse(closed.desktopLyricsCloseOnNextTap)
    }
}
