package com.gomusicdl.android

import com.gomusicdl.android.player.LyricsOverlayState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsOverlayStateTest {

    @Test
    fun onlyADetachedWindowCountsAsMissing() {
        assertTrue(LyricsOverlayState.DETACHED.canRestore)
        assertFalse(LyricsOverlayState.STARTING.canRestore)
        assertFalse(LyricsOverlayState.ATTACHED.canRestore)
        // A failed attach is reported to the user instead of being retried in a loop.
        assertFalse(LyricsOverlayState.FAILED.canRestore)
    }
}
