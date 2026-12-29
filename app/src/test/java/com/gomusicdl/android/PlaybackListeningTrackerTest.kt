package com.gomusicdl.android

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.PlatformListenEvent
import com.gomusicdl.android.engine.PlatformListenWriter
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackListeningTracker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlaybackListeningTrackerTest {
    private val events = mutableListOf<PlatformListenEvent>()
    private val provider = object : MusicProvider {
        override val source = MusicSource.KUWO
        var accept = true
        override fun authorizedListenWriter() = PlatformListenWriter { event ->
            events += event
            if (accept) event.eventId else "different-event"
        }
    }
    private val agg = MusicAggregator(SourceCircuitBreaker(), mapOf(provider.source to provider))
    private val queue = mutableListOf<PlaybackListeningTracker.Submission>()
    private val tracker = PlaybackListeningTracker(agg) { queue.add(it) }
    private val actual = Song("987", "示例", "歌手", source = "kuwo")

    @Test fun onlyRealPlayingTimeIsAttributedToTheResolvedRecording() = runBlocking {
        agg.updateCookie("kuwo", "account")
        tracker.bind(actual, offline = false, preview = false)
        tracker.tick(false, 100, "qq")
        tracker.tick(true, 2000, "qq")
        assertEquals("kuwo" to 1L, tracker.tick(true, 3100, "qq"))
        tracker.tick(false, 3300, "qq")
        tracker.tick(false, 9000, "qq")
        assertEquals(1, queue.size)
        assertTrue(queue.first().send(agg))
        assertEquals(1300L, events.single().elapsedMs)
        assertEquals("987", events.single().songId)
        assertEquals(MusicSource.KUWO, events.single().source)
        tracker.tick(true, 10000, "qq")
        tracker.tick(false, 10800, "qq")
        assertEquals(800L, queue.last().event.elapsedMs)
        assertNotEquals(queue.first().event.eventId, queue.last().event.eventId)
        provider.accept = false
        assertFalse(queue.last().send(agg))
    }

    @Test fun noWritesForOfflinePreviewGuestOrUnsupportedProviders() {
        fun play(offline: Boolean, preview: Boolean, song: Song = actual): String? {
            tracker.bind(song, offline, preview)
            tracker.tick(true, 0, "qq")
            return tracker.tick(false, 2000, "qq")?.first
        }
        assertEquals("kuwo", play(false, false))
        agg.updateCookies(mapOf("kuwo" to "A", "qq" to "B"))
        assertEquals("local", play(true, false))
        assertEquals("kuwo", play(false, true))
        assertEquals("qq", play(false, false, actual.copy(source = "qq")))
        assertTrue(queue.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun accountChangesInvalidatePendingAndActiveSubmissions() = runBlocking {
        agg.updateCookie("kuwo", "first")
        tracker.bind(actual, offline = false, preview = false)
        tracker.tick(true, 0, "kuwo")
        tracker.tick(false, 3000, "kuwo")
        tracker.tick(true, 4000, "kuwo")
        agg.updateCookie("kuwo", "second")
        tracker.tick(false, 5000, "kuwo")
        assertFalse(queue.single().send(agg))
        assertTrue(events.isEmpty())
    }

    @Test fun gaplessSwitchClosesOneSpanAndStartsAnotherWithoutDoubleCounting() {
        agg.updateCookie("kuwo", "account")
        tracker.bind(actual, offline = false, preview = false)
        tracker.tick(true, 0, "qq")
        tracker.tick(false, 1500, null)
        tracker.bind(actual.copy(id = "988"), offline = false, preview = false)
        tracker.tick(true, 1500, "qq")
        tracker.tick(false, 4200, null)
        assertEquals(listOf("987" to 1500L, "988" to 2700L), queue.map { it.event.songId to it.event.elapsedMs })
    }
}
