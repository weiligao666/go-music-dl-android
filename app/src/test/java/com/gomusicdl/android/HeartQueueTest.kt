package com.gomusicdl.android

import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.HeartQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartQueueTest {
    private fun song(id: String) = Song(id = id, name = id, artist = "Test", source = "netease")

    @Test fun replacesUnplayedQueueOnlyAfterMatchingTracksArrive() {
        val played = song("played")
        val current = song("current")
        val planned = song("planned")
        val manual = song("manual")
        val suggested = song("suggested")
        val original = listOf(played, current, planned)
        val withManual = listOf(played, current, manual, planned)
        val session = HeartQueue(original, 1, PlayMode.ORDER)
        session.preferredNext += manual.uniqueKey
        assertSame(withManual, session.enqueueAfterCurrent(withManual, 1, emptyList()))
        assertFalse(session.appliedRecommendations)
        assertEquals(listOf(played, current, manual, suggested), session.enqueueAfterCurrent(withManual, 1, listOf(suggested, suggested, current)))
        assertTrue(session.appliedRecommendations)
        assertEquals(setOf(suggested.uniqueKey), session.recommendations)
        assertEquals(original to 1, session.restore(current))
    }

    @Test fun refillAppendsAndRestoresNextTrackWhenLeavingMidRecommendation() {
        val current = song("current")
        val next = song("next")
        val a = song("a")
        val b = song("b")
        val c = song("c")
        val session = HeartQueue(listOf(current, next), 0, PlayMode.SHUFFLE)
        val first = session.enqueueAfterCurrent(listOf(current, next), 0, listOf(a, b))
        assertEquals(listOf(current, a, b, c), session.enqueueAfterCurrent(first, 1, listOf(b, c)))
        assertEquals(listOf(current, a, next) to 1, session.restore(a))
        assertEquals(listOf(current, next) to 1, session.restore(next))
    }
}
