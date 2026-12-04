package com.gomusicdl.android

import androidx.media3.common.Player
import com.gomusicdl.android.player.PlaybackToggleAction
import com.gomusicdl.android.player.playbackToggleAction
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerControllerPlaybackToggleTest {
    @Test fun bufferingAndSuppressedReadyPlaybackCanBePaused() {
        for (state in listOf(Player.STATE_BUFFERING, Player.STATE_READY)) {
            assertEquals(PlaybackToggleAction.PAUSE, playbackToggleAction(false, false, state, true))
            assertEquals(PlaybackToggleAction.PLAY_CONNECTED, playbackToggleAction(false, false, state, false))
        }
    }

    @Test fun toggleWhileResolvingCanCancelAnUnboundPlayRequest() {
        assertEquals(PlaybackToggleAction.PAUSE, playbackToggleAction(true, true, null, false))
        assertEquals(
            PlaybackToggleAction.PLAY_AFTER_RESOLVE,
            playbackToggleAction(true, false, Player.STATE_READY, false),
        )
    }

    @Test fun terminalOrMissingItemNeedsResolutionEvenWhenReadyFlagIsStale() {
        for (state in listOf(null, Player.STATE_IDLE, Player.STATE_ENDED)) {
            assertEquals(PlaybackToggleAction.RESOLVE, playbackToggleAction(false, false, state, true))
        }
    }
}
