package com.gomusicdl.android

import android.app.Application
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.DiagnosticLogger
import com.gomusicdl.android.data.DownloadManager
import com.gomusicdl.android.di.AppContainer
import com.gomusicdl.android.di.DefaultAppContainer
import com.gomusicdl.android.engine.BilingualLyricTranslator
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.PodcastProvider
import com.gomusicdl.android.player.PlayerController

class GoMusicApp : Application() {

    lateinit var container: AppContainer
        private set

    val repository: AppRepository get() = container.repository
    val aggregator: MusicAggregator get() = container.aggregator
    val downloadManager: DownloadManager get() = container.downloadManager
    val playerController: PlayerController get() = container.playerController

    override fun onCreate() {
        super.onCreate()
        instance = this
        DiagnosticLogger.init(this)
        BilingualLyricTranslator.initDiskCache(cacheDir)
        PodcastProvider.initDiskCache(cacheDir)
        container = DefaultAppContainer(this)
    }

    companion object {
        lateinit var instance: GoMusicApp
            private set
    }
}
