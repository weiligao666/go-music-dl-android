package com.gomusicdl.android.player

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.LocalAudioMatch
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.data.OfflinePlaybackMatcher
import com.gomusicdl.android.engine.BilingualLyricTranslator
import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.HeartRecommendations
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.heartTrackKey
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.SavedPlaybackState
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

data class PlaybackUiState(
    val currentSong: Song? = null,
    val resolvedStream: ResolvedStream? = null,
    val activeQuality: AudioQuality? = null,
    val queue: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val playRequested: Boolean = false,
    val isBuffering: Boolean = false,
    val isResolving: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playMode: PlayMode = PlayMode.ORDER,
    val playbackSpeed: Float = 1.0f,
    val lyrics: ParsedLyrics = ParsedLyrics(),
    val isLoadingLyrics: Boolean = false,
    val lyricOffsetMs: Long = 0L,
    val hasCustomLyricOverride: Boolean = false,
    val isPlayingOfflineLocal: Boolean = false,
    val sleepTimerEndMs: Long = 0L,
    val sleepAfterCurrentTrack: Boolean = false,
    val heartLoading: Boolean = false,
    val heartNotice: String = "",
    val statusNotice: String = "",
    val errorMessage: String = "",
    // The queue, favourites and custom lyrics keep the original currentSong identity.
    val selectedSourceSong: Song? = null,
    val actualSong: Song? = null,
) {
    internal val outsideQueue: Boolean
        get() = currentSong != null && currentIndex < 0 && queue.isNotEmpty()

    internal val repeatMode: Int
        get() = effectiveRepeatMode(playMode, queue.size + (if (outsideQueue) 1 else 0), sleepAfterCurrentTrack)

    val effectiveLyricPositionMs: Long
        get() = (positionMs + lyricOffsetMs).coerceAtLeast(0L)

    val isSleepTimerActive: Boolean
        get() = sleepAfterCurrentTrack || sleepTimerEndMs > System.currentTimeMillis()
}

internal enum class PlaybackToggleAction { PAUSE, PLAY_CONNECTED, PLAY_AFTER_RESOLVE, RESOLVE }

internal data class PlaybackSourceRequest(
    val recording: Song,
    val checkDownloads: Boolean,
    val allowFallback: Boolean,
)

internal data class PlaybackAudio(
    val song: Song,
    val stream: ResolvedStream,
    val localMatch: LocalAudioMatch? = null,
)

/** Playback and preloading follow the same local-first decision before any stream lookup. */
internal suspend fun PlaybackSourceRequest.resolveAudio(
    findDownload: suspend (Song) -> LocalAudioMatch?,
    resolveStream: suspend (Song, Boolean) -> Pair<Song, ResolvedStream>?,
): PlaybackAudio? {
    val match = if (checkDownloads) findDownload(recording) else null
    currentCoroutineContext().ensureActive()
    if (match != null) {
        return PlaybackAudio(recording, ResolvedStream(
            url = match.uri, ext = match.ext, bitrate = match.bitrate, size = match.size,
        ), match)
    }
    val (song, stream) = resolveStream(recording, allowFallback) ?: return null
    return PlaybackAudio(song, stream)
}

/** Choosing the original entry explicitly restores its normal local/online playback policy. */
internal fun PlaybackUiState.selectionFor(owner: Song, chosen: Song?): Song? = when {
    chosen != null -> chosen.takeUnless { it.uniqueKey == owner.uniqueKey }
    currentSong?.uniqueKey == owner.uniqueKey -> selectedSourceSong
    else -> null
}

/** An explicit choice applies to this queue entry, including retries and quality changes. */
internal fun PlaybackUiState.sourceRequest(
    owner: Song,
    settings: AppSettings,
    refresh: Boolean = false,
    explicitQuality: AudioQuality? = null,
): PlaybackSourceRequest {
    val chosen = selectionFor(owner, null)
    // Cross-source recovery has its own strict, bounded race. A normal refresh must stay
    // on the actual recording, including when a preview is not eligible for the race.
    val retry = actualSong?.takeIf { refresh && currentSong?.uniqueKey == owner.uniqueKey }
    val recording = chosen ?: retry ?: owner
    return PlaybackSourceRequest(
        recording = recording,
        // Manual selection only pins the online provider. Keep the user's data-saving preference.
        checkDownloads = settings.preferLocalDownloadedPlayback &&
            !recording.isLocal && !refresh && explicitQuality == null,
        allowFallback = !refresh && chosen == null && settings.autoSwitchSource && owner.source != MusicSource.PODCAST.id,
    )
}

internal fun playbackToggleAction(
    isResolving: Boolean,
    startAfterResolve: Boolean,
    connectedItemState: Int?,
    playWhenReady: Boolean,
): PlaybackToggleAction = when {
    isResolving -> if (startAfterResolve) PlaybackToggleAction.PAUSE else PlaybackToggleAction.PLAY_AFTER_RESOLVE
    connectedItemState == null || connectedItemState == Player.STATE_IDLE || connectedItemState == Player.STATE_ENDED ->
        PlaybackToggleAction.RESOLVE
    playWhenReady -> PlaybackToggleAction.PAUSE
    else -> PlaybackToggleAction.PLAY_CONNECTED
}

internal data class PlaybackQueueReorderResult(
    val queue: List<Song>,
    val currentIndex: Int,
)

/** A selection from outside the queue plays temporarily, without overwriting the current slot. */
internal fun PlaybackUiState.queueForSourceSelection(owner: Song): PlaybackQueueReorderResult {
    val songs = queue.ifEmpty { listOf(owner) }
    val index = if (songs.getOrNull(currentIndex)?.uniqueKey == owner.uniqueKey) currentIndex
        else songs.indexOfFirst { it.uniqueKey == owner.uniqueKey }
    return PlaybackQueueReorderResult(songs, index)
}

internal fun movePlaybackQueueItem(
    queue: List<Song>,
    currentIndex: Int,
    fromIndex: Int,
    toIndex: Int,
): PlaybackQueueReorderResult {
    if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
        return PlaybackQueueReorderResult(queue = queue, currentIndex = currentIndex)
    }
    val nextQueue = PlaylistSorter.moveItem(queue, fromIndex, toIndex)
    val nextIndex = when {
        currentIndex !in queue.indices -> currentIndex
        currentIndex == fromIndex -> toIndex
        fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
        fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
        else -> currentIndex
    }
    return PlaybackQueueReorderResult(queue = nextQueue, currentIndex = nextIndex)
}

internal fun sortPlaybackQueue(
    queue: List<Song>,
    currentIndex: Int,
    order: PlaylistSortOrder,
    random: Random = Random.Default,
): PlaybackQueueReorderResult {
    if (queue.size <= 1 || order == PlaylistSortOrder.DEFAULT) {
        return PlaybackQueueReorderResult(queue = queue, currentIndex = currentIndex)
    }
    val activeSong = queue.getOrNull(currentIndex)
    val sorted = PlaylistSorter.sort(queue, order, random)
    val nextIndex = when {
        activeSong == null -> currentIndex
        else -> {
            val byRef = sorted.indexOfFirst { it === activeSong }
            if (byRef >= 0) byRef else sorted.indexOfFirst { it.uniqueKey == activeSong.uniqueKey }
        }
    }
    return PlaybackQueueReorderResult(queue = sorted, currentIndex = nextIndex)
}

internal data class PlaybackQueuePruneResult(
    val queue: List<Song>,
    val currentIndex: Int,
    val currentSong: Song?,
    val removedCount: Int,
    val currentSongRemoved: Boolean,
)

internal fun prunePlaybackQueue(
    queue: List<Song>,
    currentIndex: Int,
    currentSong: Song?,
    removeKeys: Set<String>,
): PlaybackQueuePruneResult {
    if (removeKeys.isEmpty()) {
        return PlaybackQueuePruneResult(
            queue = queue,
            currentIndex = currentIndex,
            currentSong = currentSong,
            removedCount = 0,
            currentSongRemoved = false,
        )
    }
    val currentRemoved = currentSong?.uniqueKey in removeKeys
    var removedBeforeCurrent = 0
    val remaining = ArrayList<Song>(queue.size)
    queue.forEachIndexed { idx, item ->
        if (item.uniqueKey in removeKeys) {
            if (idx < currentIndex) removedBeforeCurrent++
        } else {
            remaining.add(item)
        }
    }
    val removedCount = queue.size - remaining.size
    if (removedCount == 0 && !currentRemoved) {
        return PlaybackQueuePruneResult(
            queue = queue,
            currentIndex = currentIndex,
            currentSong = currentSong,
            removedCount = 0,
            currentSongRemoved = false,
        )
    }
    val newIdx = when {
        remaining.isEmpty() -> -1
        currentIndex < 0 -> if (currentRemoved) 0 else -1
        currentRemoved -> (currentIndex - removedBeforeCurrent).coerceIn(0, remaining.lastIndex)
        else -> (currentIndex - removedBeforeCurrent).coerceIn(0, remaining.lastIndex)
    }
    val nextCurrent = when {
        !currentRemoved -> currentSong
        newIdx in remaining.indices -> remaining[newIdx]
        else -> null
    }
    return PlaybackQueuePruneResult(
        queue = remaining,
        currentIndex = newIdx,
        currentSong = nextCurrent,
        removedCount = removedCount,
        currentSongRemoved = currentRemoved,
    )
}

/**
 * Pure predicate deciding whether a manual "Next" action can instantaneously seek to the already
 * preloaded MediaItem in ExoPlayer (0ms network latency) instead of discarding and re-resolving.
 */
internal fun canUsePreloadedNextTrack(
    playMode: PlayMode,
    queue: List<Song>,
    currentIndex: Int,
    preloadedSongKey: String?,
    playerHasNextMediaItem: Boolean,
    playerNextMediaId: String?,
): Boolean {
    if (preloadedSongKey.isNullOrBlank() || !playerHasNextMediaItem || playerNextMediaId != preloadedSongKey) {
        return false
    }
    if (queue.isEmpty() || currentIndex !in queue.indices) return false
    return when (playMode) {
        PlayMode.SINGLE -> false
        PlayMode.ORDER -> queue.getOrNull((currentIndex + 1) % queue.size)?.uniqueKey == preloadedSongKey
        PlayMode.HEART -> queue.getOrNull(currentIndex + 1)?.uniqueKey == preloadedSongKey
        PlayMode.SHUFFLE -> queue.size > 1 &&
            queue[currentIndex].uniqueKey != preloadedSongKey &&
            queue.any { it.uniqueKey == preloadedSongKey }
    }
}

