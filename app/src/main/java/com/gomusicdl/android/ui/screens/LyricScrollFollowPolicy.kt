package com.gomusicdl.android.ui.screens

/**
 * Snapshot of a visible LazyColumn item for resolving which lyric line crosses the viewport center.
 */
data class VisibleLyricItem(
    val listIndex: Int,
    val offsetPx: Int,
    val sizePx: Int,
)

/**
 * Pure state machine governing full-screen lyrics auto-scroll vs user free-browsing mode.
 *
 * Design principles:
 * - User drag immediately pauses auto-scroll so lyrics never snap back mid-reading.
 * - Playback continues normally and the currently sung line stays highlighted.
 * - Auto-follow resumes only on explicit user intent (tap "回到当前", tap a lyric line to seek,
 *   toggle follow mode) or context change (switching song / re-opening lyrics view).
 */
data class LyricScrollFollowState(
    val isUserBrowsing: Boolean = false,
    val snapToken: Int = 0,
    val lastSongKey: String = "",
) {
    fun onUserDragStarted(): LyricScrollFollowState =
        if (isUserBrowsing) this else copy(isUserBrowsing = true)

    fun onToggleBrowsing(): LyricScrollFollowState =
        if (isUserBrowsing) copy(isUserBrowsing = false, snapToken = snapToken + 1)
        else copy(isUserBrowsing = true)

    fun onReturnToCurrent(): LyricScrollFollowState =
        copy(isUserBrowsing = false, snapToken = snapToken + 1)

    fun onLineTappedToSeek(): LyricScrollFollowState =
        copy(isUserBrowsing = false, snapToken = snapToken + 1)

    fun onSongChanged(songKey: String): LyricScrollFollowState =
        if (songKey == lastSongKey) this
        else LyricScrollFollowState(isUserBrowsing = false, snapToken = snapToken + 1, lastSongKey = songKey)

    fun onLyricsVisibilityChanged(visible: Boolean): LyricScrollFollowState =
        if (visible) copy(isUserBrowsing = false, snapToken = snapToken + 1)
        else copy(isUserBrowsing = false)

    fun shouldAutoScroll(lyricsVisible: Boolean, activeIdx: Int, totalLines: Int): Boolean =
        lyricsVisible && !isUserBrowsing && activeIdx in 0 until totalLines

    companion object {
        /** Computes LazyColumn item index (accounting for top spacer) and negative viewport offset for natural focus. */
        fun computeScrollTarget(
            activeIdx: Int,
            viewportHeightPx: Int,
            headerItemCount: Int = 1,
        ): Pair<Int, Int> {
            val itemIndex = (activeIdx + headerItemCount).coerceAtLeast(0)
            val offsetPx = if (viewportHeightPx > 0) -(viewportHeightPx * 0.34f).toInt() else 0
            return itemIndex to offsetPx
        }

        /** Finds the lyric index closest to the vertical center line of the lyrics viewport. */
        fun findCenterLyricIndex(
            visibleItems: List<VisibleLyricItem>,
            viewportCenterY: Int,
            lineCount: Int,
            headerItemCount: Int = 1,
        ): Int? {
            if (lineCount <= 0 || visibleItems.isEmpty()) return null
            var bestIdx: Int? = null
            var bestDist = Int.MAX_VALUE
            for (item in visibleItems) {
                val lyricIdx = item.listIndex - headerItemCount
                if (lyricIdx !in 0 until lineCount) continue
                val itemCenter = item.offsetPx + item.sizePx / 2
                val dist = kotlin.math.abs(itemCenter - viewportCenterY)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = lyricIdx
                }
            }
            return bestIdx
        }
    }
}
