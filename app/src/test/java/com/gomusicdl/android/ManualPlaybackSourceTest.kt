package com.gomusicdl.android

import androidx.media3.common.Player
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.player.queueForSourceSelection
import com.gomusicdl.android.player.selectionFor
import com.gomusicdl.android.player.sourceRequest
import com.gomusicdl.android.player.resolveAudio
import com.gomusicdl.android.data.LocalAudioMatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ManualPlaybackSourceTest {
    private val owner = Song("1", "示例", "甲", source = "netease")
    private val chosen = owner.copy(source = "kuwo", id = "2")
    private val other = owner.copy(id = "3")
    private val settings = AppSettings(preferLocalDownloadedPlayback = true, autoSwitchSource = true)
    private val playing = PlaybackUiState(
        currentSong = owner, queue = listOf(owner, other), currentIndex = 0, selectedSourceSong = chosen,
    )

    @Test fun manualSourcePreservesLocalFirstPreferenceUntilOnlineResolutionIsNeeded() {
        val ordinary = playing.sourceRequest(owner, settings)
        assertEquals(chosen, ordinary.recording)
        assertTrue(ordinary.checkDownloads)
        assertFalse(ordinary.allowFallback)
        assertFalse(playing.sourceRequest(owner, settings.copy(preferLocalDownloadedPlayback = false)).checkDownloads)
    }

    @Test fun localHitSkipsStreamRequestsForAllTwelveManualProviders() = runBlocking {
        val local = LocalAudioMatch("content://test/1", "sample.wav", "wav", 2048L, 128)
        MusicSource.onlineSources.forEach { provider ->
            val selected = chosen.copy(source = provider.id)
            val playback = playing.copy(selectedSourceSong = selected)
            val audio = playback.sourceRequest(owner, settings).resolveAudio(
                findDownload = { assertEquals(selected, it); local },
                resolveStream = { _, _ -> error("local hit requested a stream") },
            )
            assertEquals(local.uri, audio?.stream?.url)
            assertEquals(local, audio?.localMatch)
            assertEquals(selected, audio?.song)
        }
    }

    @Test fun localMissOnlyRequestsTheSelectedProvider() = runBlocking {
        val steps = mutableListOf<String>()
        val result = playing.sourceRequest(owner, settings).resolveAudio(
            findDownload = { steps += "local"; null },
            resolveStream = { track, fallback ->
                assertFalse(fallback)
                steps += track.source
                track to ResolvedStream("https://test.invalid/audio")
            },
        )
        assertEquals(listOf("local", chosen.source), steps)
        assertEquals(chosen, result?.song)
        assertNull(result?.localMatch)
    }

    @Test fun manualSourceSurvivesRetryAndQualityChangeButDoesNotLeakToNextSong() {
        assertEquals(chosen, playing.selectionFor(owner, null))
        listOf(
            playing.sourceRequest(owner, settings, refresh = true),
            playing.sourceRequest(owner, settings, explicitQuality = AudioQuality.LOSSLESS),
        ).forEach {
            assertEquals(chosen, it.recording)
            assertFalse(it.checkDownloads)
            assertFalse(it.allowFallback)
        }
        val next = playing.sourceRequest(other, settings)
        assertEquals(other, next.recording)
        assertTrue(next.checkDownloads)
        assertTrue(next.allowFallback)
        assertNull(playing.selectionFor(other, null))
    }

    @Test fun localSongCanSwitchOnlineAndBackWithoutReplacingTheQueueEntry() {
        val local = owner.copy(source = "local", isLocal = true, localUri = "content://test/1")
        val state = PlaybackUiState(currentSong = local, queue = listOf(local), currentIndex = 0)
        val switched = state.copy(selectedSourceSong = state.selectionFor(local, chosen))
        assertEquals(chosen, switched.sourceRequest(local, settings).recording)
        assertEquals(local, switched.queue.single())
        val reset = switched.copy(selectedSourceSong = switched.selectionFor(local, local))
        assertNull(reset.selectedSourceSong)
        assertEquals(local, reset.sourceRequest(local, settings).recording)
        assertFalse(reset.sourceRequest(local, settings).checkDownloads)
        val original = playing.copy(selectedSourceSong = playing.selectionFor(owner, owner))
        assertTrue(original.sourceRequest(owner, settings).allowFallback)
    }

    @Test fun selectingAnotherRowNeverReplacesThePlayingSlotOrMutatesTheList() {
        val queued = playing.queueForSourceSelection(other)
        assertSame(playing.queue, queued.queue)
        assertEquals(1, queued.currentIndex)
        val temporary = playing.copy(queue = listOf(owner)).queueForSourceSelection(other)
        assertEquals(listOf(owner), temporary.queue)
        assertEquals(-1, temporary.currentIndex)
        val standalone = playing.copy(currentSong = other, queue = temporary.queue, currentIndex = temporary.currentIndex)
        assertTrue(standalone.outsideQueue)
        assertEquals(Player.REPEAT_MODE_OFF, standalone.repeatMode)
        assertEquals(listOf(owner), PlaybackUiState().queueForSourceSelection(owner).queue)
        val duplicate = playing.copy(queue = listOf(owner, other, owner), currentIndex = 2)
        assertEquals(2, duplicate.queueForSourceSelection(owner).currentIndex)
    }

    @Test fun manualFailureAndPreviewNeverSearchAnotherProvider() = runBlocking {
        var searchCount = 0
        val original = object : MusicProvider {
            override val source = MusicSource.NETEASE
            override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
                searchCount++
                return listOf(owner)
            }
        }
        val selected = object : MusicProvider {
            override val source = MusicSource.KUWO
            var response: ResolvedStream? = null
            override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
                assertEquals(chosen, song)
                return response
            }
        }
        val engine = MusicAggregator(SourceCircuitBreaker(), listOf(original, selected).associateBy { it.source })
        val request = playing.sourceRequest(owner, settings)
        assertNull(engine.resolveStream(request.recording, allowCrossSourceFallback = request.allowFallback))
        selected.response = ResolvedStream("https://test.invalid/preview", isPreview = true)
        val result = engine.resolveStream(request.recording, allowCrossSourceFallback = request.allowFallback)
        assertEquals(chosen to selected.response, result)
        assertEquals(0, searchCount)
    }
}
