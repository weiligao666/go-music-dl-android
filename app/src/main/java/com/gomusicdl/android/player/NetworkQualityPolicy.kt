package com.gomusicdl.android.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality

enum class NetworkTransport(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("移动网络"),
    OFFLINE("无网络"),
    OTHER("其他网络"),
}

object NetworkQualityPolicy {

    fun detectTransport(context: Context): NetworkTransport {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return NetworkTransport.OTHER
        val active = cm.activeNetwork ?: return NetworkTransport.OFFLINE
        val caps = cm.getNetworkCapabilities(active) ?: return NetworkTransport.OFFLINE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkTransport.OFFLINE
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransport.CELLULAR
            else -> NetworkTransport.OTHER
        }
    }

    /**
     * Resolves the effective playback quality given user settings, active network transport,
     * and an optional explicit per-track quality override.
     */
    fun effectivePlaybackQuality(
        settings: AppSettings,
        transport: NetworkTransport,
        explicitQuality: AudioQuality? = null,
    ): AudioQuality {
        if (explicitQuality != null) return explicitQuality
        if (!settings.separateNetworkQuality) return settings.defaultQuality
        return when (transport) {
            NetworkTransport.WIFI -> settings.wifiPlayQuality
            NetworkTransport.CELLULAR -> settings.cellularPlayQuality
            NetworkTransport.OFFLINE, NetworkTransport.OTHER -> settings.defaultQuality
        }
    }

    fun shouldBlockDownloadForNetwork(settings: AppSettings, transport: NetworkTransport): Boolean =
        settings.wifiOnlyDownload && transport == NetworkTransport.CELLULAR

    fun shouldBlockDownloadForContext(context: Context, settings: AppSettings): Boolean =
        shouldBlockDownloadForNetwork(settings, detectTransport(context))
}
