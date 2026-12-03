package com.gomusicdl.android.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.MainActivity
import com.gomusicdl.android.R
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.Interceptor

@OptIn(UnstableApi::class)
class MusicPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as GoMusicApp
    private val favoriteCommand = SessionCommand("com.gomusicdl.android.media.TOGGLE_FAVORITE", Bundle.EMPTY)
    private val lyricsCommand = SessionCommand("com.gomusicdl.android.media.TOGGLE_DESKTOP_LYRICS", Bundle.EMPTY)

    // ExoPlayer holds the resolved track, while the app owns the full (possibly remote) queue.
    private inner class QueuePlayer(private val delegate: ExoPlayer) : ForwardingSimpleBasePlayer(delegate) {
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

    private val playbackCallback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            if (!canUseCardActions(session, controller)) return result
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(result.availableSessionCommands.buildUpon()
                    .add(favoriteCommand).add(lyricsCommand).build())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (!canUseCardActions(session, controller)) {
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
            }
            val result = when (customCommand.customAction) {
                favoriteCommand.customAction -> {
                    val song = app.playerController.state.value.currentSong
                    if (song == null) SessionResult.RESULT_ERROR_INVALID_STATE else {
                        app.repository.toggleFavorite(song)
                        SessionResult.RESULT_SUCCESS
                    }
                }
                lyricsCommand.customAction -> cycleDesktopLyrics()
                else -> SessionResult.RESULT_ERROR_NOT_SUPPORTED
            }
            return Futures.immediateFuture(SessionResult(result))
        }
    }

    private fun canUseCardActions(session: MediaSession, controller: MediaSession.ControllerInfo): Boolean =
        session.isMediaNotificationController(controller) ||
            controller.uid == applicationInfo.uid || controller.isTrusted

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
        return when (DesktopLyricsCycle.nextStep(repository.settings.value.desktopLyricsCardStep)) {
            DesktopLyricsCardStep.SHOWN -> {
                if (DesktopLyricsService.setEnabled(this, enabled = true, showControls = true)) {
                    SessionResult.RESULT_SUCCESS
                } else {
                    SessionResult.RESULT_ERROR_INVALID_STATE
                }
            }
            DesktopLyricsCardStep.LOCKED -> {
                repository.updateSettings { it.copy(desktopLyricsLocked = true) }
                SessionResult.RESULT_SUCCESS
            }
            DesktopLyricsCardStep.UNLOCKED -> {
                repository.updateSettings {
                    it.copy(desktopLyricsLocked = false, desktopLyricsCloseOnNextTap = true)
                }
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

    override fun onCreate() {
        super.onCreate()

        // Per-URL isolated header injection (eliminates cross-platform header leakage on fast skips)
        val headerClient = HttpClientFactory.downloadClient.newBuilder()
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

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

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
        val session = MediaSession.Builder(this, QueuePlayer(exoPlayer))
            .setSessionActivity(openAppIntent)
            .setCallback(playbackCallback)
            .setMediaButtonPreferences(cardButtons(
                app.repository.isFavorite(app.playerController.state.value.currentSong),
                initialSettings.desktopLyricsCardStep,
            ))
            .build()
        mediaSession = session
        scope.launch {
            combine(
                app.playerController.state.map { it.currentSong?.uniqueKey }.distinctUntilChanged(),
                app.repository.favorites,
                app.repository.settings.map { it.desktopLyricsCardStep }.distinctUntilChanged(),
            ) { songKey, favorites, lyricsStep ->
                (songKey != null && favorites.any { it.uniqueKey == songKey }) to lyricsStep
            }.distinctUntilChanged().collect { (favorite, lyricsStep) ->
                session.setMediaButtonPreferences(cardButtons(favorite, lyricsStep))
                if (lyricsStep != DesktopLyricsCardStep.HIDDEN) {
                    DesktopLyricsPermissionActivity.cancelPrompt(this@MusicPlaybackService)
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        DesktopLyricsPermissionActivity.cancelPrompt(this)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }
}
