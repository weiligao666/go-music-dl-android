package com.gomusicdl.android

import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackAudio
import com.gomusicdl.android.player.PlaybackFailover
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.player.allowsStreamFailover
import com.gomusicdl.android.player.canResumeReplacement
import com.gomusicdl.android.player.sourceRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackFailoverTest {
    private val owner = Song("1", "Fixture", "A", duration = 288, source = MusicSource.NETEASE.id)
    private val first = ResolvedStream("https://a.invalid/1")
    private val next = PlaybackAudio(owner.copy(source = MusicSource.QQ.id), ResolvedStream("https://b.invalid/2"))
    private val settings = AppSettings(autoSwitchSource = true)
    private val buffering = PlaybackUiState(
        currentSong = owner, actualSong = owner, resolvedStream = first,
        isBuffering = true, playRequested = true, positionMs = 96_000L,
    )

    @Test fun onlyAutomaticOnlineFullTracksAreEligible() {
        assertTrue(buffering.allowsStreamFailover(settings, first.url))
        assertFalse(buffering.allowsStreamFailover(settings.copy(autoSwitchSource = false), first.url))
        assertFalse(buffering.allowsStreamFailover(settings, "file:///cache/track"))
        assertFalse(buffering.allowsStreamFailover(settings, null))
        for (state in listOf(
            buffering.copy(currentSong = null), buffering.copy(resolvedStream = null),
            buffering.copy(currentSong = owner.copy(source = MusicSource.PODCAST.id)),
            buffering.copy(currentSong = owner.copy(isLocal = true)),
            buffering.copy(isPlayingOfflineLocal = true), buffering.copy(selectedSourceSong = next.song),
            buffering.copy(activeQuality = AudioQuality.PREVIEW), buffering.copy(resolvedStream = first.copy(isPreview = true)),
        )) assertFalse(state.allowsStreamFailover(settings, first.url))
    }

    @Test fun hardErrorRefreshNeverUsesTheOrdinaryUnboundedFallback() {
        val preview = buffering.copy(actualSong = next.song, resolvedStream = next.stream.copy(isPreview = true))
        val request = preview.sourceRequest(owner, settings, refresh = true)
        assertEquals(next.song, request.recording)
        assertFalse(request.allowFallback)
        assertFalse(request.checkDownloads)
        assertEquals(owner, preview.copy(selectedSourceSong = owner).sourceRequest(owner, settings, refresh = true).recording)
        assertTrue(preview.sourceRequest(owner, settings).allowFallback)
    }

    @Test fun seekDuringLookupDoesNotSwitchIntoTheTailOfEitherRecording() {
        assertTrue(canResumeReplacement(96_000, 288_000, 285_000))
        assertFalse(canResumeReplacement(283_000, 288_000, 285_000))
        assertFalse(canResumeReplacement(286_000, 288_000, 285_000))
        assertFalse(canResumeReplacement(286_000, 288_000, 291_000))
    }

    @Test fun progressDuringContinuousBufferingRestartsTheFourSecondWindow() = runTest {
        val recovery = PlaybackFailover()
        val probes = mutableListOf<Long>()
        fun watch(pos: Long) = recovery.watchBuffering(this, { true }, { probes += pos; null }, pos) { error("no match") }
        watch(10L)
        advanceTimeBy(3_500)
        watch(20L)
        advanceTimeBy(3_999)
        assertTrue(probes.isEmpty())
        advanceUntilIdle()
        watch(20L)
        advanceUntilIdle()
        watch(30L)
        advanceUntilIdle()
        assertEquals(listOf(20L, 30L), probes)
    }

    @Test fun oneLookupAfterFourSecondsDespiteRepeatedBufferCallbacks() = runTest {
        val recovery = PlaybackFailover()
        var probes = 0
        val applied = mutableListOf<PlaybackAudio>()
        repeat(3) { recovery.watchBuffering(this, { true }, { probes++; next }) { applied += it } }
        advanceTimeBy(3_999L)
        assertEquals(0, probes)
        advanceUntilIdle()
        assertEquals(1, probes)
        assertEquals(listOf(next), applied)
    }

    @Test fun quickRebufferAndCancelledLookupNeverReplaceTheCurrentItem() = runTest {
        val recovery = PlaybackFailover()
        var probes = 0
        for (elapsed in listOf(2_000L, 4_100L)) {
            recovery.watchBuffering(this, { true }, { probes++; delay(500); next }) { error("stale replacement") }
            advanceTimeBy(elapsed)
            recovery.cancelWatch()
            advanceUntilIdle()
        }
        assertEquals(1, probes)
    }

    @Test fun checksUserIntentAndPositionAgainAfterAsyncMatch() = runTest {
        val recovery = PlaybackFailover()
        var pos = buffering.positionMs
        var probes = 0
        recovery.watchBuffering(this, { pos == buffering.positionMs }, { probes++; delay(400); next }) { error("seek lost") }
        advanceTimeBy(4_100L)
        pos = 120_000L
        advanceUntilIdle()
        assertEquals(1, probes)
        recovery.cancelWatch()
        recovery.watchBuffering(this, { false }, { error("not playing") }) { error("stale playback") }
        advanceUntilIdle()
    }

    @Test fun noAlternativeLeavesPlayerAloneAndDoesNotLoop() = runTest {
        val recovery = PlaybackFailover()
        var probes = 0
        repeat(2) {
            recovery.watchBuffering(this, { true }, { probes++; null }) { error("no match") }
            advanceUntilIdle()
        }
        assertEquals(1, probes)
    }

    @Test fun twoSwitchesMaximumAndNoPingPongUntilANewRequest() = runTest {
        val recovery = PlaybackFailover()
        recovery.switchedFrom(owner.source, first.url)
        recovery.cancelWatch()
        assertTrue(recovery.canSwitch)
        assertEquals(setOf(owner.source, next.song.source), recovery.excludedSources(next.song.source))
        assertEquals(setOf(first.url, next.stream.url), recovery.excludedUrls(next.stream.url))
        recovery.switchedFrom(next.song.source, next.stream.url)
        assertFalse(recovery.canSwitch)
        recovery.watchBuffering(this, { true }, { error("over budget") }) { error("over budget") }
        advanceUntilIdle()
        recovery.reset()
        assertTrue(recovery.canSwitch)
        assertEquals(setOf(next.song.source), recovery.excludedSources(next.song.source))
        assertEquals(setOf(next.stream.url), recovery.excludedUrls(next.stream.url))
    }
}
