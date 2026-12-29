package com.gomusicdl.android.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.MainActivity
import com.gomusicdl.android.R
import com.gomusicdl.android.data.DiagnosticLogger
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.Song
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
class MusicPlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private val audioEffects = AudioEffectsController()
    private val surroundProcessor = SurroundAudioProcessor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playbackActive = MutableStateFlow(false)
    private var transitionWakeLock: PowerManager.WakeLock? = null
    private var transitionGuardActive = false
    private var transitionGuardJob: Job? = null
    private var lyricsBound = false
    private var lyricsBinder: DesktopLyricsService.LocalBinder? = null
    private var pendingLyricsShowControls = false
    @Volatile
    private var cachedAutoSearchQuery: String = ""
    @Volatile
    private var cachedAutoSearchSongs: List<Song> = emptyList()
    private var autoSearchJob: Job? = null
    private val app get() = application as GoMusicApp
    private val favoriteCommand = SessionCommand("com.gomusicdl.android.media.TOGGLE_FAVORITE", Bundle.EMPTY)
    private val lyricsCommand = SessionCommand("com.gomusicdl.android.media.TOGGLE_DESKTOP_LYRICS", Bundle.EMPTY)
    private val playModeCommand = SessionCommand("com.gomusicdl.android.media.CYCLE_PLAY_MODE", Bundle.EMPTY)

    private val lyricsConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? DesktopLyricsService.LocalBinder ?: return
            lyricsBinder = binder
            val showControls = pendingLyricsShowControls
            pendingLyricsShowControls = false
            binder.ensureAttached(showControls = showControls)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            lyricsBinder = null
            DiagnosticLogger.warn("PlaybackSvc", "DesktopLyricsService connection lost")
        }

        override fun onBindingDied(name: ComponentName?) {
            lyricsBinder = null
            lyricsBound = false
            DiagnosticLogger.warn("PlaybackSvc", "DesktopLyricsService binding died")
        }
    }

    private val lyricsAttachHook: (Boolean) -> Boolean = { showControls ->
        bindAndAttachDesktopLyrics(showControls)
    }

    private val lyricsUnbindHook: () -> Unit = {
        unbindDesktopLyrics()
    }

    private fun bindAndAttachDesktopLyrics(showControls: Boolean): Boolean {
        val existing = lyricsBinder
        if (existing != null) {
            return existing.ensureAttached(showControls = showControls)
        }
        pendingLyricsShowControls = pendingLyricsShowControls || showControls
        val intent = Intent(this, DesktopLyricsService::class.java)
        val ok = runCatching {
            bindService(intent, lyricsConnection, Context.BIND_AUTO_CREATE)
        }.onFailure { err ->
            DiagnosticLogger.warn("PlaybackSvc", "bindService(DesktopLyricsService) failed: ${err.javaClass.simpleName}")
        }.getOrDefault(false)
        if (ok) {
            lyricsBound = true
        } else {
            pendingLyricsShowControls = false
        }
        return ok
    }

    private fun unbindDesktopLyrics() {
        pendingLyricsShowControls = false
        lyricsBinder = null
        if (lyricsBound) {
            lyricsBound = false
            runCatching { unbindService(lyricsConnection) }
        }
    }

    private fun currentBrowseSnapshot(): BrowseLibrarySnapshot {
        val repo = app.repository
        val downloaded = MediaBrowseTree.buildAutoDownloadedSongs(app.downloadManager.tasks.value)
        return BrowseLibrarySnapshot(
            favorites = repo.favorites.value,
            recentPlayed = repo.recentPlayed.value,
            collections = repo.collections.value,
            collectionSongsLookup = repo::getCollectionSongs,
            downloadedSongs = downloaded,
        )
    }

    // ExoPlayer holds the resolved track, while the app owns the full (possibly remote) queue.
    private inner class QueuePlayer(private val delegate: ExoPlayer) : ForwardingSimpleBasePlayer(SessionStatePlayer(delegate)) {
        // Tracks whether handleSetMediaItems just loaded a fresh item so handlePrepare passes through.
        private var pendingFreshPrepare = false

        override fun getState(): State {
            val state = super.getState()
            if (delegate.mediaItemCount == 0) return state
            return state.buildUpon().setAvailableCommands(
                state.availableCommands.buildUpon().addAll(
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                ).build(),
            ).build()
        }

        override fun handleSetMediaItems(
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<*> {
            pendingFreshPrepare = mediaItems.isNotEmpty()
            return super.handleSetMediaItems(mediaItems, startIndex, startPositionMs)
        }

        override fun handlePrepare(): ListenableFuture<*> {
            if (pendingFreshPrepare) {
                pendingFreshPrepare = false
                return super.handlePrepare()
            }
            if ((delegate.mediaItemCount == 0 || delegate.playerError != null || delegate.playbackState == Player.STATE_ENDED) &&
                app.playerController.hasRestorableSong()
            ) {
                if (!app.playerController.isResolving()) {
                    app.playerController.onSessionPlayRequested()
                }
                return Futures.immediateVoidFuture()
            }
            return super.handlePrepare()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            if (!playWhenReady) {
                app.playerController.onSessionPauseRequested()
                return super.handleSetPlayWhenReady(false)
            }
            if ((delegate.mediaItemCount == 0 ||
                    delegate.playerError != null ||
                    delegate.playbackState == Player.STATE_IDLE ||
                    delegate.playbackState == Player.STATE_ENDED) &&
                app.playerController.hasRestorableSong()
            ) {
                if (delegate.volume < 0.05f) delegate.volume = 1f
                app.playerController.onSessionPlayRequested()
                return Futures.immediateVoidFuture()
            }
            if (delegate.volume < 0.05f) delegate.volume = 1f
            return super.handleSetPlayWhenReady(true)
        }

        override fun handleStop(): ListenableFuture<*> {
            pendingFreshPrepare = false
            app.playerController.onSessionPauseRequested()
            return super.handleStop()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            when (seekCommand) {
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ->
                    app.playerController.playPrevious()
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ->
                    app.playerController.playNext()
                else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
            }
            return Futures.immediateVoidFuture()
        }
    }

    private val playbackCallback = object : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            if (!canUseCardActions(session, controller)) return result
            val isCar = isCarController(controller)
            val commandsBuilder = result.availableSessionCommands.buildUpon().add(favoriteCommand)
            if (isCar) {
                commandsBuilder.add(playModeCommand)
            } else {
                commandsBuilder.add(lyricsCommand)
            }
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commandsBuilder.build())
            if (isCar) {
                val isFav = app.repository.isFavorite(app.playerController.state.value.currentSong)
                val playMode = app.playerController.state.value.playMode
                builder.setMediaButtonPreferences(carButtons(isFav, playMode))
            }
            return builder.build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (!canUseCardActions(session, controller)) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            val result = when (customCommand.customAction) {
                favoriteCommand.customAction -> {
                    val song = app.playerController.state.value.currentSong
                    if (song == null) SessionError.ERROR_INVALID_STATE else {
                        app.repository.toggleFavorite(song)
                        SessionResult.RESULT_SUCCESS
                    }
                }
                lyricsCommand.customAction -> cycleDesktopLyrics()
                playModeCommand.customAction -> {
                    val nextMode = MediaBrowseTree.nextCarPlayMode(app.playerController.state.value.playMode)
                    app.playerController.setPlayMode(nextMode)
                    SessionResult.RESULT_SUCCESS
                }
                else -> SessionError.ERROR_NOT_SUPPORTED
            }
            return Futures.immediateFuture(SessionResult(result))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaBrowseTree.buildRootItem(app.repository.settings.value.effectiveAppName)
            val extras = MediaBrowseTree.buildRootContentStyleExtras().apply {
                params?.extras?.let { putAll(it) }
            }
            val rootParams = LibraryParams.Builder()
                .setRecent(params?.isRecent == true)
                .setOffline(params?.isOffline == true)
                .setSuggested(params?.isSuggested == true)
                .setExtras(extras)
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = MediaBrowseTree.getChildren(
                parentId = parentId,
                page = page,
                pageSize = pageSize,
                snapshot = currentBrowseSnapshot(),
            ) ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(
                LibraryResult.ofItemList(ImmutableList.copyOf(children), params)
            )
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = MediaBrowseTree.getItem(
                mediaId = mediaId,
                snapshot = currentBrowseSnapshot(),
                cachedSearchSongs = cachedAutoSearchSongs,
            ) ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(item, null))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            val cleaned = query.trim()
            val localMatches = MediaBrowseTree.searchLocalLibrary(cleaned, currentBrowseSnapshot())
            cachedAutoSearchQuery = cleaned
            cachedAutoSearchSongs = localMatches
            session.notifySearchResultChanged(browser, query, localMatches.size, params)

            if (cleaned.isNotEmpty() && params?.isOffline != true) {
                autoSearchJob?.cancel()
                autoSearchJob = scope.launch {
                    val settings = app.repository.settings.value
                    val online = withTimeoutOrNull(4_500L) {
                        runCatching {
                            app.aggregator.searchSongs(
                                keyword = cleaned,
                                sourceIds = settings.selectedSearchSources,
                                settings = settings,
                                limitPerSource = 6,
                                page = 1,
                            )
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    if (cachedAutoSearchQuery == cleaned && online.isNotEmpty()) {
                        val merged = MediaBrowseTree.mergeSearchResults(localMatches, online, limit = 30)
                        cachedAutoSearchSongs = merged
                        session.notifySearchResultChanged(browser, query, merged.size, params)
                    }
                }
            }
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val cleaned = query.trim()
            val matches = if (cleaned == cachedAutoSearchQuery && cachedAutoSearchSongs.isNotEmpty()) {
                cachedAutoSearchSongs
            } else {
                MediaBrowseTree.searchLocalLibrary(cleaned, currentBrowseSnapshot()).also {
                    cachedAutoSearchQuery = cleaned
                    cachedAutoSearchSongs = it
                }
            }
            val items = MediaBrowseTree.paginate(
                matches.map { MediaBrowseTree.songToPlayableItem(MediaBrowseTree.CTX_SEARCH, it) },
                page,
                pageSize,
            )
            return Futures.immediateFuture(
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            )
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val targetItem = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
            if (targetItem != null && MediaBrowseTree.isBrowseTrackId(targetItem.mediaId)) {
                val resolved = MediaBrowseTree.resolveBrowseSelection(
                    mediaId = targetItem.mediaId,
                    snapshot = currentBrowseSnapshot(),
                    cachedSearchSongs = cachedAutoSearchSongs,
                )
                if (resolved != null) {
                    val (song, queue) = resolved
                    DiagnosticLogger.info("PlaybackSvc", "Android Auto / MediaBrowser play request: [${song.source}] ${song.name}")
                    scope.launch {
                        app.playerController.playSong(
                            song = song,
                            newQueue = queue,
                            startPositionMs = startPositionMs.coerceAtLeast(0L),
                        )
                    }
                }
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
                )
            }
            val voiceQuery = targetItem?.requestMetadata?.searchQuery?.trim().orEmpty()
            if (voiceQuery.isNotEmpty()) {
                DiagnosticLogger.info("PlaybackSvc", "Android Auto voice play query: $voiceQuery")
                scope.launch {
                    playVoiceSearchQuery(voiceQuery)
                }
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
                )
            }
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val st = app.playerController.state.value
            val currentSong = st.currentSong
            if (currentSong != null) {
                DiagnosticLogger.info("PlaybackSvc", "Playback resumption requested by ${controller.packageName}: ${currentSong.name}")
                scope.launch {
                    app.playerController.onSessionPlayRequested()
                }
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
                )
            }
            val snapshot = currentBrowseSnapshot()
            val fallbackQueue = when {
                snapshot.recentPlayed.isNotEmpty() -> snapshot.recentPlayed
                snapshot.favorites.isNotEmpty() -> snapshot.favorites
                snapshot.downloadedSongs.isNotEmpty() -> snapshot.downloadedSongs
                else -> emptyList()
            }
            val first = fallbackQueue.firstOrNull()
            if (first != null) {
                DiagnosticLogger.info("PlaybackSvc", "Cold playback resumption fallback: ${first.name}")
                scope.launch {
                    app.playerController.playSong(first, fallbackQueue)
                }
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
                )
            }
            return super.onPlaybackResumption(mediaSession, controller)
        }
    }

    private suspend fun playVoiceSearchQuery(query: String) {
        val snapshot = currentBrowseSnapshot()
        val local = MediaBrowseTree.searchLocalLibrary(query, snapshot, limit = 20)
        if (local.isNotEmpty()) {
            cachedAutoSearchQuery = query
            cachedAutoSearchSongs = local
            app.playerController.playSong(local.first(), local)
            return
        }
        val settings = app.repository.settings.value
        val online = withTimeoutOrNull(6_000L) {
            runCatching {
                app.aggregator.searchSongs(
                    keyword = query,
                    sourceIds = settings.selectedSearchSources,
                    settings = settings,
                    limitPerSource = 6,
                    page = 1,
                )
            }.getOrDefault(emptyList())
        }.orEmpty()
        if (online.isNotEmpty()) {
            cachedAutoSearchQuery = query
            cachedAutoSearchSongs = online
            app.playerController.playSong(online.first(), online)
        } else {
            DiagnosticLogger.warn("PlaybackSvc", "Voice query produced no playable results: $query")
        }
    }

    private fun isCarController(controller: MediaSession.ControllerInfo): Boolean =
        MediaBrowseTree.isCarControllerPackage(controller.packageName)

    private fun canUseCardActions(session: MediaSession, controller: MediaSession.ControllerInfo): Boolean =
        session.isMediaNotificationController(controller) ||
            controller.uid == applicationInfo.uid || controller.isTrusted || isCarController(controller)

    private fun cycleDesktopLyrics(): Int {
        val repository = app.repository
        if (!Settings.canDrawOverlays(this)) {
            if (repository.settings.value.desktopLyricsEnabled) {
                DesktopLyricsService.setEnabled(this, enabled = false)
            }
            val permissionIntent = DesktopLyricsPermissionActivity.pendingIntent(this)
            // Some SystemUI versions cache the cover PendingIntent: keep its target stable
            // and route to the guide in MainActivity after the user taps the card.
            DesktopLyricsPermissionActivity.cardPermissionRequested = true
            if (!DesktopLyricsPermissionActivity.notifyPermissionRequired(this, permissionIntent)) {
                android.widget.Toast.makeText(this, R.string.media_lyrics_permission_cover, android.widget.Toast.LENGTH_LONG).show()
            }
            return SessionResult.RESULT_SUCCESS
        }
        val current = DesktopLyricsCycle.visibleStep(
            repository.settings.value.desktopLyricsCardStep,
            DesktopLyricsService.overlayState.value == LyricsOverlayState.ATTACHED,
        )
        return when (DesktopLyricsCycle.nextStep(current)) {
            DesktopLyricsCardStep.SHOWN -> {
                // Opening from the card always starts a fresh cycle. Automatic restores preserve lock.
                if (DesktopLyricsService.setEnabled(this, enabled = true, showControls = true, resetCardCycle = true)) {
                    SessionResult.RESULT_SUCCESS
                } else {
                    SessionResult.RESULT_ERROR_INVALID_STATE
                }
            }
            DesktopLyricsCardStep.LOCKED -> {
                repository.setDesktopLyricsCardStep(DesktopLyricsCardStep.LOCKED)
                SessionResult.RESULT_SUCCESS
            }
            DesktopLyricsCardStep.UNLOCKED -> {
                repository.setDesktopLyricsCardStep(DesktopLyricsCardStep.UNLOCKED)
                SessionResult.RESULT_SUCCESS
            }
            DesktopLyricsCardStep.HIDDEN -> {
                DesktopLyricsService.setEnabled(this, enabled = false)
                SessionResult.RESULT_SUCCESS
            }
        }
    }

    private fun cardButtons(isFavorite: Boolean, lyricsStep: DesktopLyricsCardStep): List<CommandButton> = listOf(
        CommandButton.Builder(if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setSessionCommand(favoriteCommand)
            .setDisplayName(getString(if (isFavorite) R.string.media_unfavorite else R.string.media_favorite))
            .build(),
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(when (lyricsStep) {
                DesktopLyricsCardStep.HIDDEN -> R.drawable.ic_media_lyrics_off
                DesktopLyricsCardStep.SHOWN -> R.drawable.ic_media_lyrics_on
                DesktopLyricsCardStep.LOCKED -> R.drawable.ic_media_lyrics_locked
                DesktopLyricsCardStep.UNLOCKED -> R.drawable.ic_media_lyrics_on
            })
            .setSessionCommand(lyricsCommand)
            .setDisplayName(getString(when (lyricsStep) {
                DesktopLyricsCardStep.HIDDEN -> R.string.media_lyrics_on
                DesktopLyricsCardStep.SHOWN -> R.string.media_lyrics_lock
                DesktopLyricsCardStep.LOCKED -> R.string.media_lyrics_unlock
                DesktopLyricsCardStep.UNLOCKED -> R.string.media_lyrics_off
            }))
            .build(),
    )

    private fun carButtons(isFavorite: Boolean, playMode: PlayMode): List<CommandButton> = listOf(
        CommandButton.Builder(if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setSessionCommand(favoriteCommand)
            .setDisplayName(getString(if (isFavorite) R.string.media_unfavorite else R.string.media_favorite))
            .build(),
        CommandButton.Builder(
            when (playMode) {
                PlayMode.ORDER -> CommandButton.ICON_REPEAT_ALL
                PlayMode.SHUFFLE -> CommandButton.ICON_SHUFFLE_ON
                PlayMode.SINGLE -> CommandButton.ICON_REPEAT_ONE
                PlayMode.HEART -> CommandButton.ICON_SHUFFLE_STAR
            }
        )
            .setSessionCommand(playModeCommand)
            .setDisplayName(getString(
                when (playMode) {
                    PlayMode.ORDER -> R.string.media_mode_order
                    PlayMode.SHUFFLE -> R.string.media_mode_shuffle
                    PlayMode.SINGLE -> R.string.media_mode_single
                    PlayMode.HEART -> R.string.media_mode_heart
                }
            ))
            .build(),
    )

    override fun onCreate() {
        super.onCreate()

        // Per-URL isolated header injection + responsive streaming timeouts (avoids 20s+ hangs on stalled CDNs)
        val headerClient = HttpClientFactory.client.newBuilder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(16, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor(Interceptor { chain ->
                val orig = chain.request()
                val b = orig.newBuilder()
                val perUrlHeaders = AudioCacheManager.headersForUrl(orig.url.toString())
                if (perUrlHeaders.isNotEmpty()) {
                    perUrlHeaders.forEach { (k, v) ->
                        if (k.isNotBlank() && v.isNotBlank()) b.header(k, v)
                    }
                } else if (orig.header("User-Agent") == null) {
                    b.header("User-Agent", HttpClientFactory.UA_CHROME)
                }
                chain.proceed(b.build())
            })
            .build()

        val httpFactory = OkHttpDataSource.Factory(headerClient)

        // Play-and-cache disk layer for HTTP/HTTPS streams (local file:// & content:// bypass cache via DefaultDataSource)
        val cacheHttpFactory = CacheDataSource.Factory()
            .setCache(AudioCacheManager.getCache(this))
            .setUpstreamDataSourceFactory(httpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val dataSourceFactory = DefaultDataSource.Factory(this, cacheHttpFactory)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 18_000,
                /* maxBufferMs = */ 55_000,
                /* bufferForPlaybackMs = */ 600,
                /* bufferForPlaybackAfterRebufferMs = */ 1_500,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        surroundProcessor.applySettings(app.repository.settings.value)
        PlaybackWaveform.enabled = app.repository.settings.value.waveformEnabled
        scope.launch {
            app.repository.settings.map { it.waveformEnabled }.distinctUntilChanged().collect {
                PlaybackWaveform.enabled = it
            }
        }
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val sink = DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(surroundProcessor))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
                return object : ForwardingAudioSink(sink) {
                    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
                        surroundProcessor.streamOffsetUs = outputStreamOffsetUs
                        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
                    }

                    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
                        // The sink may retry a buffer. Only PCM actually consumed by the
                        // processor is measured, never the same decoder input twice.
                        surroundProcessor.presentationUs = presentationTimeUs
                        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
                    }

                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        val positionUs = super.getCurrentPositionUs(sourceEnded)
                        PlaybackWaveform.moveHead(positionUs)
                        return positionUs
                    }

                    override fun flush() {
                        PlaybackWaveform.clear()
                        super.flush()
                    }

                    override fun reset() {
                        PlaybackWaveform.clear()
                        super.reset()
                    }

                    override fun release() {
                        PlaybackWaveform.clear()
                        super.release()
                    }
                }
            }
        }

        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        if (exoPlayer.audioSessionId != C.AUDIO_SESSION_ID_UNSET && exoPlayer.audioSessionId != 0) {
            audioEffects.attach(exoPlayer.audioSessionId, app.repository.settings.value)
        }
        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId != 0) {
                    audioEffects.attach(audioSessionId, app.repository.settings.value)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val reasonLabel = when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "user_request"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio_focus_loss"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "audio_becoming_noisy"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "remote"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "end_of_media_item"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "suppressed_too_long"
                    else -> "reason_$reason"
                }
                Log.i("GoMusicPlayback", "playWhenReady=$playWhenReady reason=$reason")
                DiagnosticLogger.info("PlaybackSvc", "playWhenReady=$playWhenReady reason=$reasonLabel($reason)")
                if (!playWhenReady) endTransitionGuard(refreshNotification = true)
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                Log.i("GoMusicPlayback", "suppression=$playbackSuppressionReason")
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                    DiagnosticLogger.info("PlaybackSvc", "playbackSuppressed reason=$playbackSuppressionReason")
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                Log.i("GoMusicPlayback", "state=$playbackState")
                when (playbackState) {
                    Player.STATE_ENDED -> {
                        // Keep FGS + CPU wake lock across the gap until PlayerController starts the next item
                        // (runs before MediaSession's own listener calls onUpdateNotificationInternal).
                        if (exoPlayer.playWhenReady && app.playerController.willAutoAdvanceOnTrackEnd()) {
                            beginTransitionGuard()
                        }
                    }
                    Player.STATE_READY -> endTransitionGuard(refreshNotification = false)
                    Player.STATE_IDLE -> {
                        if (exoPlayer.playerError == null && !app.playerController.shouldKeepForegroundForTransition()) {
                            endTransitionGuard(refreshNotification = true)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w("GoMusicPlayback", "playback error ${error.errorCodeName}")
                DiagnosticLogger.warn("PlaybackSvc", "ExoPlayer error=${error.errorCodeName}(${error.errorCode})", error.cause ?: error)
                if (exoPlayer.playWhenReady) {
                    beginTransitionGuard()
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                updatePlaybackActive()
            }
        })

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(DesktopLyricsPermissionActivity.EXTRA_FROM_MEDIA_CARD, true)
        }
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // Older Android versions render the MediaStyle notification action list.
        setMediaNotificationProvider(object : DefaultMediaNotificationProvider(this) {
            override fun getMediaButtons(
                session: MediaSession,
                playerCommands: Player.Commands,
                mediaButtonPreferences: ImmutableList<CommandButton>,
                showPauseButton: Boolean,
            ): ImmutableList<CommandButton> {
                val buttons = super.getMediaButtons(session, playerCommands, mediaButtonPreferences, showPauseButton)
                val heart = buttons.firstOrNull { it.sessionCommand == favoriteCommand } ?: return buttons
                return ImmutableList.copyOf(listOf(heart) + buttons.filterNot { it == heart })
            }
        })

        player = exoPlayer
        val initialSettings = app.repository.settings.value
        val session = MediaLibrarySession.Builder(this, QueuePlayer(exoPlayer), playbackCallback)
            .setSessionActivity(openAppIntent)
            .setMediaButtonPreferences(cardButtons(
                app.repository.isFavorite(app.playerController.state.value.currentSong),
                DesktopLyricsCycle.visibleStep(
                    initialSettings.desktopLyricsCardStep,
                    DesktopLyricsService.overlayState.value == LyricsOverlayState.ATTACHED,
                ),
            ))
            .build()
        mediaSession = session
        DesktopLyricsService.backgroundAttachHook = lyricsAttachHook
        DesktopLyricsService.backgroundUnbindHook = lyricsUnbindHook
        scope.launch {
            app.repository.settings.map { it.desktopLyricsEnabled }.distinctUntilChanged().collect { enabled ->
                if (!enabled) unbindDesktopLyrics()
            }
        }
        scope.launch {
            app.repository.settings
                .map { s ->
                    listOf(
                        s.eqEnabled,
                        s.eqPreset,
                        s.normalizedEqBands,
                        s.bassBoostStrength,
                        s.surroundEnabled,
                        s.surroundPreset,
                        s.normalizedSurroundStrength,
                        s.volumeLevelingEnabled,
                    )
                }
                .distinctUntilChanged()
                .collect {
                    val p = player
                    val sid = p?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
                    val currentSettings = app.repository.settings.value
                    surroundProcessor.applySettings(currentSettings)
                    if (sid != C.AUDIO_SESSION_ID_UNSET && sid != 0) {
                        audioEffects.attach(sid, currentSettings)
                    } else {
                        audioEffects.applySettings(currentSettings)
                    }
                }
        }
        scope.launch {
            app.playerController.state
                .map { it.isResolving to it.playRequested }
                .distinctUntilChanged()
                .collect { (resolving, requested) ->
                    if (resolving && requested) {
                        beginTransitionGuard()
                    } else if (!resolving && !requested) {
                        endTransitionGuard(refreshNotification = true)
                    }
                }
        }
        scope.launch {
            combine(
                playbackActive,
                app.repository.settings.map { it.desktopLyricsEnabled }.distinctUntilChanged(),
                DesktopLyricsService.overlayState,
            ) { active, requested, overlay -> active && requested && overlay.canRestore }
                .distinctUntilChanged().collectLatest { missing ->
                    // Let the old service finish tearing down before the restore request.
                    if (missing) {
                        delay(450L)
                        DesktopLyricsService.restoreIfRequested(this@MusicPlaybackService)
                    }
                }
        }
        scope.launch {
            combine(
                app.playerController.state.map { it.currentSong?.uniqueKey }.distinctUntilChanged(),
                app.repository.favorites,
                app.repository.settings.map { it.desktopLyricsCardStep }.distinctUntilChanged(),
                DesktopLyricsService.overlayState,
                app.playerController.state.map { it.playMode }.distinctUntilChanged(),
            ) { songKey, favorites, requestedStep, overlay, playMode ->
                Triple(
                    songKey != null && favorites.any { it.uniqueKey == songKey },
                    DesktopLyricsCycle.visibleStep(requestedStep, overlay == LyricsOverlayState.ATTACHED),
                    playMode,
                )
            }.distinctUntilChanged().collect { (favorite, lyricsStep, playMode) ->
                session.setMediaButtonPreferences(cardButtons(favorite, lyricsStep))
                val carPrefs = carButtons(favorite, playMode)
                session.connectedControllers.forEach { ctrl ->
                    if (isCarController(ctrl)) {
                        session.setMediaButtonPreferences(ctrl, carPrefs)
                    }
                }
                if (lyricsStep != DesktopLyricsCardStep.HIDDEN) {
                    DesktopLyricsPermissionActivity.cancelPrompt(this@MusicPlaybackService)
                }
            }
        }
        // Live-refresh Android Auto / external MediaBrowser trees when library contents change
        scope.launch {
            app.repository.favorites.collect { list ->
                session.notifyChildrenChanged(MediaBrowseTree.FOLDER_FAVORITES_ID, list.size, null)
                session.notifyChildrenChanged(MediaBrowseTree.ROOT_ID, MediaBrowseTree.rootFolderCount(currentBrowseSnapshot()), null)
            }
        }
        scope.launch {
            app.repository.recentPlayed.collect { list ->
                session.notifyChildrenChanged(MediaBrowseTree.FOLDER_RECENT_ID, list.size, null)
            }
        }
        scope.launch {
            app.repository.collections.collect { cols ->
                session.notifyChildrenChanged(MediaBrowseTree.FOLDER_COLLECTIONS_ID, cols.size, null)
                session.notifyChildrenChanged(MediaBrowseTree.ROOT_ID, MediaBrowseTree.rootFolderCount(currentBrowseSnapshot()), null)
            }
        }
        scope.launch {
            app.downloadManager.tasks
                .map { MediaBrowseTree.buildAutoDownloadedSongs(it).size }
                .distinctUntilChanged()
                .collect { count ->
                    session.notifyChildrenChanged(MediaBrowseTree.FOLDER_DOWNLOADED_ID, count, null)
                    session.notifyChildrenChanged(MediaBrowseTree.ROOT_ID, MediaBrowseTree.rootFolderCount(currentBrowseSnapshot()), null)
                }
        }
    }

    private fun updatePlaybackActive() {
        val p = player
        playbackActive.value = transitionGuardActive ||
            (p != null && p.playWhenReady &&
                (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING))
    }

    private fun beginTransitionGuard() {
        transitionGuardActive = true
        updatePlaybackActive()
        runCatching {
            val wl = transitionWakeLock ?: (getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GoMusicDL:TrackTransition")
                ?.apply { setReferenceCounted(false) }
                ?.also { transitionWakeLock = it })
            wl?.acquire(TRANSITION_GUARD_TIMEOUT_MS)
        }
        transitionGuardJob?.cancel()
        transitionGuardJob = scope.launch {
            delay(TRANSITION_GUARD_TIMEOUT_MS)
            endTransitionGuard(refreshNotification = true)
        }
    }

    private fun endTransitionGuard(refreshNotification: Boolean) {
        val wasActive = transitionGuardActive
        transitionGuardActive = false
        transitionGuardJob?.cancel()
        transitionGuardJob = null
        runCatching { transitionWakeLock?.takeIf { it.isHeld }?.release() }
        updatePlaybackActive()
        if (wasActive && refreshNotification) {
            mediaSession?.let { session ->
                val p = player
                val ongoing = p != null && p.playWhenReady &&
                    (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
                if (!ongoing) super.onUpdateNotification(session, false)
            }
        }
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val keepFg = startInForegroundRequired ||
            transitionGuardActive ||
            app.playerController.shouldKeepForegroundForTransition()
        super.onUpdateNotification(session, keepFg)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        DiagnosticLogger.info("PlaybackSvc", "onTaskRemoved playbackActive=${playbackActive.value}")
        // IDLE/ENDED can keep playWhenReady set; only an actually ongoing stream keeps the service.
        if (!playbackActive.value) {
            DesktopLyricsService.hideTemporarily(this)
            unbindDesktopLyrics()
            app.playerController.releaseControllerForIdleTaskRemoval()
            stopSelf()
        }
    }

    override fun onDestroy() {
        DiagnosticLogger.info("PlaybackSvc", "onDestroy")
        if (DesktopLyricsService.backgroundAttachHook === lyricsAttachHook) {
            DesktopLyricsService.backgroundAttachHook = null
        }
        if (DesktopLyricsService.backgroundUnbindHook === lyricsUnbindHook) {
            DesktopLyricsService.backgroundUnbindHook = null
        }
        unbindDesktopLyrics()
        transitionGuardActive = false
        transitionGuardJob?.cancel()
        runCatching { transitionWakeLock?.takeIf { it.isHeld }?.release() }
        transitionWakeLock = null
        scope.cancel()
        audioEffects.release()
        DesktopLyricsPermissionActivity.cancelPrompt(this)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }

    companion object {
        private const val TRANSITION_GUARD_TIMEOUT_MS = 22_000L
    }
}
