package com.gomusicdl.android

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.DetailPageState
import com.gomusicdl.android.ui.DownloadOrigin
import com.gomusicdl.android.ui.MainUiState
import com.gomusicdl.android.ui.PendingDownload
import com.gomusicdl.android.ui.finishDownloadSelection
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQualitySelectionTest {
    private val first = Song("a", "样例 A", "测试", source = "qq")
    private val second = Song("b", "样例 B", "测试", source = "qq")
    private val state = MutableStateFlow(MainUiState())
    private val singles = mutableListOf<Pair<Song, AudioQuality>>()
    private val batches = mutableListOf<Pair<List<Song>, AudioQuality>>()

    private fun finish(request: PendingDownload, choice: AudioQuality?) {
        state.finishDownloadSelection(
            request, choice,
            enqueue = { song, quality -> singles.add(song to quality) },
            enqueueBatch = { songs, quality -> batches.add(songs to quality) },
        )
    }

    @Test
    fun singleUsesExplicitChoiceOnlyOnceAndDoesNotChangeDefault() {
        val request = PendingDownload(listOf(first), AudioQuality.STANDARD, DownloadOrigin.SINGLE)
        state.value = MainUiState(pendingDownload = request)
        finish(request, AudioQuality.HIRES)
        finish(request, AudioQuality.MASTER)
        assertNull(state.value.pendingDownload)
        assertEquals(listOf(first to AudioQuality.HIRES), singles)
        assertTrue(batches.isEmpty())
        assertEquals(AudioQuality.STANDARD, request.initialQuality)
    }

    @Test
    fun cancellationPreservesSelectionAndLateCallbackCannotSubmitReopenedRequest() {
        val keys = setOf(first.uniqueKey)
        val selection = MainUiState(batchMode = true, selectedSongKeys = keys)
        val request = PendingDownload(listOf(first), AudioQuality.AUTO, DownloadOrigin.SEARCH_SELECTION)
        state.value = selection.copy(pendingDownload = request)
        finish(request, null)
        assertEquals(selection, state.value)

        val reopened = PendingDownload(listOf(first), AudioQuality.AUTO, DownloadOrigin.SEARCH_SELECTION)
        state.value = selection.copy(pendingDownload = reopened)
        finish(request, AudioQuality.LOW)
        assertSame(reopened, state.value.pendingDownload)
        assertTrue(batches.isEmpty())
        finish(reopened, AudioQuality.HIGH)
        assertEquals(listOf(listOf(first) to AudioQuality.HIGH), batches)
        assertFalse(state.value.batchMode)
        assertTrue(state.value.selectedSongKeys.isEmpty())
        assertTrue(singles.isEmpty())
    }

    @Test
    fun detailBatchSnapshotsOnlyDistinctOnlineSongsAndClearsSelectionOnConfirm() {
        val songs = mutableListOf(first, second.copy(isLocal = true), first, second)
        val request = PendingDownload(songs, AudioQuality.HIGH, DownloadOrigin.DETAIL_SELECTION)
        val detail = DetailPageState("测试", batchMode = true, selectedSongKeys = songs.map { it.uniqueKey }.toSet())
        state.value = MainUiState(detailPage = detail, pendingDownload = request)
        songs.clear()
        finish(request, AudioQuality.LOSSLESS)
        assertEquals(listOf(listOf(first, second) to AudioQuality.LOSSLESS), batches)
        assertEquals(detail.copy(batchMode = false, selectedSongKeys = emptySet()), state.value.detailPage)
        assertTrue(singles.isEmpty())
    }

    @Test
    fun playlistFallsBackFromHiddenDefaultAndAcceptsAllUserChoices() {
        val songs = listOf(first, second)
        for (quality in AudioQuality.userSelectable) {
            val request = PendingDownload(songs, AudioQuality.PREVIEW, DownloadOrigin.PLAYLIST)
            assertEquals(AudioQuality.AUTO, request.initialQuality)
            state.value = MainUiState(pendingDownload = request)
            finish(request, quality)
        }
        assertEquals(AudioQuality.userSelectable.map { songs to it }, batches)
        assertTrue(singles.isEmpty())
    }
}
