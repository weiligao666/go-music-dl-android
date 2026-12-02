package com.gomusicdl.android.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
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
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.SavedPlaybackState
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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

class PlayerController(
    private val context: Context,
    private val aggregator: MusicAggregator,
    private val repository: AppRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var resolveJob: Job? = null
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

    private var pendingResumeSongKey: String? = null
    private var pendingResumePositionMs: Long = 0L
    private var lastPersistMs: Long = 0L

    init {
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
    }

    fun setDesktopLyricsHighFrequency(enabled: Boolean) {
        desktopLyricsHighFreq = enabled
    }

    private fun connectController() {
        scope.launch {
            runCatching {
                val token = SessionToken(context, ComponentName(context, MusicPlaybackService::class.java))
                val mc = MediaController.Builder(context, token).buildAsync().await()
                controller = mc
                mc.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.update { it.copy(isPlaying = isPlaying) }
                        if (isPlaying) {
                            heartQueue?.skippedInARow = 0
                        } else {
                            persistPlaybackStateAsync()
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val buffering = playbackState == Player.STATE_BUFFERING
                        val dur = mc.duration.takeIf { it > 0 } ?: _state.value.durationMs
                        _state.update { it.copy(isBuffering = buffering, durationMs = dur) }
                        if (playbackState == Player.STATE_ENDED && !_state.value.isResolving) {
                            handleTrackEnded()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val current = _state.value.currentSong
                        if (current != null && current.uniqueKey == mc.currentMediaItem?.mediaId && skipUnavailableHeartTrack(current)) return
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                errorMessage = "播放出错: ${error.localizedMessage ?: "无法解码该音频流"}",
                            )
                        }
                    }
                })
            }
        }
    }

    private fun startProgressTicker() {
        scope.launch {
            while (isActive) {
                val mc = controller
                val st = _state.value
                if (mc != null && st.currentSong != null && mc.mediaItemCount > 0) {
                    val pos = mc.currentPosition.coerceAtLeast(0L)
                    val dur = mc.duration.takeIf { it > 0 } ?: (st.currentSong.duration * 1000L)
                    if (st.positionMs != pos || st.durationMs != dur) {
                        _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    }
                    val now = System.currentTimeMillis()
                    if (st.isPlaying && now - lastPersistMs >= 5000L) {
                        lastPersistMs = now
                        persistPlaybackStateAsync()
                    }
                }
                delay(if (isHighFreqNeeded && st.isPlaying) 60L else 320L)
            }
        }
    }

    fun playSong(
        song: Song,
        newQueue: List<Song>? = null,
        quality: AudioQuality = repository.settings.value.defaultQuality,
        startPositionMs: Long = 0L,
    ) {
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
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = song.duration * 1000L,
                lyrics = if (it.currentSong?.uniqueKey == song.uniqueKey) it.lyrics else ParsedLyrics(),
                statusNotice = "",
                errorMessage = "",
            )
        }
        if (song.uniqueKey !in heartQueue?.recommendations.orEmpty()) repository.recordPlayed(song)
        persistPlaybackStateAsync()
        resolveAndStart(song, quality, startPositionMs)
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
        persistPlaybackStateAsync()
    }

    fun clearQueue() {
        heartQueue?.let { setPlayMode(it.previousMode) }
        resolveJob?.cancel()
        lyricJob?.cancel()
        pendingResumeSongKey = null
        pendingResumePositionMs = 0L
        controller?.stop()
        controller?.clearMediaItems()
        _state.update {
            it.copy(
                currentSong = null,
                queue = emptyList(),
                currentIndex = -1,
                isPlaying = false,
                isResolving = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                lyrics = ParsedLyrics(),
            )
        }
        persistPlaybackStateAsync()
    }

    private fun resolveAndStart(song: Song, quality: AudioQuality, startPositionMs: Long = 0L) {
        resolveJob?.cancel()
        resolveJob = scope.launch {
            val settings = repository.settings.value
            val resolved = aggregator.resolveStream(
                song = song,
                quality = quality,
                allowCrossSourceFallback = settings.autoSwitchSource,
            )
            ensureActive()
            if (resolved == null || (resolved.second.isPreview && song.uniqueKey in heartQueue?.recommendations.orEmpty())) {
                if (skipUnavailableHeartTrack(song)) return@launch
                _state.update {
                    it.copy(
                        isResolving = false,
                        isPlaying = false,
                        errorMessage = "未找到可播放音源（可尝试登录账号或手动换源）",
                    )
                }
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
            if (mc == null) {
                _state.update { it.copy(isResolving = false, errorMessage = "播放服务连接失败") }
                return@launch
            }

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

            // Attach deterministic cache key for non-encrypted HTTP streams so playback populates DownloadManager cache
            if (!isEncrypted && playUri.startsWith("http")) {
                mediaItemBuilder.setCustomCacheKey(
                    AudioCacheManager.buildCacheKey(actualSong, stream.ext, stream.bitrate)
                )
            }

            val mediaItem = mediaItemBuilder.build()
            if (startPositionMs > 0L) {
                mc.setMediaItem(mediaItem, startPositionMs)
            } else {
                mc.setMediaItem(mediaItem)
            }
            mc.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
            mc.prepare()
            mc.play()
            heartQueue?.let {
                if (song.uniqueKey in it.recommendations) repository.recordPlayed(song)
            }

            _state.update {
                it.copy(
                    resolvedStream = stream,
                    isResolving = false,
                    statusNotice = notice,
                    errorMessage = "",
                )
            }
            maybeRefillHeartQueue()
        }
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
        controller?.let { return it }
        return runCatching {
            val token = SessionToken(context, ComponentName(context, MusicPlaybackService::class.java))
            MediaController.Builder(context, token).buildAsync().await().also { controller = it }
        }.getOrNull()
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
        val mc = controller
        if (mc == null) {
            val song = _state.value.currentSong ?: return
            val resumePos = if (pendingResumeSongKey == song.uniqueKey) pendingResumePositionMs else _state.value.positionMs
            playSong(song, _state.value.queue, startPositionMs = resumePos)
            return
        }
        val current = _state.value.currentSong ?: return
        if (mc.isPlaying && mc.currentMediaItem?.mediaId == current.uniqueKey) {
            mc.pause()
            persistPlaybackStateAsync()
        } else {
            if (_state.value.isResolving) return
            if (mc.playbackState == Player.STATE_IDLE || mc.playbackState == Player.STATE_ENDED || mc.currentMediaItem?.mediaId != current.uniqueKey) {
                val song = current
                val resumePos = if (pendingResumeSongKey == song.uniqueKey) pendingResumePositionMs else 0L
                playSong(song, _state.value.queue, startPositionMs = resumePos)
            } else {
                mc.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val safe = positionMs.coerceAtLeast(0L)
        val mc = controller
        if (mc != null && mc.mediaItemCount > 0) {
            mc.seekTo(safe)
        } else if (pendingResumeSongKey != null) {
            pendingResumePositionMs = safe
        }
        _state.update { it.copy(positionMs = safe) }
    }

    fun playNext() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        if (st.playMode == PlayMode.HEART) {
            advanceHeartQueue()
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
        playSong(st.queue[nextIdx], st.queue)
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
                controller?.seekTo(0L)
                controller?.play()
            }
            PlayMode.ORDER, PlayMode.SHUFFLE, PlayMode.HEART -> playNext()
        }
    }

    fun setPlayMode(mode: PlayMode) {
        val st = _state.value
        if (mode == st.playMode) return
        if (mode == PlayMode.HEART) {
            val song = st.currentSong ?: return
            val original = if (st.queue.isEmpty()) listOf(song) else st.queue
            val originalIndex = original.indexOfFirst { it.uniqueKey == song.uniqueKey }
            heartQueue = HeartQueue(original.toList(), originalIndex, st.playMode)
            _state.update { it.copy(playMode = mode, queue = original, currentIndex = originalIndex, heartNotice = "正在寻找相似歌曲…") }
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
            _state.update {
                it.copy(queue = updated, heartLoading = false,
                    heartNotice = when {
                        added -> "已加入相似歌曲 · 待播 $upcoming 首"
                        upcoming > 0 -> "暂无更多相似歌曲 · 继续播放队列"
                        else -> "暂未找到更多相似歌曲，可切回原播放模式"
                    })
            }
            if (session.waitingToAdvance) {
                session.waitingToAdvance = false
                if (upcoming > 0) playAtIndex(value.currentIndex + 1)
            }
        }
        return true
    }

    private fun advanceHeartQueue(waitForFirstBatch: Boolean = true) {
        val session = heartQueue ?: return
        val st = _state.value
        if (waitForFirstBatch && st.heartLoading && !session.appliedRecommendations &&
            st.queue.getOrNull(st.currentIndex + 1)?.uniqueKey !in session.preferredNext
        ) {
            session.waitingToAdvance = true
            return
        }
        if (st.currentIndex + 1 in st.queue.indices) {
            playAtIndex(st.currentIndex + 1)
        } else if (requestHeartRecommendations()) {
            session.waitingToAdvance = true
        } else {
            _state.update { it.copy(heartNotice = "暂未找到更多相似歌曲，可切回原播放模式") }
        }
    }

    private fun skipUnavailableHeartTrack(song: Song): Boolean {
        val session = heartQueue ?: return false
        if (song.uniqueKey !in session.recommendations || _state.value.currentSong?.uniqueKey != song.uniqueKey) return false
        session.skippedInARow++
        // The previous item may still be audible if a manual skip failed before replacing it.
        controller?.pause()
        if (controller?.currentMediaItem?.mediaId != song.uniqueKey) controller?.clearMediaItems()
        _state.update { it.copy(isPlaying = false, isBuffering = false, isResolving = false,
            heartNotice = "已跳过暂无完整音源的推荐") }
        if (session.skippedInARow <= 3) scope.launch {
            yield()
            if (heartQueue === session && _state.value.currentSong?.uniqueKey == song.uniqueKey && !_state.value.isResolving) {
                advanceHeartQueue(waitForFirstBatch = false)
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
            controller?.pause()
            persistPlaybackStateAsync()
            _state.update { it.copy(sleepTimerEndMs = 0L, statusNotice = "睡眠定时器已触发，已暂停播放") }
        }
    }

    fun switchCurrentQuality(quality: AudioQuality) {
        val song = _state.value.currentSong ?: return
        val resumePos = _state.value.positionMs
        _state.update { it.copy(isResolving = true, statusNotice = "正在切换至 ${quality.label}...") }
        resolveAndStart(song, quality, startPositionMs = resumePos)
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
