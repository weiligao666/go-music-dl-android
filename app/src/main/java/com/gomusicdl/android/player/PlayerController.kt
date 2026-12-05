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
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.HeartRecommendations
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.heartTrackKey
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.ListeningSessionClock
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.PlayMode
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val sleepTimerEndMs: Long = 0L,
    val heartLoading: Boolean = false,
    val heartNotice: String = "",
    val statusNotice: String = "",
    val errorMessage: String = "",
)

internal enum class PlaybackToggleAction { PAUSE, PLAY_CONNECTED, PLAY_AFTER_RESOLVE, RESOLVE }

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

class PlayerController(
    private val context: Context,
    private val aggregator: MusicAggregator,
    private val repository: AppRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private data class PreloadedTrack(
        val song: Song,
        val stream: ResolvedStream,
        val playUri: String,
        val notice: String,
        val quality: AudioQuality,
        val mediaItem: MediaItem,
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
    private var activePlaybackUri: String? = null
    private var streamRefreshAttempted = false
    private var autoSkipCount: Int = 0
    private var lyricJob: Job? = null
    private var sleepJob: Job? = null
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
    private val listenClock = ListeningSessionClock()

    private fun updateListeningClock(
        isPlaying: Boolean,
        sourceId: String?,
        forcePersist: Boolean = false,
    ) {
        val flushed = listenClock.onState(
            isPlaying = isPlaying,
            sourceId = sourceId,
            elapsedRealtimeMs = SystemClock.elapsedRealtime(),
        )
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
            )
            loadLyrics(current)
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
            if (ensureController() == null) {
                delay(1_500L)
                ensureController()
            }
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
        connectController(delayMs = 500L)
    }

    private fun observeController(mc: MediaController) {
        syncRepeatMode(mc)
        mc.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (controller !== mc) return
                val next = preloadedTrack
                if (mediaItem != null && next != null && mediaItem.mediaId == next.song.uniqueKey) {
                    preloadedTrack = null
                    preloadedForSongKey = null
                    preloadJob?.cancel()
                    preloadJob = null
                    activeQuality = next.quality
                    activePlaybackUri = next.playUri
                    streamRefreshAttempted = false
                    autoSkipCount = 0
                    heartQueue?.skippedInARow = 0
                    _state.update { st ->
                        val idx = st.queue.indexOfFirst { it.uniqueKey == next.song.uniqueKey }
                            .takeIf { it >= 0 } ?: st.currentIndex
                        st.copy(
                            currentSong = next.song,
                            resolvedStream = next.stream,
                            currentIndex = idx,
                            isResolving = false,
                            isPlaying = mc.isPlaying,
                            playRequested = mc.playWhenReady && mc.playerError == null,
                            isBuffering = mc.playWhenReady && mc.playbackState == Player.STATE_BUFFERING,
                            positionMs = mc.currentPosition.coerceAtLeast(0L),
                            durationMs = mc.duration.takeIf { it > 0L } ?: (next.song.duration * 1000L),
                            lyrics = ParsedLyrics(),
                            statusNotice = next.notice,
                            errorMessage = "",
                        )
                    }
                    if (mc.currentMediaItemIndex > 0) {
                        mc.removeMediaItems(0, mc.currentMediaItemIndex)
                    }
                    syncRepeatMode(mc)
                    updateListeningClock(isPlaying = mc.isPlaying, sourceId = next.song.source, forcePersist = true)
                    repository.recordPlayed(next.song)
                    loadLyrics(next.song)
                    persistPlaybackStateAsync()
                    maybeRefillHeartQueue()
                    Log.i("PlayerController", "Gapless transition to ${next.song.name} (reason=$reason)")
                    return
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && matchesCurrentSong(mc)) {
                    streamRefreshAttempted = false
                    syncControllerState(mc)
                }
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
                Log.w("PlayerController", "Playback error: ${error.errorCodeName} (${error.errorCode})")
                val current = _state.value.currentSong ?: return
                // The previous session item may still report events while the next song resolves.
                if (_state.value.isResolving || !matchesCurrentSong(mc)) return
                val position = mc.currentPosition.takeIf { it > 0L } ?: _state.value.positionMs
                val duration = mc.duration.takeIf { it > 0L } ?: _state.value.durationMs
                if (isNearEndPlaybackError(error.errorCode, position, duration, wantsPlayback(mc))) {
                    Log.i("PlayerController", "Near-end error ${error.errorCodeName} at ${position}/${duration}ms; advancing")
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
                    resolveAndStart(
                        current, activeQuality ?: repository.settings.value.defaultQuality, position,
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
        val target = effectiveRepeatMode(_state.value.playMode, _state.value.queue.size)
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
        )
    }

    private fun matchesCurrentSong(mc: MediaController): Boolean {
        val key = _state.value.currentSong?.uniqueKey ?: return false
        return key == mc.currentMediaItem?.mediaId
    }

    private fun wantsPlayback(mc: MediaController): Boolean =
        mc.playWhenReady && mc.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    private fun syncControllerState(mc: MediaController) {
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
    }

    private fun playbackErrorMessage(error: PlaybackException): String =
        "播放出错：${error.errorCodeName}"

    private fun cancelPendingPlayback() {
        playbackIntentGeneration++
        heartQueue?.waitingToAdvance = false
        startAfterResolve = false
        invalidatePreloadedNext(clearFromPlayer = false)
        if (_state.value.isResolving) {
            resolveJob?.cancel()
            _state.update { it.copy(isResolving = false, playRequested = false, statusNotice = "") }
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

    private fun pausePlayback() {
        updateListeningClock(isPlaying = false, sourceId = _state.value.currentSong?.source, forcePersist = true)
        cancelPendingPlayback()
        controller?.takeIf { it.isConnected }?.let { mc ->
            mc.pause()
            if (matchesCurrentSong(mc)) syncControllerState(mc)
        }
        persistPlaybackStateAsync()
    }

    private fun startProgressTicker() {
        scope.launch {
            while (isActive) {
                val mc = controller
                val st = _state.value
                var remainingMs = -1L
                if (mc != null && mc.isConnected && mc.playerError == null && st.currentSong != null && !st.isResolving && matchesCurrentSong(mc)) {
                    val pos = mc.currentPosition.coerceAtLeast(0L)
                    val dur = mc.duration.takeIf { it > 0 } ?: (st.currentSong.duration * 1000L)
                    if (dur > 0L) remainingMs = (dur - pos).coerceAtLeast(0L)
                    if (st.positionMs != pos || st.durationMs != dur) {
                        _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    }
                    if (st.isPlaying) {
                        updateListeningClock(isPlaying = true, sourceId = st.currentSong.source)
                        maybePreloadNextTrack(mc, st, pos, dur)
                    } else {
                        updateListeningClock(isPlaying = false, sourceId = st.currentSong.source)
                    }
                    val now = System.currentTimeMillis()
                    if (st.isPlaying && now - lastPersistMs >= 5000L) {
                        lastPersistMs = now
                        repository.savePlaybackPosition(st.currentSong.uniqueKey, pos)
                    }
                }
                val interactive = powerManager?.isInteractive != false
                val interval = progressTickerIntervalMs(st.isPlaying, isHighFreqNeeded, interactive, remainingMs)
                withTimeoutOrNull(interval) { tickerWake.receive() }
            }
        }
    }

    private fun maybePreloadNextTrack(mc: MediaController, st: PlaybackUiState, posMs: Long, durMs: Long) {
        val current = st.currentSong ?: return
        if (effectiveRepeatMode(st.playMode, st.queue.size) != Player.REPEAT_MODE_OFF) return
        if (preloadJob?.isActive == true || preloadedForSongKey == current.uniqueKey) return
        if (durMs <= 0L || durMs - posMs > 25_000L) return

        val candidate = selectNextPreloadSong(st) ?: return
        if (candidate.uniqueKey == current.uniqueKey) return

        preloadedForSongKey = current.uniqueKey
        val intentGen = playbackIntentGeneration
        val quality = activeQuality ?: repository.settings.value.defaultQuality
        val sourceKey = current.uniqueKey
        preloadJob = scope.launch {
            val settings = repository.settings.value
            val resolved = runCatching {
                aggregator.resolveStream(
                    song = candidate,
                    quality = quality,
                    allowCrossSourceFallback = settings.autoSwitchSource,
                )
            }.getOrNull()
            ensureActive()
            if (resolved == null || (resolved.second.isPreview && candidate.uniqueKey in heartQueue?.recommendations.orEmpty())) {
                return@launch
            }
            val (actualSong, stream) = resolved
            val notice = buildList {
                if (actualSong.source != candidate.source) add("已自动换源至 ${actualSong.sourceEnum().shortName}")
                if (stream.isPreview) add("当前为试听片段")
            }.joinToString(" · ")

            var playUri = stream.url
            val isEncrypted = stream.encryptedMode.isNotEmpty() && stream.decryptKey.isNotEmpty()
            if (isEncrypted) {
                val cachedPath = decryptStreamToCache(actualSong, stream)
                if (cachedPath != null) {
                    playUri = Uri.fromFile(cachedPath).toString()
                }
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
                effectiveRepeatMode(latest.playMode, latest.queue.size) != Player.REPEAT_MODE_OFF ||
                activeMc == null || activeMc !== mc || !activeMc.isConnected || !matchesCurrentSong(activeMc)
            ) {
                return@launch
            }

            val nextItem = buildMediaItem(candidate, actualSong, stream, playUri, isEncrypted)
            preloadedTrack = PreloadedTrack(
                song = candidate,
                stream = stream,
                playUri = playUri,
                notice = notice,
                quality = quality,
                mediaItem = nextItem,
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
        quality: AudioQuality = repository.settings.value.defaultQuality,
        startPositionMs: Long = 0L,
    ) {
        playSongInternal(song, newQueue, quality, startPositionMs, fromAutoAdvance = false)
    }

    private fun playSongInternal(
        song: Song,
        newQueue: List<Song>? = null,
        quality: AudioQuality = repository.settings.value.defaultQuality,
        startPositionMs: Long = 0L,
        fromAutoAdvance: Boolean = false,
    ) {
        controller?.takeUnless { it.isConnected }?.let(::onControllerDisconnected)
        invalidatePreloadedNext(clearFromPlayer = true)
        if (!fromAutoAdvance) autoSkipCount = 0
        val st = _state.value
        val staysInHeart = heartQueue != null && (newQueue == null || newQueue == st.queue) &&
            st.queue.any { it.uniqueKey == song.uniqueKey }
        if (staysInHeart) {
            heartQueue?.waitingToAdvance = false
        } else if (heartQueue != null) {
            setPlayMode(heartQueue?.previousMode ?: PlayMode.ORDER)
        }
        val currentQueue = _state.value.queue
        val queue = when {
            !newQueue.isNullOrEmpty() -> newQueue
            currentQueue.any { it.uniqueKey == song.uniqueKey } -> currentQueue
            else -> listOf(song) + currentQueue
        }
        val idx = queue.indexOfFirst { it.uniqueKey == song.uniqueKey }.coerceAtLeast(0)
        pendingResumeSongKey = null
        pendingResumePositionMs = 0L

        _state.update {
            it.copy(
                currentSong = song,
                resolvedStream = it.resolvedStream.takeIf { _ -> it.currentSong?.uniqueKey == song.uniqueKey },
                queue = queue,
                currentIndex = idx,
                isResolving = true,
                playRequested = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = song.duration * 1000L,
                lyrics = if (it.currentSong?.uniqueKey == song.uniqueKey) it.lyrics else ParsedLyrics(),
                statusNotice = "",
                errorMessage = "",
            )
        }
        syncRepeatMode()
        if (song.uniqueKey !in heartQueue?.recommendations.orEmpty()) repository.recordPlayed(song)
        persistPlaybackStateAsync()
        resolveAndStart(song, quality, startPositionMs, fromAutoAdvance = fromAutoAdvance)
        loadLyrics(song)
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

    fun clearQueue() {
        heartQueue?.let { setPlayMode(it.previousMode) }
        cancelPendingPlayback()
        lyricJob?.cancel()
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
            )
        }
        persistPlaybackStateAsync()
    }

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

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(playUri)
            .setMediaId(song.uniqueKey)
            .setMediaMetadata(metadata)

        // Attach deterministic cache key only for full non-encrypted HTTP streams so a preview clip
        // never pollutes the full-track cache entry shared with DownloadManager.
        if (!isEncrypted && !stream.isPreview && playUri.startsWith("http")) {
            mediaItemBuilder.setCustomCacheKey(
                AudioCacheManager.buildCacheKey(actualSong, stream.ext, stream.bitrate)
            )
        }
        return mediaItemBuilder.build()
    }

    private fun resolveAndStart(
        song: Song,
        quality: AudioQuality,
        startPositionMs: Long = 0L,
        playWhenResolved: Boolean = true,
        refresh: Boolean = false,
        fromAutoAdvance: Boolean = false,
    ) {
        resolveJob?.cancel()
        if (!refresh) streamRefreshAttempted = false
        val intentGeneration = ++playbackIntentGeneration
        startAfterResolve = playWhenResolved
        resolveJob = scope.launch {
            if (refresh) awaitPlaybackNetwork(context)
            val settings = repository.settings.value
            val resolved = aggregator.resolveStream(
                song = song,
                quality = quality,
                allowCrossSourceFallback = settings.autoSwitchSource,
                forceRefresh = refresh,
            )
            ensureActive()
            if (resolved == null || (resolved.second.isPreview && song.uniqueKey in heartQueue?.recommendations.orEmpty())) {
                if (startAfterResolve && skipUnavailableHeartTrack(song)) return@launch
                if (fromAutoAdvance && startAfterResolve && skipUnavailableQueueTrack(song, intentGeneration)) return@launch
                reportResolutionFailure(if (refresh) "音源连接中断，请检查网络后重试" else
                    "未找到可播放音源（可尝试登录账号或手动换源）")
                return@launch
            }
            val (actualSong, stream) = resolved
            val notice = buildList {
                if (actualSong.source != song.source) add("已自动换源至 ${actualSong.sourceEnum().shortName}")
                if (stream.isPreview) add("当前为试听片段")
            }.joinToString(" · ")

            var playUri = stream.url
            val isEncrypted = stream.encryptedMode.isNotEmpty() && stream.decryptKey.isNotEmpty()
            if (isEncrypted) {
                val cachedPath = decryptStreamToCache(actualSong, stream)
                if (cachedPath != null) {
                    playUri = Uri.fromFile(cachedPath).toString()
                }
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

            val mediaItem = buildMediaItem(song, actualSong, stream, playUri, isEncrypted)
            // Publish before dispatching commands so an immediate player error is not overwritten.
            val shouldPlay = startAfterResolve
            startAfterResolve = false
            activeQuality = quality
            activePlaybackUri = playUri
            _state.update {
                it.copy(
                    resolvedStream = stream,
                    isResolving = false,
                    playRequested = shouldPlay,
                    statusNotice = notice,
                    errorMessage = "",
                )
            }
            syncRepeatMode(mc)
            if (!shouldPlay) mc.pause()
            if (startPositionMs > 0L) {
                mc.setMediaItem(mediaItem, startPositionMs)
            } else {
                mc.setMediaItem(mediaItem)
            }
            mc.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
            mc.prepare()
            if (shouldPlay && intentGeneration == playbackIntentGeneration &&
                controller === mc && mc.isConnected && mc.playerError == null
            ) {
                mc.play()
                if (song.uniqueKey in heartQueue?.recommendations.orEmpty()) repository.recordPlayed(song)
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
                    val plain = CryptoUtils.decryptSodaMp4(rawTemp.readBytes(), stream.decryptKey)
                    FileOutputStream(outTemp).use { it.write(plain) }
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

    private fun loadLyrics(song: Song) {
        lyricJob?.cancel()
        lyricJob = scope.launch {
            val parsed = if (song.isLocal) {
                LocalMusicScanner.readSidecarLyrics(context, song) ?: aggregator.getLyrics(song)
            } else {
                aggregator.getLyrics(song)
            }
            if (_state.value.currentSong?.uniqueKey == song.uniqueKey) {
                _state.update { it.copy(lyrics = parsed) }
            }
        }
    }

    fun togglePlayPause() {
        val st = _state.value
        val song = st.currentSong ?: return
        val mc = controller?.takeIf { it.isConnected && matchesCurrentSong(it) }
        // isPlaying is false during buffering or transient focus suppression, even when requested.
        when (playbackToggleAction(st.isResolving, startAfterResolve, mc?.playbackState, mc?.playWhenReady == true)) {
            PlaybackToggleAction.PAUSE -> pausePlayback()
            PlaybackToggleAction.PLAY_CONNECTED -> {
                // An explicit retry after an expired URL may refresh once more.
                streamRefreshAttempted = false
                mc?.play()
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
        if (minutes <= 0) {
            _state.update { it.copy(sleepTimerEndMs = 0L) }
            return
        }
        val endMs = System.currentTimeMillis() + minutes * 60_000L
        _state.update { it.copy(sleepTimerEndMs = endMs, statusNotice = "定时关闭已设定：$minutes 分钟后暂停") }
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            pausePlayback()
            _state.update { it.copy(sleepTimerEndMs = 0L, statusNotice = "睡眠定时器已触发，已暂停播放") }
        }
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
        _state.update { it.copy(isResolving = true, playRequested = keepPlaying, statusNotice = "正在切换至 ${quality.label}...") }
        resolveAndStart(song, quality, startPositionMs = st.positionMs, playWhenResolved = keepPlaying)
    }

    fun replaceCurrentSongWithSource(altSong: Song) {
        val st = _state.value
        val updatedQueue = st.queue.toMutableList()
        if (st.currentIndex in updatedQueue.indices) {
            updatedQueue[st.currentIndex] = altSong
        }
        playSong(altSong, updatedQueue)
    }

    fun clearNotices() {
        _state.update { it.copy(statusNotice = "", errorMessage = "") }
    }

    private fun persistPlaybackStateAsync() {
        val st = _state.value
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
