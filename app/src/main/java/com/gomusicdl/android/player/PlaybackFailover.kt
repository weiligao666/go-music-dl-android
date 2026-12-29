package com.gomusicdl.android.player

import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal fun PlaybackUiState.allowsStreamFailover(settings: AppSettings, uri: String?): Boolean {
    val owner = currentSong ?: return false
    val stream = resolvedStream ?: return false
    return !owner.isLocal && !isPlayingOfflineLocal && actualSong?.isLocal != true &&
        sourceRequest(owner, settings).allowFallback && !stream.isPreview && activeQuality != AudioQuality.PREVIEW &&
        uri != null && (uri.startsWith("https://", true) || uri.startsWith("http://", true))
}

/** Recheck both timelines after a lookup: the user may have sought while the player was idle. */
internal fun canResumeReplacement(positionMs: Long, originalMs: Long, candidateMs: Long): Boolean =
    (originalMs <= 0L || originalMs - positionMs > NEAR_END_ERROR_WINDOW_MS) &&
        (candidateMs <= 0L || candidateMs - positionMs > NEAR_END_ERROR_WINDOW_MS)

/** Main-thread state for a single play request. A brief READY or an automatic retry isn't a new song. */
internal class PlaybackFailover {
    private var watch: Job? = null
    private var watchedPositionMs = 0L
    private val failedSources = mutableSetOf<String>()
    private val failedUrls = mutableSetOf<String>()
    val canSwitch: Boolean get() = failedSources.size < 2

    fun excludedSources(current: String) = failedSources + current
    fun excludedUrls(current: String) = failedUrls + current

    fun switchedFrom(source: String, url: String) {
        failedSources.add(source)
        failedUrls.add(url)
    }

    fun reset() {
        cancelWatch()
        failedSources.clear()
        failedUrls.clear()
    }

    fun cancelWatch() {
        watch?.cancel()
        watch = null
    }

    // Keep the completed job until the end of this buffering episode. A miss must not busy-loop.
    fun watchBuffering(
        scope: CoroutineScope,
        stillStalled: () -> Boolean,
        find: suspend () -> PlaybackAudio?,
        positionMs: Long = 0L,
        switch: (PlaybackAudio) -> Unit,
    ) {
        if (positionMs != watchedPositionMs) cancelWatch()
        if (watch != null || !canSwitch) return
        watchedPositionMs = positionMs
        watch = scope.launch {
            delay(4_000L)
            if (!stillStalled()) return@launch
            val replacement = find() ?: return@launch
            ensureActive()
            if (stillStalled()) switch(replacement)
        }
    }
}
