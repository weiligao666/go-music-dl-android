package com.gomusicdl.android

import androidx.media3.common.Player
import com.gomusicdl.android.player.SessionStatePlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class SessionStatePlayerTest {
    private var state = Player.STATE_BUFFERING
    private var loading = true
    private val delegate = Proxy.newProxyInstance(
        Player::class.java.classLoader, arrayOf(Player::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getPlaybackState" -> state
            "isLoading" -> loading
            "clearMediaItems" -> { state = Player.STATE_ENDED; null }
            "stop" -> { state = Player.STATE_IDLE; null }
            else -> error("Unexpected player call: ${method.name}")
        }
    } as Player

    @Test fun clearingLastItemBeforeLoaderStopsCannotProduceAnInvalidSnapshot() {
        val session = SessionStatePlayer(delegate)
        repeat(100) {
            state = Player.STATE_BUFFERING
            assertTrue(session.isLoading)
            session.clearMediaItems()
            assertEquals(Player.STATE_ENDED, session.playbackState)
            assertTrue(delegate.isLoading)
            assertFalse(session.isLoading)
            session.stop()
            assertEquals(Player.STATE_IDLE, session.playbackState)
            assertFalse(session.isLoading)
        }
    }

    @Test fun onlyTerminalStatesMaskLoadingAndNoStateIsLatched() {
        val session = SessionStatePlayer(delegate)
        for (s in listOf(Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED, Player.STATE_BUFFERING)) {
            state = s
            for (flag in listOf(false, true)) {
                loading = flag
                assertEquals(s, session.playbackState)
                assertEquals(flag && (s == Player.STATE_BUFFERING || s == Player.STATE_READY), session.isLoading)
            }
        }
    }
}
