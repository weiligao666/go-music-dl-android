package com.gomusicdl.android

import com.gomusicdl.android.data.OfflinePlaybackMatcher
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.engine.racePlaybackStart
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackStartTest {
    private val owner = Song("original", "灯塔", "测试歌手", duration = 198, source = MusicSource.KUGOU.id)
    private val low = ResolvedStream("https://test.invalid/low", bitrate = 128)
    private val high = ResolvedStream("https://test.invalid/high", bitrate = 320)
    private val lossless = ResolvedStream("https://test.invalid/lossless", ext = "flac", bitrate = 950)
    private val sample = lossless.copy(isPreview = true)
    private val sources = MusicAggregator.CROSS_SOURCE_FALLBACK_POOL.filter { it.id != owner.source }
    private val match = owner.copy(source = MusicSource.KUWO.id, id = "other")

    private suspend fun start(
        original: ResolvedStream?,
        primaryDelay: Long = 0,
        retry: Boolean = false,
        lookup: suspend (MusicSource, report: (Pair<Song, ResolvedStream>) -> Unit) -> Unit,
    ) = racePlaybackStart(
        sources, AudioQuality.AUTO, hedgeSlowPrimary = true, retryQuality = retry,
        primary = { delay(primaryDelay); original?.let { owner to it } },
        keepOriginal = { !MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.KUGOU, it, AudioQuality.AUTO) },
        lookup = lookup,
    )

    @Test fun quickFullQualityOriginalNeedsNoExtraRequests() = runTest {
        val result = start(lossless, primaryDelay = 200) { _, _ -> error("Unexpected fallback") }
        assertEquals(owner to lossless, result)
        assertEquals(200L, currentTime)
    }

    @Test fun fastAlternateDoesNotWaitForBlockedPrimary() = runTest {
        val result = start(low, primaryDelay = 30_000) { src, report ->
            if (src == sources.first()) { delay(100); report(match to lossless) } else delay(30_000)
        }
        assertEquals(match to lossless, result)
        assertEquals(750L, currentTime)
    }

    @Test fun fast320DoesNotWaitForAllProvidersButManualRetryLooksLonger() = runTest {
        for (retry in listOf(false, true)) {
            val startTime = currentTime
            val result = start(high, 60, retry) { _, report -> delay(1_100); report(match to lossless) }
            assertEquals(if (retry) lossless else high, result?.second)
            assertEquals(if (retry) 1_160L else 510L, currentTime - startTime)
        }
    }

    @Test fun lowRateRefillsSlotsAndFindsLaterSourceInsteadOfWaitingForEntireWave() = runTest {
        var active = 0
        var peak = 0
        val result = start(low) { src, report ->
            peak = maxOf(peak, ++active)
            try {
                when (src) {
                    sources[0] -> delay(100)
                    sources[3] -> { delay(150); report(match to lossless) }
                    else -> delay(30_000)
                }
            } finally { active-- }
        }
        assertEquals(match to lossless, result)
        assertEquals(250L, currentTime)
        assertEquals(3, peak)
        assertEquals(0, active)
    }

    @Test fun keepsBestCompleteStreamIfSecondIdNeverReturns() = runTest {
        val result = start(sample) { source, report ->
            if (source == sources.first()) report(match to low)
            delay(30_000)
        }
        assertEquals(match to low, result)
        assertEquals(1_800L, currentTime)
    }

    @Test fun fullWithUnknownRateOutranksPreviewAndNoStreamIsNotAClip() = runTest {
        val unknown = high.copy(bitrate = 0)
        assertEquals(match to unknown, start(sample) { _, report -> report(match to unknown) })
        assertEquals(owner to sample, start(sample) { _, report -> report(match to sample) })
        assertNull(start(null) { _, report -> report(match to sample) })
    }

    @Test fun allSlowSourcesHaveOneDeadline() = runTest {
        assertNull(start(null, 30_000) { _, _ -> delay(30_000) })
        assertEquals(8_000L, currentTime)
    }

    @Test fun nextSongCancelsOutstandingLookupsAndNeverPublishesOldResult() = runTest {
        var active = 0
        val pending = launch {
            start(low, 10_000) { _, _ ->
                active++
                try { delay(20_000) } finally { active-- }
            }
            error("A superseded song published a result")
        }
        advanceTimeBy(800)
        assertEquals(3, active)
        pending.cancelAndJoin()
        assertEquals(0, active)
        assertEquals(800L, currentTime)
    }

    private class Fake(
        override val source: MusicSource,
        val rows: List<Song> = emptyList(),
        val result: (Song) -> ResolvedStream?,
    ) : MusicProvider {
        val resolved = mutableListOf<String>()
        var searches = 0
        var refreshed = false
        override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
            searches++
            return rows
        }
        override fun resolveStream(song: Song, quality: AudioQuality, forceRefresh: Boolean): ResolvedStream? {
            resolved += song.id
            refreshed = forceRefresh
            return result(song)
        }
    }

    private fun engine(vararg fakes: Fake) = MusicAggregator(SourceCircuitBreaker(), fakes.associateBy { it.source })

    @Test fun failedPreviewOrLowFirstIdDoesNotHideSecondSameRecording() = runBlocking {
        for (first in listOf(null, sample, low, high, low.copy(url = ""))) {
            val second = match.copy(id = "second")
            val rows = listOf(match.copy(name = "灯塔 (Live)", id = "live"), match, match, second)
            val alt = Fake(MusicSource.KUWO, rows) { if (it.id == second.id) lossless else first }
            assertEquals(second to lossless, engine(alt).resolveStream(owner))
            assertEquals(listOf(match.id, second.id), alt.resolved)
        }
    }

    @Test fun catalogueQualityIsOnlyATieBreakerActualQualityDecides() = runBlocking {
        val labelled = match.copy(id = "advertised", bitrate = 1_000)
        val alt = Fake(MusicSource.KUWO, listOf(match, labelled)) { if (it == labelled) low else lossless }
        val original = Fake(MusicSource.KUGOU) { high }
        assertEquals(match to lossless, engine(original, alt).resolveStream(owner))
        assertEquals(listOf(labelled.id, match.id), alt.resolved)
    }

    @Test fun lowAutoIsRetriedGoodResultsAreCachedAndExplicitRetryRefreshesBothProviders() = runBlocking {
        var available = false
        val original = Fake(MusicSource.KUGOU) { low }
        val alt = Fake(MusicSource.KUWO, listOf(match)) { if (available) lossless else null }
        val app = engine(original, alt)
        assertEquals(owner to low, app.resolveStream(owner))
        available = true
        repeat(2) { assertEquals(match to lossless, app.resolveStream(owner)) }
        assertEquals(2, original.resolved.size)
        assertEquals(match to lossless, app.resolveStream(owner, forceRefresh = true))
        assertTrue(original.refreshed && alt.refreshed)
    }

    @Test fun pinnedSourceAndExplicitStandardDoNotSearchOtherPlatforms() = runBlocking {
        val original = Fake(MusicSource.KUGOU) { low }
        val alt = Fake(MusicSource.KUWO, listOf(match)) { lossless }
        val app = engine(original, alt)
        assertEquals(owner to low, app.resolveStream(owner, allowCrossSourceFallback = false))
        assertEquals(owner to low, app.resolveStream(owner, AudioQuality.STANDARD))
        assertEquals(0, alt.searches)
    }

    @Test fun downloadDoesNotReuseThePlaybackQualityDecision() = runBlocking {
        var response = high
        val app = engine(Fake(MusicSource.KUGOU) { response })
        assertEquals(owner to high, app.resolveStream(owner))
        response = lossless
        assertEquals(owner to lossless, app.resolveDownload(owner, AudioQuality.AUTO, true, false))
    }

    @Test fun offlinePlaybackShowsResolvedRateBeforeEstimateOrCatalogue() {
        val task = DownloadTask("one", owner.copy(bitrate = 128), resolvedBitrate = 900,
            totalBytes = 320_000L * owner.duration / 8)
        assertEquals(900, task.asLocalSong().bitrate)
        assertEquals(900, OfflinePlaybackMatcher.taskToMatch(task, 0).bitrate)
        val legacy = task.copy(resolvedBitrate = 0)
        assertEquals(320, OfflinePlaybackMatcher.taskToMatch(legacy, 0).bitrate)
        assertEquals(128, OfflinePlaybackMatcher.taskToMatch(legacy.copy(totalBytes = 0), 0).bitrate)
    }
}
