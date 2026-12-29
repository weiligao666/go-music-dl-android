package com.gomusicdl.android.player

/** One history entry per queue selection. Rebuffering, pause, retry and changing source keep the entry. */
internal class RecentPlayTracker {
    private var recorded: String? = null

    fun newSelection() {
        recorded = null
    }

    fun started(queueKey: String, mediaId: String?, playing: Boolean): Boolean {
        if (!playing || mediaId != queueKey || recorded == queueKey) return false
        recorded = queueKey
        return true
    }
}
