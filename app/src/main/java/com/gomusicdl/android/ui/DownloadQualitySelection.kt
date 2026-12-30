package com.gomusicdl.android.ui

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

internal enum class DownloadOrigin { SINGLE, PLAYLIST, SEARCH_SELECTION, DETAIL_SELECTION }

// Each dialog owns a distinct snapshot, even when the same song is requested again.
class PendingDownload internal constructor(
    songs: List<Song>,
    defaultQuality: AudioQuality,
    internal val origin: DownloadOrigin,
) {
    val songs = songs.filterNot { it.isLocal }.distinctBy { it.uniqueKey }
    val initialQuality = defaultQuality.takeIf { it in AudioQuality.userSelectable } ?: AudioQuality.AUTO
}

/** A null choice dismisses the dialog without losing the user's multi-selection. */
internal fun MutableStateFlow<MainUiState>.finishDownloadSelection(
    request: PendingDownload,
    choice: AudioQuality?,
    enqueue: (Song, AudioQuality) -> Unit,
    enqueueBatch: (List<Song>, AudioQuality) -> Unit,
) {
    val quality = choice?.takeIf { it in AudioQuality.userSelectable }
    val previous = getAndUpdate { state ->
        if (state.pendingDownload !== request) return@getAndUpdate state
        val closed = state.copy(pendingDownload = null)
        if (quality == null) return@getAndUpdate closed
        when (request.origin) {
            DownloadOrigin.SEARCH_SELECTION -> closed.copy(batchMode = false, selectedSongKeys = emptySet())
            DownloadOrigin.DETAIL_SELECTION -> closed.copy(
                detailPage = state.detailPage?.copy(batchMode = false, selectedSongKeys = emptySet()),
            )
            else -> closed
        }
    }
    // Never enqueue inside the retryable state update, or twice on rapid confirmation.
    if (previous.pendingDownload !== request || quality == null) return
    if (request.origin == DownloadOrigin.SINGLE) {
        enqueue(request.songs.single(), quality)
    } else {
        enqueueBatch(request.songs, quality)
    }
}
