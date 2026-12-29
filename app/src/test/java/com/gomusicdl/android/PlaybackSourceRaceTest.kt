package com.gomusicdl.android

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.engine.raceRecoverySources
import com.gomusicdl.android.engine.usableReplacement
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSourceRaceTest {
    private val owner = Song("orig", "Fixture", "Test Artist", duration = 288, source = MusicSource.NETEASE.id)
    private val sources = MusicAggregator.CROSS_SOURCE_FALLBACK_POOL
    private val failed = ResolvedStream("https://one.invalid/a", bitrate = 320)
    private val other = ResolvedStream("https://two.invalid/b", bitrate = 128)
    private val full = ResolvedStream("https://three.invalid/c", ext = "flac")

    private class Fake(
        override val source: MusicSource,
        val rows: List<Song> = emptyList(),
        val result: () -> ResolvedStream?,
    ) : MusicProvider {
        var searches = 0
        var resolves = 0
        var refreshed = false
        override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
            searches++
            return rows
        }
        override fun resolveStream(song: Song, quality: AudioQuality, forceRefresh: Boolean): ResolvedStream? {
            resolves++
            refreshed = forceRefresh
            return result()
        }
    }

    private fun engine(vararg providers: Fake) = MusicAggregator(SourceCircuitBreaker(), providers.associateBy { it.source })

    private suspend fun MusicAggregator.recover(blocked: String = owner.source, pos: Long = 96_000) =
        resolvePlaybackReplacement(owner, AudioQuality.AUTO, setOf(blocked), setOf(failed.url), 288_000L, pos)

    @Test fun ignoresCachedStalledSourceAndReturnsStrictSameRecording() = runBlocking {
        val primary = Fake(MusicSource.NETEASE) { failed }
        val matching = owner.copy(source = MusicSource.QQ.id, duration = 291)
        val alternative = Fake(MusicSource.QQ, listOf(matching)) { full }
        val aggregator = engine(primary, alternative)
        assertEquals(owner to failed, aggregator.resolveStream(owner, AudioQuality.STANDARD))
        assertEquals(matching to full, aggregator.resolvePlaybackReplacement(
            owner, AudioQuality.STANDARD, setOf(owner.source), setOf(failed.url), 288_000, 96_000,
        ))
        assertEquals(1, primary.resolves)
        assertEquals(0, primary.searches)
        assertTrue(alternative.refreshed)
        aggregator.resolveStream(owner, AudioQuality.STANDARD)
        assertEquals(2, primary.resolves)
    }

    @Test fun actualSourceNotQueueLabelIsExcludedAndOriginalIdCanResume() = runBlocking {
        val primary = Fake(MusicSource.NETEASE) { full }
        val stalled = Fake(MusicSource.KUWO) { failed }
        assertEquals(owner to full, engine(primary, stalled).recover(MusicSource.KUWO.id))
        assertEquals(0, stalled.searches + stalled.resolves)
        assertTrue(primary.refreshed)
        assertEquals(0, primary.searches)
    }

    @Test fun rejectsWrongArtistVariantUnknownTimingAndDriftOverThreeSeconds() = runBlocking {
        val exact = owner.copy(source = MusicSource.QQ.id)
        val bad = Fake(MusicSource.QQ, listOf(exact.copy(artist = "Different"), exact.copy(name = "Fixture (Live)"),
            exact.copy(duration = 292), exact.copy(duration = 0), exact.copy(isLocal = true), owner)) { full }
        assertNull(engine(bad).recover())
        assertEquals(0, bad.resolves)
        val short = Fake(MusicSource.QQ, listOf(exact.copy(duration = 285))) { full }
        assertNull(engine(short).recover(pos = 286_000L))
    }

    @Test fun skipsDuplicateUrlsPreviewsAndNonStreamableResults() = runBlocking {
        for (stream in listOf(failed, failed.copy(url = "https://ONE.invalid:443/a#other"),
            full.copy(url = "file:///tmp/test"), full.copy(url = "https://"), full.copy(isPreview = true),
            full.copy(encryptedMode = "fixture"))) {
            assertFalse(stream.usableReplacement(setOf(failed.url)))
        }
        val dupe = Fake(MusicSource.QQ, listOf(owner.copy(source = MusicSource.QQ.id))) { failed }
        val preview = Fake(MusicSource.KUWO, listOf(owner.copy(source = MusicSource.KUWO.id))) { full.copy(isPreview = true) }
        assertNull(engine(dupe, preview).recover())
    }

    @Test fun choosesBetterQualityIfAlreadyRespondingButNeverWaitsForASlowUpgrade() = runTest {
        for (latency in listOf(200L, 5_000L)) {
            val start = currentTime
            val best = raceRecoverySources(sources.take(2), AudioQuality.AUTO) {
                if (it == sources[0]) { delay(50); owner to other } else { delay(latency); owner to full }
            }
            assertEquals(if (latency == 200L) full else other, best?.second)
            assertEquals(if (latency == 200L) 200L else 400L, currentTime - start)
        }
    }

    @Test fun boundedRaceKeepsThreeSlotsBusyAndStopsAtDeadline() = runTest {
        var active = 0
        var peak = 0
        val visited = mutableListOf<MusicSource>()
        val result = raceRecoverySources(sources, AudioQuality.AUTO) { src ->
            peak = maxOf(peak, ++active)
            visited += src
            try {
                if (src == sources.first()) delay(10) else delay(20_000)
                null
            } finally { active-- }
        }
        assertNull(result)
        assertEquals(0, active)
        assertEquals(3, peak)
        assertTrue(visited.size >= 6)
        assertEquals(6_000L, currentTime)
    }

    @Test fun blockedLegacyReadCannotDelayAnAvailableWinner() = runBlocking {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val slow = Fake(MusicSource.KUWO, listOf(owner.copy(source = MusicSource.KUWO.id))) {
            started.countDown()
            while (true) {
                try { finish.await(4, TimeUnit.SECONDS); break } catch (_: InterruptedException) { /* blocking socket */ }
            }
            other
        }
        val fast = Fake(MusicSource.QQ, listOf(owner.copy(source = MusicSource.QQ.id))) {
            if (started.await(2, TimeUnit.SECONDS)) full else null
        }
        try {
            val before = System.nanoTime()
            assertEquals(full, engine(slow, fast).recover()?.second)
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) < 3_000)
        } finally { finish.countDown() }
    }
}