class PlayerController(
    private val context: Context,
    private val aggregator: MusicAggregator,
    private val repository: AppRepository,
    private val downloadTasksProvider: () -> List<DownloadTask> = { emptyList() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private data class PreloadedTrack(
        val song: Song,
        val actualSong: Song,
        val stream: ResolvedStream,
        val playUri: String,
        val notice: String,
        val quality: AudioQuality,
        val mediaItem: MediaItem,
        val localMatch: LocalAudioMatch? = null,
    )

    // Controller ownership and playback commands are confined to the main thread.
    private var controller: MediaController? = null
    private var controllerBuild: Deferred<MediaController?>? = null
    private var controllerReconnectJob: Job? = null
    private var resolveJob: Job? = null
    private var preloadJob: Job? = null
    private var preloadedTrack: PreloadedTrack? = null
    private var preloadedForSongKey: String? = null
    private var startAfterResolve: Boolean = false
    private var playbackIntentGeneration: Long = 0L
    private var activeQuality: AudioQuality? = null
    private var activeExplicitQuality: AudioQuality? = null
    private var resolvingExplicitQuality: AudioQuality? = null
    private var activePlaybackUri: String? = null
    private var streamRefreshAttempted = false
    private val failover = PlaybackFailover()
    private var autoSkipCount: Int = 0
    private val lyricLoader = PlaybackLyricLoader(
        scope = scope,
        readImported = repository.importedLyrics::read,
        readLocal = ::readLocalLyrics,
        fetch = aggregator::getLyrics,
        fetchExact = aggregator::getLyricsExact,
        timings = PlaybackWordTimings(
            enabled = repository.settings.map { it.lyricHighlightMode != LyricHighlightMode.LINE },
            durationMs = { _state.value.durationMs },
            match = aggregator::matchWordTimings,
        ),
    )
    private var manualLyricRequest = 0L
    private var sleepJob: Job? = null
    private var volumeFadeJob: Job? = null
    private val recommender = HeartRecommendations(aggregator)
    private var heartQueue: HeartQueue? = null
    private var heartJob: Job? = null

    @Volatile
    private var nowPlayingHighFreq: Boolean = false

    @Volatile
    private var desktopLyricsHighFreq: Boolean = false

    private val isHighFreqNeeded: Boolean get() = nowPlayingHighFreq || desktopLyricsHighFreq
    private val powerManager: PowerManager? = context.getSystemService(PowerManager::class.java)
    private val tickerWake = Channel<Unit>(Channel.CONFLATED)

    private var pendingResumeSongKey: String? = null
    private var pendingResumePositionMs: Long = 0L
    private var lastPersistMs: Long = 0L
    private val recentPlays = RecentPlayTracker()
    private val listening = PlaybackListeningTracker(aggregator) { submission ->
        scope.launch(Dispatchers.IO) {
            if (!submission.send(aggregator)) {
                Log.w("PlayerController", "Listening time not confirmed by ${submission.event.source.id}")
            }
        }
    }

    private fun updateListeningClock(
        isPlaying: Boolean,
        sourceId: String?,
        forcePersist: Boolean = false,
    ) {
        val flushed = listening.tick(isPlaying, SystemClock.elapsedRealtime(), sourceId)
        if (flushed != null) {
            repository.addLocalListenSeconds(
                deltaSeconds = flushed.second,
                sourceId = flushed.first,
                forcePersist = forcePersist,
            )
        } else if (forcePersist) {
            repository.flushListeningStats()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            tickerWake.trySend(Unit)
        }
    }

    init {
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        restoreSavedPlaybackState()
        connectController()
        startProgressTicker()
    }

    private fun restoreSavedPlaybackState() {
        val saved = repository.loadPlaybackState()
        val savedMode = saved.playMode.takeUnless { it == PlayMode.HEART } ?: PlayMode.ORDER
        val current = saved.queue.getOrNull(saved.currentIndex)
        if (saved.queue.isNotEmpty() && current != null) {
            pendingResumeSongKey = current.uniqueKey
            pendingResumePositionMs = saved.positionMs
            _state.value = PlaybackUiState(
                currentSong = current,
                queue = saved.queue,
                currentIndex = saved.currentIndex,
                positionMs = saved.positionMs,
                durationMs = current.duration * 1000L,
                playMode = savedMode,
                playbackSpeed = saved.playbackSpeed,
                isLoadingLyrics = true,
                lyricOffsetMs = repository.getLyricOffsetMs(current.uniqueKey),
                hasCustomLyricOverride = repository.getLyricOverride(current.uniqueKey) != null,
                isPlayingOfflineLocal = current.isLocal,
            )
            // Show a preview while idle. Binding the resolved recording supersedes this request.
            loadLyrics(PlaybackLyricSource(current.uniqueKey, current), delayMs = if (current.isLocal) 0L else 120L)
        } else {
            _state.update {
                it.copy(playMode = savedMode, playbackSpeed = saved.playbackSpeed)
            }
        }
    }

    fun setHighFrequencyTicker(enabled: Boolean) {
        nowPlayingHighFreq = enabled
        if (enabled) tickerWake.trySend(Unit)
    }

    fun setDesktopLyricsHighFrequency(enabled: Boolean) {
        desktopLyricsHighFreq = enabled
        if (enabled) tickerWake.trySend(Unit)
    }

    internal fun ensureConnectedIfNeeded() {
        if (controller?.isConnected != true) connectController()
    }

    internal fun releaseControllerForIdleTaskRemoval() {
        updateListeningClock(isPlaying = false, sourceId = _state.value.currentSong?.source, forcePersist = true)
        controllerReconnectJob?.cancel()
        controllerReconnectJob = null
        cancelPendingPlayback()
        val mc = controller
        controller = null
        mc?.release()
        persistPlaybackStateAsync()
    }

    private fun connectController(delayMs: Long = 0L) {
        if (controllerReconnectJob?.isActive == true) return
        controllerReconnectJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            for (attempt in 0 until MAX_CONTROLLER_RECONNECT_ATTEMPTS) {
                if (ensureController() != null) return@launch
                if (attempt + 1 < MAX_CONTROLLER_RECONNECT_ATTEMPTS) {
                    delay(nextControllerReconnectDelayMs(attempt))
                }
            }
            com.gomusicdl.android.data.DiagnosticLogger.warn(
                "PlayerController",
                "MediaController failed to reconnect after $MAX_CONTROLLER_RECONNECT_ATTEMPTS attempts",
            )
        }
    }

    private fun onControllerDisconnected(mc: MediaController) {
        // A callback from an older connection must not clear a replacement.
        if (controller !== mc) return
        controller = null
        updateListeningClock(isPlaying = false, sourceId = _state.value.currentSong?.source, forcePersist = true)
        val wasActive = _state.value.let { it.isPlaying || it.isBuffering || it.isResolving }
        cancelPendingPlayback()
        _state.update {
            it.copy(
                isPlaying = false,
                playRequested = false,
                isBuffering = false,
                statusNotice = if (wasActive) "播放服务连接中断" else it.statusNotice,
            )
        }
        persistPlaybackStateAsync()
        Log.w("PlayerController", "Media session disconnected; reconnecting without playback commands")
        com.gomusicdl.android.data.DiagnosticLogger.warn(
            "PlayerController",
            "MediaSession disconnected (wasActive=$wasActive); scheduling reconnect",
        )
        connectController(delayMs = 500L)
    }

    private fun observeController(mc: MediaController) {
        syncRepeatMode(mc)
        mc.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (controller !== mc) return
                val next = preloadedTrack
                if (mediaItem != null && next != null && mediaItem.mediaId == next.song.uniqueKey) {
                    failover.reset()
                    updateListeningClock(false, null, forcePersist = true)
                    listening.bind(next.actualSong, next.localMatch != null, next.stream.isPreview)
                    preloadedTrack = null
                    preloadedForSongKey = null
                    preloadJob?.cancel()
                    preloadJob = null
                    activeQuality = next.quality
                    activeExplicitQuality = null
                    activePlaybackUri = next.playUri
                    manualLyricRequest++
                    streamRefreshAttempted = false
                    autoSkipCount = 0
                    heartQueue?.skippedInARow = 0
                    val nextOffset = repository.getLyricOffsetMs(next.song.uniqueKey)
                    val nextHasOverride = repository.getLyricOverride(next.song.uniqueKey) != null
                    _state.update { st ->
                        val idx = st.queue.indexOfFirst { it.uniqueKey == next.song.uniqueKey }
                            .takeIf { it >= 0 } ?: st.currentIndex
                        st.copy(
                            currentSong = next.song,
                            selectedSourceSong = null,
                            actualSong = next.actualSong,
                            resolvedStream = next.stream,
                            activeQuality = next.quality,
                            currentIndex = idx,
                            isResolving = false,
                            isPlaying = mc.isPlaying,
                            playRequested = mc.playWhenReady && mc.playerError == null,
                            isBuffering = mc.playWhenReady && mc.playbackState == Player.STATE_BUFFERING,
                            positionMs = mc.currentPosition.coerceAtLeast(0L),
                            durationMs = mc.duration.takeIf { it > 0L } ?: (next.actualSong.duration * 1000L),
                            lyrics = ParsedLyrics(),
                            isLoadingLyrics = true,
                            lyricOffsetMs = nextOffset,
                            hasCustomLyricOverride = nextHasOverride,
                            isPlayingOfflineLocal = next.localMatch != null || next.song.isLocal,
                            statusNotice = next.notice,
                            errorMessage = "",
                        )
                    }
                    if (mc.currentMediaItemIndex > 0) {
                        mc.removeMediaItems(0, mc.currentMediaItemIndex)
                    }
                    val cfSec = repository.settings.value.crossfadeDurationSec
                    if (cfSec > 0 || repository.settings.value.smoothFadeEnabled) {
                        val fadeInMs = if (cfSec > 0) (cfSec * 450L).coerceIn(400L, 2000L) else 260L
                        fadeVolume(mc, from = mc.volume.coerceIn(0.05f, 0.35f), to = 1f, durationMs = fadeInMs)
                    } else if (mc.volume < 0.99f) {
                        mc.volume = 1f
                    }
                    syncRepeatMode(mc)
                    updateListeningClock(isPlaying = mc.isPlaying, sourceId = next.actualSong.source)
                    recordStartedPlayback(mc)
                    loadLyrics(PlaybackLyricSource(next.song.uniqueKey, next.actualSong, next.localMatch))
                    persistPlaybackStateAsync()
                    maybeRefillHeartQueue()
                    Log.i("PlayerController", "Gapless transition to ${next.song.name} (reason=$reason)")
                    updateBufferingWatch(mc)
                    return
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && matchesCurrentSong(mc)) {
                    failover.reset()
                    updateListeningClock(false, null, forcePersist = true)
                    updateListeningClock(mc.isPlaying, _state.value.currentSong?.source)
                    streamRefreshAttempted = false
                    syncControllerState(mc)
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (controller !== mc || reason != Player.DISCONTINUITY_REASON_SEEK) return
                failover.cancelWatch()
                updateBufferingWatch(mc)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (controller !== mc) return
                if (matchesCurrentSong(mc)) {
                    syncControllerState(mc)
                    updateListeningClock(
                        isPlaying = isPlaying,
                        sourceId = _state.value.currentSong?.source,
                        forcePersist = !isPlaying,
                    )
                    if (isPlaying) {
                        heartQueue?.skippedInARow = 0
                        autoSkipCount = 0
                        tickerWake.trySend(Unit)
                    }
                } else if (!isPlaying) {
                    updateListeningClock(isPlaying = false, sourceId = _state.value.currentSong?.source, forcePersist = true)
                    _state.update { it.copy(isPlaying = false) }
                }
                if (!isPlaying) persistPlaybackStateAsync()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (controller !== mc) return
                val label = when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "user_request"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio_focus_loss"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "audio_becoming_noisy"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "remote"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "end_of_media_item"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "suppressed_too_long"
                    else -> "unknown"
                }
                Log.d("PlayerController", "playWhenReady=$playWhenReady reason=$label($reason)")
                if (!playWhenReady) cancelPendingPlayback()
                if (matchesCurrentSong(mc)) syncControllerState(mc)
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (controller !== mc) return
                val label = when (playbackSuppressionReason) {
                    Player.PLAYBACK_SUPPRESSION_REASON_NONE -> "none"
                    Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> "transient_audio_focus_loss"
                    Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT -> "unsuitable_audio_output"
                    else -> "unknown"
                }
                Log.d("PlayerController", "playbackSuppression=$label($playbackSuppressionReason)")
                updateBufferingWatch(mc)
                // Do not abort an in-flight track transition on brief transient focus loss (e.g. notification tone).
                if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT) {
                    cancelPendingPlayback()
                } else if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    matchesCurrentSong(mc) && mc.playbackState == Player.STATE_ENDED &&
                    !_state.value.isResolving && wantsPlayback(mc)
                ) {
                    handleTrackEnded()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (controller !== mc) return
                Log.d("PlayerController", "playbackState=$playbackState")
                if (playbackState == Player.STATE_IDLE && mc.playerError == null) {
                    // Stop may leave playWhenReady unchanged.
                    cancelPendingPlayback()
                }
                if (!matchesCurrentSong(mc)) return
                // A refreshed stream that reaches READY earns one new recovery attempt.
                if (playbackState == Player.STATE_READY) streamRefreshAttempted = false
                syncControllerState(mc)
                if (playbackState == Player.STATE_ENDED && !_state.value.isResolving && wantsPlayback(mc)) {
                    handleTrackEnded()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (controller !== mc) return
                failover.cancelWatch()
                Log.w("PlayerController", "Playback error: ${error.errorCodeName} (${error.errorCode})")
                val current = _state.value.currentSong ?: return
                com.gomusicdl.android.data.DiagnosticLogger.warn(
                    "PlayerController",
                    "Playback error on [${current.source}] ${current.name}: ${error.errorCodeName}(${error.errorCode})",
                    error.cause ?: error,
                )
                // The previous session item may still report events while the next song resolves.
                if (_state.value.isResolving || !matchesCurrentSong(mc)) return
                val position = mc.currentPosition.takeIf { it > 0L } ?: _state.value.positionMs
                val duration = mc.duration.takeIf { it > 0L } ?: _state.value.durationMs
                if (isNearEndPlaybackError(error.errorCode, position, duration, wantsPlayback(mc))) {
                    Log.i("PlayerController", "Near-end error ${error.errorCodeName} at ${position}/${duration}ms; advancing")
                    com.gomusicdl.android.data.DiagnosticLogger.info(
                        "PlayerController",
                        "Near-end error ${error.errorCodeName} at ${position}/${duration}ms -> auto advancing",
                    )
                    handleTrackEnded()
                    return
                }
                if (shouldRefreshStream(activePlaybackUri, error.errorCode, wantsPlayback(mc), streamRefreshAttempted)) {
                    streamRefreshAttempted = true
                    _state.update { it.copy(
                        isPlaying = false, isBuffering = false, isResolving = true, playRequested = true,
                        positionMs = position, statusNotice = "正在重新连接音源…", errorMessage = "",
                    ) }
                    Log.i("PlayerController", "Refreshing stream at ${position}ms")
                    com.gomusicdl.android.data.DiagnosticLogger.info(
                        "PlayerController",
                        "Refreshing expired/broken stream for [${current.source}] ${current.name} at ${position}ms",
                    )
                    resolveAndStart(
                        current, activeExplicitQuality, position,
                        refresh = true,
                    )
                    return
                }
                if (wantsPlayback(mc) && skipUnavailableHeartTrack(current)) return
                _state.update { it.copy(
                    isPlaying = false, playRequested = false, isBuffering = false,
                    positionMs = position, statusNotice = "", errorMessage = playbackErrorMessage(error),
                ) }
                persistPlaybackStateAsync()
            }
        })
        if (matchesCurrentSong(mc)) {
            syncControllerState(mc)
            mc.playerError?.let { error -> _state.update { it.copy(errorMessage = playbackErrorMessage(error)) } }
        }
    }

    private fun syncRepeatMode(mc: MediaController? = controller) {
        val st = _state.value
        val target = st.repeatMode
        if (mc != null && mc.isConnected && mc.repeatMode != target) {
            mc.repeatMode = target
        }
    }

    private fun invalidatePreloadedNext(clearFromPlayer: Boolean = true) {
        preloadJob?.cancel()
        preloadJob = null
        preloadedTrack = null
        preloadedForSongKey = null
        if (clearFromPlayer) {
            controller?.takeIf { it.isConnected && matchesCurrentSong(it) }?.let { mc ->
                val nextSlot = mc.currentMediaItemIndex + 1
                if (mc.mediaItemCount > nextSlot) {
                    mc.removeMediaItems(nextSlot, mc.mediaItemCount)
                }
            }
        }
    }

    internal fun shouldKeepForegroundForTransition(): Boolean {
        val st = _state.value
        return st.playRequested && (st.isResolving || heartQueue?.waitingToAdvance == true)
    }

    internal fun willAutoAdvanceOnTrackEnd(): Boolean {
        val st = _state.value
        val session = heartQueue
        val heartCanAdvance = session != null && (
            st.heartLoading ||
                st.currentIndex + 1 in st.queue.indices ||
                (st.currentSong != null && session.requestedSeed != st.currentSong.uniqueKey)
            )
        return shouldKeepForegroundOnTrackEnd(
            playMode = st.playMode,
            queueSize = st.queue.size,
            currentIndex = st.currentIndex,
            heartCanAdvance = heartCanAdvance,
            sleepAfterCurrentTrack = st.sleepAfterCurrentTrack,
        )
    }

    private fun matchesCurrentSong(mc: MediaController): Boolean {
        val key = _state.value.currentSong?.uniqueKey ?: return false
        return key == mc.currentMediaItem?.mediaId
    }

    private fun wantsPlayback(mc: MediaController): Boolean =
        mc.playWhenReady && mc.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    private fun recordStartedPlayback(mc: MediaController) {
        val state = _state.value
        val song = state.currentSong ?: return
        if (state.isResolving || mc.playerError != null || controller !== mc) return
        if (recentPlays.started(song.uniqueKey, mc.currentMediaItem?.mediaId, mc.isPlaying)) {
            repository.recordPlayed(song)
        }
    }

    private fun syncControllerState(mc: MediaController) {
        recordStartedPlayback(mc)
        val position = mc.currentPosition.coerceAtLeast(0L)
        val duration = mc.duration
        _state.update {
            it.copy(
                isPlaying = mc.isPlaying,
                playRequested = if (it.isResolving) startAfterResolve else mc.playWhenReady &&
                    mc.playerError == null && mc.playbackState != Player.STATE_IDLE && mc.playbackState != Player.STATE_ENDED,
                isBuffering = mc.playWhenReady && mc.playbackState == Player.STATE_BUFFERING,
                positionMs = if (it.isResolving || mc.playerError != null) it.positionMs else position,
                durationMs = if (it.isResolving || duration <= 0L) it.durationMs else duration,
            )
        }
        updateBufferingWatch(mc)
    }

    private fun updateBufferingWatch(mc: MediaController) {
        val state = _state.value
        val owner = state.currentSong
        if (owner == null || state.isResolving || !state.isBuffering || !wantsPlayback(mc) ||
            mc.playerError != null || !matchesCurrentSong(mc) || !state.allowsStreamFailover(repository.settings.value, activePlaybackUri)
        ) {
            failover.cancelWatch()
            return
        }
        val generation = playbackIntentGeneration
        val uri = activePlaybackUri
        val position = mc.currentPosition.coerceAtLeast(0L)
        failover.watchBuffering(
            scope,
            positionMs = position,
            stillStalled = {
                controller === mc && mc.isConnected && generation == playbackIntentGeneration &&
                    !_state.value.isResolving && matchesCurrentSong(mc) && activePlaybackUri == uri &&
                    mc.playerError == null && wantsPlayback(mc) && mc.playbackState == Player.STATE_BUFFERING &&
                    mc.currentPosition.coerceAtLeast(0L) == position &&
                    _state.value.allowsStreamFailover(repository.settings.value, uri)
            },
            find = {
                val transport = NetworkQualityPolicy.detectTransport(context)
                if (transport == NetworkTransport.OFFLINE) awaitPlaybackNetwork(context)
                val route = NetworkQualityPolicy.detectTransport(context)
                if (route == NetworkTransport.OFFLINE) null else {
                    val quality = NetworkQualityPolicy.effectivePlaybackQuality(repository.settings.value, route, activeExplicitQuality)
                    findReplacement(owner, quality, position)
                }
            },
            switch = { replacement ->
                resolveAndStart(owner, activeExplicitQuality, position, refresh = true, replacement = replacement)
            },
        )
    }

    private suspend fun findReplacement(owner: Song, quality: AudioQuality, positionMs: Long): PlaybackAudio? {
        val state = _state.value
        val uri = activePlaybackUri ?: return null
        val current = state.actualSong ?: owner
        val duration = state.durationMs.takeIf { it > 0L } ?: current.duration * 1000L
        if (!failover.canSwitch || (duration > 0L && duration - positionMs <= NEAR_END_ERROR_WINDOW_MS)) return null
        val (actual, stream) = aggregator.resolvePlaybackReplacement(
            owner, quality, failover.excludedSources(current.source), failover.excludedUrls(uri), duration, positionMs,
        ) ?: return null
        val latest = _state.value
        if (!latest.allowsStreamFailover(repository.settings.value, uri) || activePlaybackUri != uri) return null
        val resumeMs = if (latest.isResolving) latest.positionMs else positionMs
        if (!canResumeReplacement(resumeMs, duration, actual.duration * 1000L)) return null
        return PlaybackAudio(actual, stream)
    }

    private fun playbackErrorMessage(error: PlaybackException): String =
        "播放出错：${error.errorCodeName}"

    private fun cancelPendingPlayback() {
        failover.cancelWatch()
        playbackIntentGeneration++
        heartQueue?.waitingToAdvance = false
        startAfterResolve = false
        invalidatePreloadedNext(clearFromPlayer = false)
        if (_state.value.isResolving) {
            resolveJob?.cancel()
            _state.update { it.copy(isResolving = false, playRequested = false, isLoadingLyrics = lyricLoader.isLoading, statusNotice = "") }
        }
    }

    // System media controls call the session player directly, including when no UI is open.
    internal fun onSessionPauseRequested() {
        if (_state.value.isResolving || heartQueue?.waitingToAdvance == true) cancelPendingPlayback()
    }

    internal fun hasRestorableSong(): Boolean = _state.value.currentSong != null

    internal fun isResolving(): Boolean = _state.value.isResolving

    internal fun onSessionPlayRequested() {
        val st = _state.value
        val song = st.currentSong ?: return
        if (st.isResolving) {
            startAfterResolve = true
            _state.update { it.copy(playRequested = true) }
            return
        }
        streamRefreshAttempted = false
        val resumePos = when {
            pendingResumeSongKey == song.uniqueKey -> pendingResumePositionMs
            controller?.playbackState == Player.STATE_ENDED -> 0L
            else -> st.positionMs
        }
        playSong(song, st.queue, startPositionMs = resumePos)
    }

    private fun cancelVolumeFade(restoreFull: Boolean = false) {
        volumeFadeJob?.cancel()
        volumeFadeJob = null
        if (restoreFull) {
            controller?.takeIf { it.isConnected }?.let { mc ->
                if (mc.volume < 0.99f) mc.volume = 1f
            }
        }
    }

    private fun fadeVolume(
        mc: MediaController,
        from: Float,
        to: Float,
        durationMs: Long,
        onFinished: () -> Unit = {},
    ) {
        volumeFadeJob?.cancel()
        if (durationMs <= 20L) {
            if (mc.isConnected) mc.volume = to.coerceIn(0f, 1f)
            onFinished()
            return
        }
        volumeFadeJob = scope.launch {
            val steps = (durationMs / 20L).toInt().coerceIn(4, 90)
            val stepDelay = (durationMs / steps).coerceAtLeast(16L)
            if (mc.isConnected) mc.volume = from.coerceIn(0f, 1f)
            for (i in 1..steps) {
                delay(stepDelay)
                if (controller !== mc || !mc.isConnected) return@launch
                val t = i.toFloat() / steps.toFloat()
                mc.volume = (from + (to - from) * t).coerceIn(0f, 1f)
            }
            if (controller === mc && mc.isConnected) {
                mc.volume = to.coerceIn(0f, 1f)
                onFinished()
            }
        }
    }

    internal fun pauseForExternalPlayback() {
        invalidatePreloadedNext()
        pausePlayback()
    }

    internal fun onAccountsChanged(sourceId: String? = null) {
        // The next MediaItem may already be queued inside Media3 with a guest or old account URL.
        invalidatePreloadedNext()
        val st = _state.value
        val song = st.currentSong ?: return
        if ((st.selectedSourceSong ?: song).isLocal || (st.isPlayingOfflineLocal && !st.isResolving)) return
        if (!st.isResolving && (st.resolvedStream == null ||
                (sourceId != null && sourceId != song.source && sourceId != listening.boundSourceId))
        ) return
        val play = if (st.isResolving) startAfterResolve else st.playRequested || st.isPlaying
        val quality = if (st.isResolving) resolvingExplicitQuality else activeExplicitQuality
        // A trial clip can start part-way into a recording, so its position cannot be reused.
        val resume = if (st.resolvedStream?.isPreview == true) 0L else st.positionMs
        updateListeningClock(false, null, forcePersist = true)
        cancelPendingPlayback()
        cancelVolumeFade(restoreFull = true)
        activePlaybackUri = null
        controller?.takeIf { it.isConnected }?.clearMediaItems()
        _state.update {
            it.copy(
                resolvedStream = null, actualSong = null, isPlaying = false, isBuffering = false, isResolving = play,
                playRequested = play, positionMs = resume,
                statusNotice = if (play) "正在重新检查可用音质…" else "账号已变更，下次播放时重新获取音源",
            )
        }
        if (play) {
            resolveAndStart(song, quality, resume)
        } else {
            pendingResumeSongKey = song.uniqueKey
            pendingResumePositionMs = resume
        }
    }

    private fun pausePlayback(withFade: Boolean = false) {
        updateListeningClock(isPlaying = false, sourceId = _state.value.currentSong?.source, forcePersist = true)
        cancelPendingPlayback()
        val mc = controller?.takeIf { it.isConnected }
        if (mc != null) {
            if (withFade && repository.settings.value.smoothFadeEnabled && mc.isPlaying) {
                _state.update { it.copy(playRequested = false) }
                val startVol = mc.volume.coerceIn(0.05f, 1f)
                fadeVolume(mc, from = startVol, to = 0f, durationMs = 240L) {
                    mc.pause()
                    mc.volume = 1f
                    if (matchesCurrentSong(mc)) syncControllerState(mc)
                    persistPlaybackStateAsync()
                }
                return
            }
            cancelVolumeFade(restoreFull = true)
            mc.pause()
            if (matchesCurrentSong(mc)) syncControllerState(mc)
        } else {
            cancelVolumeFade(restoreFull = false)
        }
        persistPlaybackStateAsync()
    }

    private fun startProgressTicker() {
        scope.launch {
            while (isActive) {
                val mc = controller
                val st = _state.value
                var remainingMs = -1L
                var envelopeActive = false
                if (mc != null && mc.isConnected && mc.playerError == null && st.currentSong != null && !st.isResolving && matchesCurrentSong(mc)) {
                    val pos = mc.currentPosition.coerceAtLeast(0L)
                    if (st.isBuffering && st.positionMs != pos) updateBufferingWatch(mc)
                    val dur = mc.duration.takeIf { it > 0 } ?: ((st.actualSong ?: st.currentSong).duration * 1000L)
                    if (dur > 0L) remainingMs = (dur - pos).coerceAtLeast(0L)
                    if (st.positionMs != pos || st.durationMs != dur) {
                        _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    }
                    if (st.isPlaying) {
                        updateListeningClock(isPlaying = true, sourceId = st.currentSong.source)
                        maybePreloadNextTrack(mc, st, pos, dur)

                        // Smooth fade-out envelope during final 10s of sleep timer or crossfade track tail
                        if (volumeFadeJob?.isActive != true) {
                            val settings = repository.settings.value
                            val sleepRemaining = if (st.sleepTimerEndMs > 0L) {
                                (st.sleepTimerEndMs - System.currentTimeMillis()).coerceAtLeast(0L)
                            } else 0L
                            val isRepeating = st.repeatMode == Player.REPEAT_MODE_ONE
                            val envVol = computePlaybackEnvelopeVolume(
                                positionMs = pos,
                                durationMs = dur,
                                crossfadeSec = settings.crossfadeDurationSec,
                                sleepTimerRemainingMs = sleepRemaining,
                                isRepeatingSameTrack = isRepeating,
                            )
                            if (envVol < 0.995f) {
                                envelopeActive = true
                                mc.volume = envVol
                            } else if (mc.volume < 0.99f) {
                                mc.volume = 1f
                            }
                        }
                    } else {
                        updateListeningClock(isPlaying = false, sourceId = st.currentSong.source)
                    }
                    val now = System.currentTimeMillis()
                    if (st.isPlaying && !st.outsideQueue && now - lastPersistMs >= 5000L) {
                        lastPersistMs = now
                        repository.savePlaybackPosition(st.currentSong.uniqueKey, pos)
                    }
                }
                val interactive = powerManager?.isInteractive != false
                val baseInterval = progressTickerIntervalMs(st.isPlaying, isHighFreqNeeded, interactive, remainingMs)
                val interval = if (envelopeActive) minOf(baseInterval, 120L) else baseInterval
                withTimeoutOrNull(interval) { tickerWake.receive() }
            }
        }
    }

    private fun maybePreloadNextTrack(mc: MediaController, st: PlaybackUiState, posMs: Long, durMs: Long) {
        val current = st.currentSong ?: return
        if (st.sleepAfterCurrentTrack) return
        if (st.repeatMode != Player.REPEAT_MODE_OFF) return
        if (preloadJob?.isActive == true || preloadedForSongKey == current.uniqueKey) return
        if (durMs <= 0L || durMs - posMs > 25_000L) return

        val candidate = selectNextPreloadSong(st) ?: return
        if (candidate.uniqueKey == current.uniqueKey) return

        preloadedForSongKey = current.uniqueKey
        val intentGen = playbackIntentGeneration
        val sourceKey = current.uniqueKey
        preloadJob = scope.launch {
            val settings = repository.settings.value
            val transport = NetworkQualityPolicy.detectTransport(context)
            val quality = NetworkQualityPolicy.effectivePlaybackQuality(settings, transport, explicitQuality = null)

            val resolvedPair = st.sourceRequest(candidate, settings).resolveAudio(
                findDownload = { findDownloadForPlayback(it, settings) },
                resolveStream = { recording, allowFallback ->
                    runCatching { aggregator.resolveStream(recording, quality, allowFallback) }.getOrNull()
                },
            )
            ensureActive()
            if (resolvedPair == null || (resolvedPair.stream.isPreview && candidate.uniqueKey in heartQueue?.recommendations.orEmpty())) {
                return@launch
            }
            val (actualSong, stream, localMatch) = resolvedPair
            val notice = buildList {
                if (localMatch != null) add("已命中本地离线文件（零流量）")
                if (actualSong.source != candidate.source) add("已自动换源至 ${actualSong.sourceEnum().shortName}")
                if (stream.isPreview) add("当前为试听片段")
            }.joinToString(" · ")

            var playUri = stream.url
            val isEncrypted = stream.encryptedMode.isNotEmpty() && stream.decryptKey.isNotEmpty()
            if (isEncrypted) {
                val cachedPath = decryptStreamToCache(actualSong, stream) ?: return@launch
                playUri = Uri.fromFile(cachedPath).toString()
            }
            ensureActive()
            if (playUri.startsWith("http")) {
                AudioCacheManager.registerStreamHeaders(playUri, stream.headers)
            }

            val latest = _state.value
            val activeMc = controller
            if (intentGen != playbackIntentGeneration ||
                latest.currentSong?.uniqueKey != sourceKey ||
                latest.isResolving ||
                latest.sleepAfterCurrentTrack ||
                latest.repeatMode != Player.REPEAT_MODE_OFF ||
                activeMc == null || activeMc !== mc || !activeMc.isConnected || !matchesCurrentSong(activeMc)
            ) {
                return@launch
            }

            val nextItem = buildMediaItem(candidate, actualSong, stream, playUri, isEncrypted)
            preloadedTrack = PreloadedTrack(
                song = candidate,
                actualSong = actualSong,
                stream = stream,
                playUri = playUri,
                notice = notice,
                quality = quality,
                mediaItem = nextItem,
                localMatch = localMatch,
            )
            val nextSlot = activeMc.currentMediaItemIndex + 1
            if (activeMc.mediaItemCount > nextSlot) {
                activeMc.removeMediaItems(nextSlot, activeMc.mediaItemCount)
            }
            activeMc.addMediaItem(nextItem)
            Log.d("PlayerController", "Preloaded next track for gapless transition: ${candidate.name}")
        }
    }

    private fun selectNextPreloadSong(st: PlaybackUiState): Song? {
        if (st.queue.isEmpty()) return null
        return when (st.playMode) {
            PlayMode.SINGLE -> null
            PlayMode.ORDER -> st.queue.getOrNull((st.currentIndex + 1) % st.queue.size)
            PlayMode.SHUFFLE -> if (st.queue.size > 1) {
                var r = Random.nextInt(st.queue.size)
                if (r == st.currentIndex) r = (r + 1) % st.queue.size
                st.queue.getOrNull(r)
            } else null
            PlayMode.HEART -> {
                val session = heartQueue ?: return null
                if (st.heartLoading && !session.appliedRecommendations &&
                    st.queue.getOrNull(st.currentIndex + 1)?.uniqueKey !in session.preferredNext
                ) {
                    null
                } else {
                    st.queue.getOrNull(st.currentIndex + 1)
                }
            }
        }
    }

    fun playSong(
        song: Song,
        newQueue: List<Song>? = null,
        quality: AudioQuality? = null,
        startPositionMs: Long = 0L,
    ) {
        playSongInternal(song, newQueue, quality, startPositionMs, fromAutoAdvance = false)
    }

    private fun playSongInternal(
        song: Song,
        newQueue: List<Song>? = null,
        explicitQuality: AudioQuality? = null,
        startPositionMs: Long = 0L,
        fromAutoAdvance: Boolean = false,
        chosenSource: Song? = null,
    ) {
        controller?.takeUnless { it.isConnected }?.let(::onControllerDisconnected)
        invalidatePreloadedNext(clearFromPlayer = true)
        cancelVolumeFade(restoreFull = true)
        if (!fromAutoAdvance) autoSkipCount = 0
        val st = _state.value
        val sameEntry = st.currentSong?.uniqueKey == song.uniqueKey
        val retainRecording = sameEntry && chosenSource == null
        val selection = st.selectionFor(song, chosenSource)
        val preserveQueue = chosenSource != null || (sameEntry && (st.outsideQueue || selection != null) &&
            (newQueue == null || newQueue == st.queue))
        val existing = if (preserveQueue) st.queueForSourceSelection(song) else null
        val staysInHeart = heartQueue != null && (newQueue == null || newQueue == st.queue) &&
            st.queue.any { it.uniqueKey == song.uniqueKey }
        if (staysInHeart) {
            heartQueue?.waitingToAdvance = false
        } else if (heartQueue != null) {
            setPlayMode(heartQueue?.previousMode ?: PlayMode.ORDER)
        }
        val currentQueue = _state.value.queue
        val queue = when {
            existing != null -> existing.queue
            !newQueue.isNullOrEmpty() -> newQueue
            currentQueue.any { it.uniqueKey == song.uniqueKey } -> currentQueue
            else -> listOf(song) + currentQueue
        }
        val idx = existing?.currentIndex ?: queue.indexOfFirst { it.uniqueKey == song.uniqueKey }.coerceAtLeast(0)
        pendingResumeSongKey = null
        pendingResumePositionMs = 0L
        if (!retainRecording) {
            manualLyricRequest++
            lyricLoader.cancel()
        }
        val savedOffset = repository.getLyricOffsetMs(song.uniqueKey)
        val hasOverride = repository.getLyricOverride(song.uniqueKey) != null

        _state.update {
            it.copy(
                currentSong = song,
                selectedSourceSong = selection,
                actualSong = if (retainRecording) it.actualSong else null,
                resolvedStream = if (retainRecording) it.resolvedStream else null,
                queue = queue,
                currentIndex = idx,
                isResolving = true,
                playRequested = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = (selection ?: song).duration * 1000L,
                lyrics = if (retainRecording) it.lyrics else ParsedLyrics(),
                isLoadingLyrics = !retainRecording || it.lyrics.isEmpty,
                lyricOffsetMs = savedOffset,
                hasCustomLyricOverride = hasOverride,
                isPlayingOfflineLocal = (selection ?: song).isLocal,
                statusNotice = "",
                errorMessage = "",
            )
        }
        syncRepeatMode()
        if (!sameEntry || (chosenSource == null && startPositionMs == 0L)) recentPlays.newSelection()
        persistPlaybackStateAsync()
        resolveAndStart(song, explicitQuality, startPositionMs, fromAutoAdvance = fromAutoAdvance)
    }

    fun playAtIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        playSong(q[index], q)
    }

    fun addToQueueNext(song: Song) {
        _state.update { st ->
            if (st.currentSong?.uniqueKey == song.uniqueKey) return@update st
            if (heartQueue?.preferredNext?.add(song.uniqueKey) == true) heartQueue?.recommendations?.remove(song.uniqueKey)
            val list = st.queue.filterNot { it.uniqueKey == song.uniqueKey }.toMutableList()
            val currentIdx = list.indexOfFirst { it.uniqueKey == st.currentSong?.uniqueKey }
            list.add((currentIdx + 1).coerceIn(0, list.size), song)
            st.copy(queue = list, currentIndex = currentIdx, statusNotice = "已添加到下一首播放")
        }
        invalidatePreloadedNext(clearFromPlayer = true)
        syncRepeatMode()
        persistPlaybackStateAsync()
    }

    fun addBatchToQueueNext(songs: List<Song>): Int {
        val currentKey = _state.value.currentSong?.uniqueKey
        val distinct = songs.distinctBy { it.uniqueKey }.filter { it.uniqueKey != currentKey }
        if (distinct.isEmpty()) return 0
        val keys = distinct.mapTo(HashSet()) { it.uniqueKey }
        _state.update { st ->
            distinct.forEach { s ->
                if (heartQueue?.preferredNext?.add(s.uniqueKey) == true) {
                    heartQueue?.recommendations?.remove(s.uniqueKey)
                }
            }
            val list = st.queue.filterNot { it.uniqueKey in keys }.toMutableList()
            val currentIdx = list.indexOfFirst { it.uniqueKey == st.currentSong?.uniqueKey }
            list.addAll((currentIdx + 1).coerceIn(0, list.size), distinct)
            st.copy(queue = list, currentIndex = currentIdx, statusNotice = "已将 ${distinct.size} 首添加到下一首播放")
        }
        invalidatePreloadedNext(clearFromPlayer = true)
        syncRepeatMode()
        persistPlaybackStateAsync()
        return distinct.size
    }

    fun removeFromQueue(index: Int) {
        _state.update { st ->
            if (index !in st.queue.indices || (heartQueue != null && index == st.currentIndex)) return@update st
            val list = st.queue.toMutableList()
            val removed = list.removeAt(index)
            heartQueue?.preferredNext?.remove(removed.uniqueKey)
            val newIdx = when {
                list.isEmpty() -> -1
                index < st.currentIndex -> st.currentIndex - 1
                index == st.currentIndex -> st.currentIndex.coerceAtMost(list.lastIndex)
                else -> st.currentIndex
            }
            st.copy(queue = list, currentIndex = newIdx)
        }
        invalidatePreloadedNext(clearFromPlayer = true)
        syncRepeatMode()
        persistPlaybackStateAsync()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val current = _state.value
        if (fromIndex !in current.queue.indices || toIndex !in current.queue.indices || fromIndex == toIndex) return
        val reordered = movePlaybackQueueItem(
            queue = current.queue,
            currentIndex = current.currentIndex,
            fromIndex = fromIndex,
            toIndex = toIndex,
        )
        _state.update {
            it.copy(
                queue = reordered.queue,
                currentIndex = reordered.currentIndex,
            )
        }
        invalidatePreloadedNext(clearFromPlayer = true)
        syncRepeatMode()
        persistPlaybackStateAsync()
    }

    fun moveQueueItemToTop(index: Int) {
        moveQueueItem(fromIndex = index, toIndex = 0)
    }

    fun sortQueue(order: PlaylistSortOrder) {
        val current = _state.value
        if (current.queue.size <= 1 || order == PlaylistSortOrder.DEFAULT) return
        val sorted = sortPlaybackQueue(
            queue = current.queue,
            currentIndex = current.currentIndex,
            order = order,
        )
        _state.update {
            it.copy(
                queue = sorted.queue,
                currentIndex = sorted.currentIndex,
            )
        }
        invalidatePreloadedNext(clearFromPlayer = true)
        syncRepeatMode()
        persistPlaybackStateAsync()
    }

    fun removeSongsFromQueue(songKeys: Set<String>): Int {
        if (songKeys.isEmpty()) return 0
        val current = _state.value
        val pruned = prunePlaybackQueue(
            queue = current.queue,
            currentIndex = current.currentIndex,
            currentSong = current.currentSong,
            removeKeys = songKeys,
        )
        if (pruned.removedCount == 0 && !pruned.currentSongRemoved) return 0

        songKeys.forEach { key -> heartQueue?.preferredNext?.remove(key) }

        if (pruned.currentSongRemoved) {
            if (pruned.queue.isEmpty()) {
                clearQueue()
                return pruned.removedCount.coerceAtLeast(1)
            }
            heartQueue?.let { setPlayMode(it.previousMode) }
            cancelPendingPlayback()
            manualLyricRequest++
            lyricLoader.cancel()
            activePlaybackUri = null
            pendingResumeSongKey = pruned.currentSong?.uniqueKey
            pendingResumePositionMs = 0L
            controller?.takeIf { it.isConnected }?.let { mc ->
                mc.pause()
                mc.stop()
                mc.clearMediaItems()
            }
            _state.update {
                it.copy(
                    currentSong = pruned.currentSong,
                    selectedSourceSong = null,
                    actualSong = null,
                    resolvedStream = null,
                    queue = pruned.queue,
                    currentIndex = pruned.currentIndex,
                    isPlaying = false,
                    playRequested = false,
                    isResolving = false,
                    isBuffering = false,
                    positionMs = 0L,
                    durationMs = (pruned.currentSong?.duration ?: 0) * 1000L,
                    lyrics = ParsedLyrics(),
                    isLoadingLyrics = false,
                    isPlayingOfflineLocal = false,
                    errorMessage = "",
                )
            }
        } else {
            _state.update {
                it.copy(
                    queue = pruned.queue,
                    currentIndex = pruned.currentIndex,
                )
            }
            invalidatePreloadedNext(clearFromPlayer = true)
        }
        syncRepeatMode()
        persistPlaybackStateAsync()
        return pruned.removedCount.coerceAtLeast(if (pruned.currentSongRemoved) 1 else 0)
    }

    fun clearQueue() {
        heartQueue?.let { setPlayMode(it.previousMode) }
        cancelPendingPlayback()
        manualLyricRequest++
        lyricLoader.cancel()
        pendingResumeSongKey = null
        pendingResumePositionMs = 0L
        controller?.takeIf { it.isConnected }?.let { mc ->
            mc.pause()
            mc.stop()
            mc.clearMediaItems()
        }
        _state.update {
            it.copy(
                currentSong = null,
                selectedSourceSong = null,
                actualSong = null,
                resolvedStream = null,
                queue = emptyList(),
                currentIndex = -1,
                isPlaying = false,
                playRequested = false,
                isResolving = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                lyrics = ParsedLyrics(),
                isLoadingLyrics = false,
            )
        }
        persistPlaybackStateAsync()
    }

    @OptIn(UnstableApi::class)
    private fun buildMediaItem(
        song: Song,
        actualSong: Song,
        stream: ResolvedStream,
        playUri: String,
        isEncrypted: Boolean,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(song.name)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .apply {
                if (song.cover.isNotBlank()) setArtworkUri(Uri.parse(song.cover))
            }
            .build()

        val isHls = stream.ext.equals("m3u8", ignoreCase = true) ||
            playUri.contains(".m3u8", ignoreCase = true)

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(playUri)
            .setMediaId(song.uniqueKey)
            .setMediaMetadata(metadata)

        if (isHls) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }

        // Attach deterministic cache key only for single-file non-encrypted HTTP streams.
        // HLS (.m3u8) fetches a manifest plus multiple media segments, so a shared customCacheKey would collide.
        if (!isHls && !isEncrypted && !stream.isPreview && playUri.startsWith("http")) {
            mediaItemBuilder.setCustomCacheKey(
                AudioCacheManager.buildCacheKey(actualSong, stream.ext, stream.bitrate)
            )
        }
        return mediaItemBuilder.build()
    }

    private suspend fun findDownloadForPlayback(song: Song, settings: AppSettings) = withContext(Dispatchers.IO) {
        OfflinePlaybackMatcher.findLocalMatch(context, song, downloadTasksProvider(), settings)
    }

    private fun resolveAndStart(
        song: Song,
        explicitQuality: AudioQuality? = null,
        startPositionMs: Long = 0L,
        playWhenResolved: Boolean = true,
        refresh: Boolean = false,
        fromAutoAdvance: Boolean = false,
        replacement: PlaybackAudio? = null,
    ) {
        resolveJob?.cancel()
        if (refresh) {
            failover.cancelWatch()
            invalidatePreloadedNext(clearFromPlayer = false)
        } else {
            failover.reset()
            streamRefreshAttempted = false
        }
        resolvingExplicitQuality = explicitQuality
        val intentGeneration = ++playbackIntentGeneration
        startAfterResolve = playWhenResolved
        resolveJob = scope.launch {
            if (refresh && replacement == null) awaitPlaybackNetwork(context)
            val settings = repository.settings.value
            val transport = NetworkQualityPolicy.detectTransport(context)
            val quality = NetworkQualityPolicy.effectivePlaybackQuality(settings, transport, explicitQuality)

            val request = _state.value.sourceRequest(song, settings, refresh, explicitQuality)
            val resolveStartedMs = SystemClock.elapsedRealtime()
            // A hard IO failure can precede the buffering timer. Try the same bounded race first;
            // only refresh the failed recording in place if no suitable alternative was found.
            val recover = refresh && _state.value.allowsStreamFailover(settings, activePlaybackUri)
            val alternative = replacement ?: if (recover && transport != NetworkTransport.OFFLINE) {
                findReplacement(song, quality, startPositionMs)
            } else null
            val resolved = alternative ?: request.resolveAudio(
                findDownload = { findDownloadForPlayback(it, settings) },
                resolveStream = { recording, allowFallback ->
                    // Re-selecting AUTO is a new quality request, not a retry pinned to the failed source.
                    aggregator.resolveStream(recording, quality, allowFallback, forceRefresh = refresh || explicitQuality != null)
                        ?.takeUnless { recover && it.second.isPreview }
                },
            )
            ensureActive()
            val resolveMs = SystemClock.elapsedRealtime() - resolveStartedMs
            if (resolved == null || resolveMs >= 1_500L || (quality == AudioQuality.AUTO &&
                    MusicAggregator.streamQualityScore(resolved.stream) < 300)) {
                com.gomusicdl.android.data.DiagnosticLogger.info(
                    "AudioResolve", "${request.recording.sourceEnum().id} -> ${resolved?.song?.sourceEnum()?.id ?: "none"} " +
                        "target=${quality.value} kbps=${resolved?.stream?.bitrate ?: 0} preview=${resolved?.stream?.isPreview} " +
                        "local=${resolved?.localMatch != null || resolved?.song?.isLocal == true} " +
                        "autoSwitch=${request.allowFallback} elapsed=${resolveMs}ms",
                )
            }
            if (resolved == null || (resolved.stream.isPreview && song.uniqueKey in heartQueue?.recommendations.orEmpty())) {
                if (_state.value.selectedSourceSong != null) {
                    reportResolutionFailure("所选的${request.recording.sourceEnum().displayName}音源暂不可用，请重试或选择其他音源")
                    return@launch
                }
                if (startAfterResolve && skipUnavailableHeartTrack(song)) return@launch
                if (fromAutoAdvance && startAfterResolve && skipUnavailableQueueTrack(song, intentGeneration)) return@launch
                reportResolutionFailure(
                    when {
                        transport == NetworkTransport.OFFLINE -> "当前无网络连接，且未命中本地已下载文件"
                        refresh -> "音源连接中断，请检查网络后重试"
                        else -> "未找到可播放音源（可尝试登录账号或手动换源）"
                    }
                )
                return@launch
            }
            val (actualSong, stream, localMatch) = resolved
            val notice = buildList {
                if (localMatch != null) add("已命中本地已下载文件（离线播放）")
                if (alternative != null) add("连接不稳定，已切换至 ${actualSong.sourceEnum().shortName} 续播")
                else if (actualSong.source != song.source && request.allowFallback) add("已自动换源至 ${actualSong.sourceEnum().shortName}")
                if (localMatch == null && explicitQuality == null && settings.separateNetworkQuality && transport == NetworkTransport.CELLULAR) {
                    add("移动网络 · ${quality.label}")
                }
                if (stream.isPreview) add("当前为试听片段")
            }.joinToString(" · ")

            var playUri = stream.url
            val isEncrypted = stream.encryptedMode.isNotEmpty() && stream.decryptKey.isNotEmpty()
            if (isEncrypted) {
                val cachedPath = decryptStreamToCache(actualSong, stream)
                if (cachedPath == null) {
                    reportResolutionFailure("音频解密失败，无法播放加密音源（可登录 VIP 账号或手动换源）")
                    return@launch
                }
                playUri = Uri.fromFile(cachedPath).toString()
            }

            ensureActive()
            if (playUri.startsWith("http")) {
                AudioCacheManager.registerStreamHeaders(playUri, stream.headers)
            }

            val mc = ensureController()
            ensureActive()
            if (intentGeneration != playbackIntentGeneration || _state.value.currentSong?.uniqueKey != song.uniqueKey) return@launch
            if (mc == null) {
                reportResolutionFailure("播放服务连接失败，请重新点击播放")
                connectController(delayMs = 500L)
                return@launch
            }

            val resumeMs = if (refresh && _state.value.isResolving) _state.value.positionMs else startPositionMs
            val mediaItem = buildMediaItem(song, actualSong, stream, playUri, isEncrypted)
            if (alternative != null) {
                val previous = _state.value.actualSong ?: song
                activePlaybackUri?.let { failover.switchedFrom(previous.source, it) }
                streamRefreshAttempted = false
                com.gomusicdl.android.data.DiagnosticLogger.info(
                    "PlayerController", "Stream recovery ${previous.source} -> ${actualSong.source} at ${resumeMs}ms",
                )
            }
            updateListeningClock(false, null, forcePersist = true)
            listening.bind(actualSong, localMatch != null, stream.isPreview)
            // Publish before dispatching commands so an immediate player error is not overwritten.
            val shouldPlay = startAfterResolve
            startAfterResolve = false
            activeQuality = quality
            activeExplicitQuality = explicitQuality
            activePlaybackUri = playUri
            _state.update {
                it.copy(
                    resolvedStream = stream,
                    actualSong = actualSong,
                    activeQuality = quality,
                    isResolving = false,
                    playRequested = shouldPlay,
                    isPlayingOfflineLocal = localMatch != null || actualSong.isLocal,
                    statusNotice = notice,
                    errorMessage = "",
                )
            }
            // Normal play, quality changes and automatic retries all resolve here.
            loadLyrics(PlaybackLyricSource(song.uniqueKey, actualSong, localMatch))
            syncRepeatMode(mc)
            cancelVolumeFade(restoreFull = !settings.smoothFadeEnabled)
            if (!shouldPlay) mc.pause()
            if (resumeMs > 0L) {
                mc.setMediaItem(mediaItem, resumeMs)
            } else {
                mc.setMediaItem(mediaItem)
            }
            mc.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
            mc.prepare()
            if (shouldPlay && intentGeneration == playbackIntentGeneration &&
                controller === mc && mc.isConnected && mc.playerError == null
            ) {
                val useFade = settings.smoothFadeEnabled || (fromAutoAdvance && settings.crossfadeDurationSec > 0)
                if (useFade) {
                    mc.volume = 0.05f
                    mc.play()
                    val fadeMs = if (fromAutoAdvance && settings.crossfadeDurationSec > 0) {
                        (settings.crossfadeDurationSec * 450L).coerceIn(350L, 1800L)
                    } else 300L
                    fadeVolume(mc, from = 0.05f, to = 1f, durationMs = fadeMs)
                } else {
                    if (mc.volume < 0.99f) mc.volume = 1f
                    mc.play()
                }
            }
            if (controller === mc && mc.isConnected && matchesCurrentSong(mc)) syncControllerState(mc)
            maybeRefillHeartQueue()
        }
    }

    private fun skipUnavailableQueueTrack(song: Song, intentGeneration: Long): Boolean {
        val st = _state.value
        val maxSkips = minOf(3, (st.queue.size - 1).coerceAtLeast(0))
        if (st.playMode == PlayMode.SINGLE || st.playMode == PlayMode.HEART || maxSkips <= 0 || autoSkipCount >= maxSkips) {
            return false
        }
        autoSkipCount++
        startAfterResolve = false
        _state.update { it.copy(isResolving = false, statusNotice = "已跳过暂无可播放音源的曲目") }
        scope.launch {
            yield()
            if (intentGeneration == playbackIntentGeneration &&
                _state.value.currentSong?.uniqueKey == song.uniqueKey &&
                !_state.value.isResolving
            ) {
                playNextInternal(fromAutoAdvance = true)
            }
        }
        return true
    }

    private fun reportResolutionFailure(message: String) {
        // A previous stream may still be audible behind the selected song's failed request.
        pausePlayback()
        _state.update { it.copy(isPlaying = false, playRequested = false, isBuffering = false, errorMessage = message) }
    }

    private suspend fun decryptStreamToCache(song: Song, stream: ResolvedStream): File? = withContext(Dispatchers.IO) {
        val rawTemp = File(context.cacheDir, "dec_tmp_${CryptoUtils.md5Hex(song.uniqueKey)}.raw")
        try {
            HttpClientFactory.getResponse(
                url = stream.url,
                headers = stream.headers,
                okHttp = HttpClientFactory.downloadClient,
            ).use { resp ->
                if (resp.code !in 200..299) return@withContext null
                val body = resp.body ?: return@withContext null
                FileOutputStream(rawTemp).use { out -> body.byteStream().copyTo(out, 64 * 1024) }
            }

            val cacheDir = File(context.cacheDir, "decrypted_audio").apply { mkdirs() }
            cacheDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
            val outTemp = File(cacheDir, "${CryptoUtils.md5Hex(song.uniqueKey)}.tmp")

            when (stream.encryptedMode) {
                "migu_z3d" -> CryptoUtils.decryptMiguZ3DFile(rawTemp, outTemp, stream.decryptKey)
                "soda_cenc" -> {
                    if (!CryptoUtils.decryptSodaMp4File(rawTemp, outTemp, stream.decryptKey)) {
                        runCatching { outTemp.delete() }
                        return@withContext null
                    }
                }
                else -> rawTemp.copyTo(outTemp, overwrite = true)
            }

            val ext = CryptoUtils.detectAudioExt(outTemp, stream.ext.ifBlank { "m4a" })
            val finalFile = File(cacheDir, "${CryptoUtils.md5Hex(song.uniqueKey)}.$ext")
            if (finalFile.exists()) finalFile.delete()
            if (!outTemp.renameTo(finalFile)) {
                outTemp.copyTo(finalFile, overwrite = true)
                outTemp.delete()
            }
            finalFile
        } catch (_: Exception) {
            null
        } finally {
            runCatching { rawTemp.delete() }
        }
    }

    private suspend fun ensureController(): MediaController? {
        controller?.let { mc ->
            if (mc.isConnected) return mc
            onControllerDisconnected(mc)
        }
        // Create the deferred in the app scope, not the caller's resolve job. Cancelling a
        // superseded song's await must not cancel the connection shared by its replacement.
        val pending = controllerBuild ?: scope.async(start = CoroutineStart.LAZY) {
            try {
                val token = SessionToken(context, ComponentName(context, MusicPlaybackService::class.java))
                val mc = MediaController.Builder(context, token)
                    .setListener(object : MediaController.Listener {
                        override fun onDisconnected(controller: MediaController) {
                            onControllerDisconnected(controller)
                        }
                    })
                    .buildAsync().await()
                if (mc.isConnected) {
                    controller = mc
                    observeController(mc)
                    mc
                } else {
                    null
                }
            } catch (cancelled: CancellationException) {
                // ListenableFuture cancellation is a connection failure if the scope is still alive.
                ensureActive()
                Log.w("PlayerController", "Media controller connection cancelled")
                null
            } catch (error: Exception) {
                Log.w("PlayerController", "Media controller connection failed: ${error.javaClass.simpleName}")
                null
            } finally {
                controllerBuild = null
            }
        }.also { controllerBuild = it }
        return pending.await()?.takeIf { controller === it && it.isConnected }
    }

    private fun loadLyrics(target: PlaybackLyricSource, delayMs: Long = 0L, force: Boolean = false) {
        val state = _state.value
        if (state.currentSong?.uniqueKey != target.ownerKey) return
        if (!force && lyricLoader.source == target && (lyricLoader.isLoading || !state.lyrics.isEmpty)) return

        val manual = repository.getLyricOverride(target.ownerKey)?.targetSong
        val online = NetworkQualityPolicy.detectTransport(context) != NetworkTransport.OFFLINE
        _state.update {
            it.copy(lyrics = ParsedLyrics(), isLoadingLyrics = true, hasCustomLyricOverride = manual != null)
        }
        lyricLoader.load(target, manual, online, delayMs) { lyrics, translating ->
            _state.update {
                if (it.currentSong?.uniqueKey == target.ownerKey) {
                    it.copy(lyrics = lyrics, isLoadingLyrics = translating)
                } else it
            }
        }
    }

    private suspend fun readLocalLyrics(song: Song, match: LocalAudioMatch?): ParsedLyrics? =
        withContext(Dispatchers.IO) {
            if (match == null) return@withContext LocalMusicScanner.readLocalLyrics(context, song)
            // Public MediaStore paths are display paths. Also look up the app's private LRC copy.
            val displayName = match.path.substringAfterLast('/')
            val fileSong = if (displayName.isBlank()) song else {
                song.copy(extra = song.extra + ("display_name" to displayName))
            }
            LocalMusicScanner.readLocalLyrics(
                context = context,
                song = fileSong,
                localUri = match.uri,
                localFilePath = match.path,
                explicitLyricPath = match.lyricPath,
                extHint = match.ext,
            )
        }

    fun adjustLyricOffsetMs(deltaMs: Long) {
        val song = _state.value.currentSong ?: return
        val next = (_state.value.lyricOffsetMs + deltaMs).coerceIn(-30_000L, 30_000L)
        repository.setLyricOffsetMs(song.uniqueKey, next)
        _state.update { it.copy(lyricOffsetMs = next) }
    }

    fun resetLyricOffset() {
        val song = _state.value.currentSong ?: return
        repository.setLyricOffsetMs(song.uniqueKey, 0L)
        _state.update { it.copy(lyricOffsetMs = 0L) }
    }

    suspend fun applyManualLyricCandidate(candidate: Song): Boolean {
        val current = _state.value.currentSong ?: return false
        val request = ++manualLyricRequest
        val rawFetched = aggregator.getLyricsExact(candidate)
        if (rawFetched.isEmpty || request != manualLyricRequest) return false
        val fetched = if (BilingualLyricTranslator.needsChineseTranslation(rawFetched.lines)) {
            BilingualLyricTranslator.ensureChineseTranslation(rawFetched, cacheId = candidate.uniqueKey)
        } else {
            rawFetched
        }
        if (request != manualLyricRequest || _state.value.currentSong?.uniqueKey != current.uniqueKey) return false
        repository.setLyricOverride(current.uniqueKey, candidate)
        if (_state.value.currentSong?.uniqueKey == current.uniqueKey) {
            lyricLoader.showManual(current, fetched) { displayLyrics ->
                _state.update { if (it.currentSong?.uniqueKey == current.uniqueKey) it.copy(lyrics = displayLyrics) else it }
            }
            _state.update {
                it.copy(
                    isLoadingLyrics = false,
                    hasCustomLyricOverride = true,
                    statusNotice = "已更换歌词：${candidate.name} (${candidate.sourceEnum().shortName})",
                )
            }
        }
        return true
    }

    fun reloadImportedLyrics(ownerKey: String) {
        val song = _state.value.currentSong?.takeIf { it.uniqueKey == ownerKey } ?: return
        manualLyricRequest++
        val source = lyricLoader.source?.takeIf { it.ownerKey == ownerKey } ?: PlaybackLyricSource(ownerKey, song)
        loadLyrics(source, force = true)
    }

    fun clearManualLyricOverride() {
        val current = _state.value.currentSong ?: return
        manualLyricRequest++
        repository.clearLyricOverride(current.uniqueKey)
        _state.update { it.copy(hasCustomLyricOverride = false, statusNotice = "已恢复默认歌词") }
        val source = lyricLoader.source ?: PlaybackLyricSource(current.uniqueKey, current)
        loadLyrics(source, force = true)
    }

    fun togglePlayPause() {
        val st = _state.value
        val song = st.currentSong ?: return
        val mc = controller?.takeIf { it.isConnected && matchesCurrentSong(it) }
        // isPlaying is false during buffering or transient focus suppression, even when requested.
        when (playbackToggleAction(st.isResolving, startAfterResolve, mc?.playbackState, mc?.playWhenReady == true)) {
            PlaybackToggleAction.PAUSE -> pausePlayback(withFade = true)
            PlaybackToggleAction.PLAY_CONNECTED -> {
                // An explicit retry after an expired URL may refresh once more.
                streamRefreshAttempted = false
                if (mc != null) {
                    if (repository.settings.value.smoothFadeEnabled) {
                        mc.volume = 0.05f
                        mc.play()
                        fadeVolume(mc, from = 0.05f, to = 1f, durationMs = 260L)
                    } else {
                        cancelVolumeFade(restoreFull = true)
                        mc.play()
                    }
                }
            }
            PlaybackToggleAction.PLAY_AFTER_RESOLVE -> {
                startAfterResolve = true
                _state.update { it.copy(playRequested = true) }
            }
            PlaybackToggleAction.RESOLVE -> {
                val resumePos = when {
                    pendingResumeSongKey == song.uniqueKey -> pendingResumePositionMs
                    mc?.playbackState == Player.STATE_ENDED -> 0L
                    else -> st.positionMs
                }
                playSong(song, st.queue, startPositionMs = resumePos)
            }
        }
    }

    /**
     * Starts or resumes playback of the currently loaded song if idle.
     * Never pauses an already-playing track. Returns true when a track is playing or starting.
     */
    fun startPlaybackIfIdle(): Boolean {
        val st = _state.value
        val song = st.currentSong ?: return false
        if (st.isPlaying || st.playRequested) return true
        val mc = controller?.takeIf { it.isConnected && matchesCurrentSong(it) }
        return when (playbackToggleAction(st.isResolving, startAfterResolve, mc?.playbackState, mc?.playWhenReady == true)) {
            PlaybackToggleAction.PAUSE -> true
            PlaybackToggleAction.PLAY_CONNECTED -> {
                streamRefreshAttempted = false
                if (mc != null) {
                    if (repository.settings.value.smoothFadeEnabled) {
                        mc.volume = 0.05f
                        mc.play()
                        fadeVolume(mc, from = 0.05f, to = 1f, durationMs = 260L)
                    } else {
                        cancelVolumeFade(restoreFull = true)
                        mc.play()
                    }
                }
                true
            }
            PlaybackToggleAction.PLAY_AFTER_RESOLVE -> {
                startAfterResolve = true
                _state.update { it.copy(playRequested = true) }
                true
            }
            PlaybackToggleAction.RESOLVE -> {
                val resumePos = when {
                    pendingResumeSongKey == song.uniqueKey -> pendingResumePositionMs
                    mc?.playbackState == Player.STATE_ENDED -> 0L
                    else -> st.positionMs
                }
                playSong(song, st.queue, startPositionMs = resumePos)
                true
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val safe = positionMs.coerceAtLeast(0L)
        val mc = controller
        if (mc != null && mc.isConnected && matchesCurrentSong(mc)) {
            mc.seekTo(safe)
        } else if (pendingResumeSongKey != null) {
            pendingResumePositionMs = safe
        }
        _state.update { it.copy(positionMs = safe) }
    }

    fun playNext() {
        playNextInternal(fromAutoAdvance = false)
    }

    private fun playNextInternal(fromAutoAdvance: Boolean) {
        val st = _state.value
        if (st.queue.isEmpty()) return
        // Fast path: if the next track is already resolved & mounted in ExoPlayer, skip instantaneously (0ms).
        val mc = controller?.takeIf { it.isConnected && matchesCurrentSong(it) && it.playerError == null }
        val preloaded = preloadedTrack
        if (!fromAutoAdvance && mc != null && preloaded != null) {
            val nextSlot = mc.currentMediaItemIndex + 1
            val nextMediaId = if (nextSlot in 0 until mc.mediaItemCount) mc.getMediaItemAt(nextSlot).mediaId else null
            if (canUsePreloadedNextTrack(
                    playMode = st.playMode,
                    queue = st.queue,
                    currentIndex = st.currentIndex,
                    preloadedSongKey = preloaded.song.uniqueKey,
                    playerHasNextMediaItem = mc.hasNextMediaItem(),
                    playerNextMediaId = nextMediaId,
                )
            ) {
                cancelVolumeFade(restoreFull = true)
                mc.seekToNextMediaItem()
                if (!mc.playWhenReady) mc.play()
                Log.i("PlayerController", "Instant skip using preloaded track: ${preloaded.song.name}")
                return
            }
        }
        if (st.playMode == PlayMode.HEART) {
            advanceHeartQueue(fromAutoAdvance = fromAutoAdvance)
            return
        }
        val nextIdx = when (st.playMode) {
            PlayMode.SHUFFLE -> if (st.queue.size > 1) {
                var r = Random.nextInt(st.queue.size)
                if (r == st.currentIndex) r = (r + 1) % st.queue.size
                r
            } else 0
            else -> (st.currentIndex + 1) % st.queue.size
        }
        playSongInternal(st.queue[nextIdx], st.queue, fromAutoAdvance = fromAutoAdvance)
    }

    fun playPrevious() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        if (st.positionMs > 5000L) {
            seekTo(0L)
            return
        }
        val prevIdx = if (st.currentIndex <= 0) st.queue.lastIndex else st.currentIndex - 1
        playSong(st.queue[prevIdx], st.queue)
    }

    private fun handleTrackEnded() {
        val st = _state.value
        if (st.sleepAfterCurrentTrack) {
            pausePlayback(withFade = false)
            _state.update {
                it.copy(
                    sleepAfterCurrentTrack = false,
                    statusNotice = "已播完当前歌曲，定时暂停播放",
                )
            }
            syncRepeatMode()
            return
        }
        if (st.queue.isEmpty()) return
        when (st.playMode) {
            PlayMode.SINGLE -> {
                val mc = controller
                if (mc != null && mc.isConnected && matchesCurrentSong(mc) && mc.playerError == null) {
                    syncRepeatMode(mc)
                    mc.seekTo(0L)
                    mc.play()
                } else {
                    st.currentSong?.let { playSongInternal(it, st.queue, startPositionMs = 0L, fromAutoAdvance = true) }
                }
            }
            PlayMode.ORDER, PlayMode.SHUFFLE, PlayMode.HEART -> playNextInternal(fromAutoAdvance = true)
        }
    }

    fun setPlayMode(mode: PlayMode) {
        val st = _state.value
        if (mode == st.playMode) return
        invalidatePreloadedNext(clearFromPlayer = true)
        if (mode == PlayMode.HEART) {
            val song = st.currentSong ?: return
            val original = if (st.queue.isEmpty()) listOf(song) else st.queue
            val originalIndex = original.indexOfFirst { it.uniqueKey == song.uniqueKey }
            heartQueue = HeartQueue(original.toList(), originalIndex, st.playMode)
            _state.update { it.copy(playMode = mode, queue = original, currentIndex = originalIndex, heartNotice = "正在寻找相似歌曲…") }
            syncRepeatMode()
            requestHeartRecommendations()
        } else {
            heartJob?.cancel()
            heartJob = null
            val restored = heartQueue?.restore(st.currentSong)
            heartQueue = null
            _state.update {
                it.copy(
                    playMode = mode, heartLoading = false, heartNotice = "",
                    queue = restored?.first ?: it.queue, currentIndex = restored?.second ?: it.currentIndex,
                )
            }
            syncRepeatMode()
        }
        persistPlaybackStateAsync()
    }

    private fun maybeRefillHeartQueue() {
        val st = _state.value
        if (st.queue.lastIndex - st.currentIndex <= 2) requestHeartRecommendations()
    }

    private fun requestHeartRecommendations(): Boolean {
        val session = heartQueue ?: return false
        if (heartJob?.isActive == true) return true
        val st = _state.value
        val seed = st.currentSong ?: return false
        if (session.requestedSeed == seed.uniqueKey) return false
        session.requestedSeed = seed.uniqueKey
        _state.update { it.copy(heartLoading = true, heartNotice = "正在寻找相似歌曲…") }
        heartJob = scope.launch {
            val recommendations = runCatching {
                recommender.recommend(seed, repository.favorites.value, repository.recentPlayed.value,
                    repository.settings.value, st.queue + session.original)
            }.getOrDefault(emptyList())
            ensureActive()
            if (heartQueue !== session) return@launch
            val value = _state.value
            val queued = value.queue.mapTo(mutableSetOf(), ::heartTrackKey)
            val fresh = recommendations.filter { queued.add(heartTrackKey(it)) }
            val updated = session.enqueueAfterCurrent(value.queue, value.currentIndex, fresh)
            val added = updated !== value.queue
            val upcoming = (updated.lastIndex - value.currentIndex).coerceAtLeast(0)
            val wasWaiting = session.waitingToAdvance
            _state.update {
                it.copy(
                    queue = updated,
                    heartLoading = false,
                    playRequested = if (wasWaiting && upcoming == 0) false else it.playRequested,
                    heartNotice = when {
                        added -> "已加入相似歌曲 · 待播 $upcoming 首"
                        upcoming > 0 -> "暂无更多相似歌曲 · 继续播放队列"
                        else -> "暂未找到更多相似歌曲，可切回原播放模式"
                    },
                )
            }
            if (added) {
                invalidatePreloadedNext(clearFromPlayer = true)
                syncRepeatMode()
            }
            if (wasWaiting) {
                session.waitingToAdvance = false
                if (upcoming > 0) playAtIndex(value.currentIndex + 1)
            }
        }
        return true
    }

    private fun advanceHeartQueue(waitForFirstBatch: Boolean = true, fromAutoAdvance: Boolean = false) {
        val session = heartQueue ?: return
        val st = _state.value
        if (waitForFirstBatch && st.heartLoading && !session.appliedRecommendations &&
            st.queue.getOrNull(st.currentIndex + 1)?.uniqueKey !in session.preferredNext
        ) {
            session.waitingToAdvance = true
            if (fromAutoAdvance) _state.update { it.copy(playRequested = true) }
            return
        }
        if (st.currentIndex + 1 in st.queue.indices) {
            playSongInternal(st.queue[st.currentIndex + 1], st.queue, fromAutoAdvance = fromAutoAdvance)
        } else if (requestHeartRecommendations()) {
            session.waitingToAdvance = true
            if (fromAutoAdvance) _state.update { it.copy(playRequested = true) }
        } else {
            _state.update { it.copy(playRequested = false, heartNotice = "暂未找到更多相似歌曲，可切回原播放模式") }
        }
    }

    private fun skipUnavailableHeartTrack(song: Song): Boolean {
        if (_state.value.selectedSourceSong != null) return false
        val session = heartQueue ?: return false
        if (song.uniqueKey !in session.recommendations || _state.value.currentSong?.uniqueKey != song.uniqueKey) return false
        session.skippedInARow++
        // A terminally failed item is already silent. Only pause a stream still playing/preparing,
        // e.g. when a manual skip failed before replacing the previous item.
        controller?.takeIf { it.isConnected }?.let { mc ->
            if (mc.playbackState != Player.STATE_IDLE || mc.playerError == null) mc.pause()
            if (!matchesCurrentSong(mc)) mc.clearMediaItems()
        }
        startAfterResolve = false
        _state.update { it.copy(isPlaying = false, playRequested = false, isBuffering = false, isResolving = false,
            heartNotice = "已跳过暂无完整音源的推荐") }
        val intentGeneration = playbackIntentGeneration
        if (session.skippedInARow <= 3) scope.launch {
            yield()
            if (intentGeneration == playbackIntentGeneration && heartQueue === session &&
                _state.value.currentSong?.uniqueKey == song.uniqueKey && !_state.value.isResolving
            ) {
                advanceHeartQueue(waitForFirstBatch = false, fromAutoAdvance = true)
            }
        } else {
            session.skippedInARow = 0
            _state.update { it.copy(heartNotice = "连续歌曲暂无可用音源 · 可手动点下一首") }
        }
        return true
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        controller?.playbackParameters = PlaybackParameters(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
        persistPlaybackStateAsync()
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        cancelVolumeFade(restoreFull = true)
        if (minutes <= 0) {
            _state.update { it.copy(sleepTimerEndMs = 0L, sleepAfterCurrentTrack = false, statusNotice = "已关闭睡眠定时") }
            syncRepeatMode()
            return
        }
        val clamped = minutes.coerceIn(1, 360)
        val endMs = System.currentTimeMillis() + clamped * 60_000L
        _state.update {
            it.copy(
                sleepTimerEndMs = endMs,
                sleepAfterCurrentTrack = false,
                statusNotice = "定时关闭已设定：$clamped 分钟后渐弱暂停",
            )
        }
        syncRepeatMode()
        tickerWake.trySend(Unit)
        sleepJob = scope.launch {
            delay(clamped * 60_000L)
            pausePlayback(withFade = false)
            _state.update {
                it.copy(
                    sleepTimerEndMs = 0L,
                    sleepAfterCurrentTrack = false,
                    statusNotice = "睡眠定时器已触发，已暂停播放",
                )
            }
        }
    }

    fun setSleepAfterCurrentTrack(enabled: Boolean) {
        sleepJob?.cancel()
        sleepJob = null
        cancelVolumeFade(restoreFull = true)
        _state.update {
            it.copy(
                sleepTimerEndMs = 0L,
                sleepAfterCurrentTrack = enabled,
                statusNotice = if (enabled) "已设定：播完当前歌曲后自动暂停" else "已取消播完当前暂停",
            )
        }
        if (enabled) {
            invalidatePreloadedNext(clearFromPlayer = true)
        }
        syncRepeatMode()
    }

    fun switchCurrentQuality(quality: AudioQuality) {
        val song = _state.value.currentSong ?: return
        invalidatePreloadedNext(clearFromPlayer = true)
        val st = _state.value
        val keepPlaying = if (st.isResolving) {
            startAfterResolve
        } else {
            controller?.let {
                it.isConnected && matchesCurrentSong(it) && it.playerError == null &&
                    it.playbackState != Player.STATE_IDLE && it.playbackState != Player.STATE_ENDED && wantsPlayback(it)
            } == true
        }
        _state.update {
            it.copy(
                activeQuality = quality,
                isResolving = true,
                playRequested = keepPlaying,
                statusNotice = "正在切换至 ${quality.label}...",
            )
        }
        resolveAndStart(song, quality, startPositionMs = st.positionMs, playWhenResolved = keepPlaying)
    }

    fun playSelectedSource(owner: Song, selected: Song) {
        // An old MediaItem has the same owner key. Never let retry resume it after selection fails.
        pausePlayback()
        controller?.takeIf { it.isConnected }?.clearMediaItems()
        activePlaybackUri = null
        playSongInternal(owner, chosenSource = selected)
    }

    fun clearNotices() {
        _state.update { it.copy(statusNotice = "", errorMessage = "") }
    }

    private fun persistPlaybackStateAsync() {
        val st = _state.value
        if (st.outsideQueue) return
        val session = heartQueue
        val normalQueue = session?.restore(st.currentSong)
        val snapshot = SavedPlaybackState(
            queue = normalQueue?.first ?: st.queue,
            currentIndex = normalQueue?.second ?: st.currentIndex,
            positionMs = st.positionMs,
            playMode = session?.previousMode ?: st.playMode,
            playbackSpeed = st.playbackSpeed,
        )
        scope.launch(Dispatchers.IO) {
            repository.savePlaybackState(snapshot)
        }
    }
}
