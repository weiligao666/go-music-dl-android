package com.gomusicdl.android

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.player.effectiveRepeatMode
import com.gomusicdl.android.player.isNearEndPlaybackError
import com.gomusicdl.android.player.progressTickerIntervalMs
import com.gomusicdl.android.player.shouldKeepForegroundOnTrackEnd
import com.gomusicdl.android.player.shouldRefreshStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryTest {

    private val remote = "https://cdn.example.com/song.m4a?token=1"

    @Test
    fun refreshesExpiredRemoteStreamOnlyOncePerPlaybackIntent() {
        assertTrue(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, true, false))
        assertFalse(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, true, true))
    }

    @Test
    fun networkAndEofIoErrorsAreRecoverable() {
        assertTrue(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, true, false))
        assertTrue(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, true, false))
        assertTrue(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, true, false))
        assertTrue(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, true, false))
    }

    @Test
    fun pausedPlaybackIsNeverResurrected() {
        assertFalse(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, false, false))
        assertFalse(isNearEndPlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 179_000L, 180_000L, false))
    }

    @Test
    fun localAndUnknownSourcesAreNotRefreshed() {
        assertFalse(shouldRefreshStream("file:///data/user/0/x/cache/a.m4a", PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, true, false))
        assertFalse(shouldRefreshStream(null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, true, false))
        // Decoder/container errors mid-track need a different source, not a token refresh.
        assertFalse(shouldRefreshStream(remote, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, true, false))
    }

    @Test
    fun nearEndTerminalErrorsAdvanceInsteadOfPausing() {
        assertTrue(isNearEndPlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 178_500L, 180_000L, true))
        assertTrue(isNearEndPlaybackError(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, 179_900L, 180_000L, true))
        assertTrue(isNearEndPlaybackError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, 179_000L, 180_000L, true))
        // Mid-song errors or very short/unknown durations must not skip ahead.
        assertFalse(isNearEndPlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 90_000L, 180_000L, true))
        assertFalse(isNearEndPlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 4_500L, 5_000L, true))
        assertFalse(isNearEndPlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 179_000L, 0L, true))
    }

    @Test
    fun effectiveRepeatModeUsesNativeLoopForSingleTrackModes() {
        assertEquals(Player.REPEAT_MODE_ONE, effectiveRepeatMode(PlayMode.SINGLE, 5))
        assertEquals(Player.REPEAT_MODE_ONE, effectiveRepeatMode(PlayMode.ORDER, 1))
        assertEquals(Player.REPEAT_MODE_ONE, effectiveRepeatMode(PlayMode.SHUFFLE, 1))
        assertEquals(Player.REPEAT_MODE_OFF, effectiveRepeatMode(PlayMode.ORDER, 2))
        assertEquals(Player.REPEAT_MODE_OFF, effectiveRepeatMode(PlayMode.SHUFFLE, 2))
        // Heart mode with 1 seed song must advance into recommendations instead of looping.
        assertEquals(Player.REPEAT_MODE_OFF, effectiveRepeatMode(PlayMode.HEART, 1))
    }

    @Test
    fun foregroundGuardStaysActiveOnlyWhenAnotherTrackWillFollow() {
        assertTrue(shouldKeepForegroundOnTrackEnd(PlayMode.ORDER, 2, 0, heartCanAdvance = false))
        assertTrue(shouldKeepForegroundOnTrackEnd(PlayMode.SINGLE, 1, 0, heartCanAdvance = false))
        assertTrue(shouldKeepForegroundOnTrackEnd(PlayMode.HEART, 3, 0, heartCanAdvance = false))
        assertTrue(shouldKeepForegroundOnTrackEnd(PlayMode.HEART, 1, 0, heartCanAdvance = true))
        assertFalse(shouldKeepForegroundOnTrackEnd(PlayMode.HEART, 1, 0, heartCanAdvance = false))
        assertFalse(shouldKeepForegroundOnTrackEnd(PlayMode.ORDER, 0, -1, heartCanAdvance = false))
    }

    @Test
    fun progressTickerDropsToLowPowerCadenceWhenScreenOffOrPaused() {
        assertEquals(60L, progressTickerIntervalMs(isPlaying = true, isHighFreqNeeded = true, isScreenInteractive = true, remainingMs = 120_000L))
        assertEquals(320L, progressTickerIntervalMs(isPlaying = true, isHighFreqNeeded = false, isScreenInteractive = true, remainingMs = 120_000L))
        assertEquals(3_000L, progressTickerIntervalMs(isPlaying = true, isHighFreqNeeded = true, isScreenInteractive = false, remainingMs = 120_000L))
        assertEquals(1_500L, progressTickerIntervalMs(isPlaying = true, isHighFreqNeeded = true, isScreenInteractive = false, remainingMs = 20_000L))
        assertEquals(1_000L, progressTickerIntervalMs(isPlaying = false, isHighFreqNeeded = true, isScreenInteractive = true, remainingMs = 20_000L))
    }
}
