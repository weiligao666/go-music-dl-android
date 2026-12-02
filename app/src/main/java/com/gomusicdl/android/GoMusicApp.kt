package com.gomusicdl.android

import android.app.Application
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.DownloadManager
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.PlayerController

class GoMusicApp : Application() {

    lateinit var repository: AppRepository
        private set

    lateinit var aggregator: MusicAggregator
        private set

    lateinit var downloadManager: DownloadManager
        private set

    lateinit var playerController: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = AppRepository(this)
        aggregator = MusicAggregator().apply {
            updateCookies(repository.cookies.value)
        }
        downloadManager = DownloadManager(this, aggregator, repository)
        playerController = PlayerController(this, aggregator, repository)
        if (repository.settings.value.desktopLyricsEnabled) {
            DesktopLyricsService.sync(this, true)
        }
    }

    companion object {
        lateinit var instance: GoMusicApp
            private set
    }
}
