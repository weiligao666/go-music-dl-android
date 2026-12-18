package com.gomusicdl.android.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.gomusicdl.android.model.PlayMode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal const val NEAR_END_ERROR_WINDOW_MS = 2_500L
internal const val MIN_DURATION_FOR_NEAR_END_MS = 10_000L
internal const val MAX_CONTROLLER_RECONNECT_ATTEMPTS = 4

/** Bounded exponential backoff for MediaController reconnection after unexpected service disconnect. */
internal fun nextControllerReconnectDelayMs(attempt: Int): Long {
    val safeAttempt = attempt.coerceAtLeast(0)
    return when (safeAttempt) {
        0 -> 500L
        1 -> 1_500L
        2 -> 3_000L
        else -> 6_000L
    }
}

/** One re-resolution per playback request; never resurrect an explicitly paused track. */
internal fun shouldRefreshStream(
    uri: String?,
    errorCode: Int,
    wantsPlayback: Boolean,
    alreadyAttempted: Boolean,
): Boolean {
    val remote = uri?.let { it.startsWith("https://", true) || it.startsWith("http://", true) } == true
    return remote && wantsPlayback && !alreadyAttempted && when (errorCode) {
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        // MediaController receives the Media3 error code, not a reliable HTTP status.
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> true
        else -> false
    }
}

/**
 * Some CDNs close connections early, return HTTP 416 on trailing range probes, or leave a
 * truncated final frame right at EOF. When playback has already reached the final window of a
 * known-duration track, treat those terminal EOF errors as track completion instead of pausing.
 */
internal fun isNearEndPlaybackError(
    errorCode: Int,
    positionMs: Long,
    durationMs: Long,
    wantsPlayback: Boolean,
): Boolean {
    if (!wantsPlayback || durationMs < MIN_DURATION_FOR_NEAR_END_MS) return false
    if (positionMs < durationMs - NEAR_END_ERROR_WINDOW_MS) return false
    return when (errorCode) {
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> true
        else -> false
    }
}

/**
 * Use ExoPlayer's native REPEAT_MODE_ONE whenever the current track repeats itself so the player
 * loops gaplessly without entering STATE_ENDED or dropping foreground service / wake locks.
 * Disabled when "sleep after current track" is armed so the track stops cleanly at EOF.
 */
internal fun effectiveRepeatMode(
    playMode: PlayMode,
    queueSize: Int,
    sleepAfterCurrentTrack: Boolean = false,
): Int = when {
    sleepAfterCurrentTrack -> Player.REPEAT_MODE_OFF
    playMode == PlayMode.SINGLE -> Player.REPEAT_MODE_ONE
    queueSize == 1 && (playMode == PlayMode.ORDER || playMode == PlayMode.SHUFFLE) -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

/** Whether STATE_ENDED with playWhenReady=true is expected to auto-advance to another track. */
internal fun shouldKeepForegroundOnTrackEnd(
    playMode: PlayMode,
    queueSize: Int,
    currentIndex: Int,
    heartCanAdvance: Boolean,
    sleepAfterCurrentTrack: Boolean = false,
): Boolean {
    if (sleepAfterCurrentTrack || queueSize <= 0) return false
    return when (playMode) {
        PlayMode.SINGLE, PlayMode.ORDER, PlayMode.SHUFFLE -> true
        PlayMode.HEART -> (currentIndex + 1 in 0 until queueSize) || heartCanAdvance
    }
}

/**
 * Computes the smooth linear/ease volume multiplier (0f..1f) during:
 * - countdown sleep timer final 10-second fade-out
 * - optional crossfade track-out envelope at the end of a track
 */
internal fun computePlaybackEnvelopeVolume(
    positionMs: Long,
    durationMs: Long,
    crossfadeSec: Int,
    sleepTimerRemainingMs: Long,
    isRepeatingSameTrack: Boolean,
): Float {
    var vol = 1f
    if (sleepTimerRemainingMs in 1L..10_000L) {
        vol = minOf(vol, (sleepTimerRemainingMs.toFloat() / 10_000f).coerceIn(0.05f, 1f))
    }
    if (crossfadeSec > 0 && !isRepeatingSameTrack && durationMs > 15_000L) {
        val fadeMs = (crossfadeSec * 1000L).coerceAtMost(durationMs / 3L)
        val remaining = (durationMs - positionMs).coerceAtLeast(0L)
        if (remaining < fadeMs) {
            val frac = (remaining.toFloat() / fadeMs.toFloat()).coerceIn(0.06f, 1f)
            vol = minOf(vol, frac)
        }
    }
    return vol.coerceIn(0.05f, 1f)
}

/**
 * Adaptive progress polling cadence:
 * - 60ms karaoke sweep only when playing with screen interactive and lyrics/full player visible
 * - 320ms normal foreground progress bar
 * - 1.5s–3s low-wakeup cadence when screen is off (saving battery & OEM background quotas while
 *   still hitting the 25s gapless preload window)
 * - 1s idle cadence when paused
 */
internal fun progressTickerIntervalMs(
    isPlaying: Boolean,
    isHighFreqNeeded: Boolean,
    isScreenInteractive: Boolean,
    remainingMs: Long,
): Long = when {
    !isPlaying -> 1_000L
    !isScreenInteractive -> if (remainingMs in 1L..35_000L) 1_500L else 3_000L
    isHighFreqNeeded -> 60L
    else -> 320L
}

/** Allow a default-route transition to settle, then wait briefly if there is no route. */
internal suspend fun awaitPlaybackNetwork(context: Context) {
    delay(650L)
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
    fun hasRoute(): Boolean = manager.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    if (hasRoute()) return
    val changes = Channel<Unit>(Channel.CONFLATED)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            changes.trySend(Unit)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            changes.trySend(Unit)
        }
    }
    if (runCatching { manager.registerDefaultNetworkCallback(callback) }.isFailure) return
    try {
        withTimeoutOrNull(8_000L) {
            while (!hasRoute()) changes.receive()
        }
    } finally {
        runCatching { manager.unregisterNetworkCallback(callback) }
        changes.close()
    }
}
