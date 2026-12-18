package com.gomusicdl.android.di

import android.app.Application
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.DownloadManager
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.player.PlayerController

/**
 * Explicit Dependency Injection container decoupling domain repositories, network engines,
 * download queues, and media playback controllers from Android Activity/ViewModel instantiation.
 */
interface AppContainer {
    val repository: AppRepository
    val circuitBreaker: SourceCircuitBreaker
    val aggregator: MusicAggregator
    val downloadManager: DownloadManager
    val playerController: PlayerController
}

class DefaultAppContainer(application: Application) : AppContainer {

    override val repository: AppRepository = AppRepository(application)

    override val circuitBreaker: SourceCircuitBreaker = SourceCircuitBreaker()

    override val aggregator: MusicAggregator = MusicAggregator(circuitBreaker).apply {
        updateCookies(repository.cookies.value)
    }

    override val downloadManager: DownloadManager =
        DownloadManager(application, aggregator, repository)

    override val playerController: PlayerController =
        PlayerController(application, aggregator, repository) {
            downloadManager.tasks.value
        }
}
