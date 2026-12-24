package com.gomusicdl.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.DiagnosticLogger
import com.gomusicdl.android.data.DownloadManager
import com.gomusicdl.android.di.AppContainer
import com.gomusicdl.android.di.DefaultAppContainer
import com.gomusicdl.android.engine.BilingualLyricTranslator
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.PodcastProvider
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.PlayerController

class GoMusicApp : Application() {

    lateinit var container: AppContainer
        private set

    val repository: AppRepository get() = container.repository
    val aggregator: MusicAggregator get() = container.aggregator
    val downloadManager: DownloadManager get() = container.downloadManager
    val playerController: PlayerController get() = container.playerController

    private var startedActivityCount: Int = 0
    private var isChangingConfigurations: Boolean = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        DiagnosticLogger.init(this)
        BilingualLyricTranslator.initDiskCache(cacheDir)
        PodcastProvider.initDiskCache(cacheDir)
        container = DefaultAppContainer(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit

            override fun onActivityStarted(activity: Activity) {
                startedActivityCount++
                if (!isChangingConfigurations && startedActivityCount == 1) {
                    DesktopLyricsService.setAppInForeground(this@GoMusicApp, true)
                }
                isChangingConfigurations = false
            }

            override fun onActivityStopped(activity: Activity) {
                isChangingConfigurations = activity.isChangingConfigurations
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (!isChangingConfigurations && startedActivityCount == 0) {
                    DesktopLyricsService.setAppInForeground(this@GoMusicApp, false)
                }
            }
        })
    }

    companion object {
        lateinit var instance: GoMusicApp
            private set
    }
}
