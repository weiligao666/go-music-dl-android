package com.gomusicdl.android

import com.gomusicdl.android.data.DownloadFailureAction
import com.gomusicdl.android.data.DownloadRetryPolicy
import com.gomusicdl.android.data.RangeResumeMode
import com.gomusicdl.android.engine.TimedLruCache
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.BrowseLibrarySnapshot
import com.gomusicdl.android.player.MAX_CONTROLLER_RECONNECT_ATTEMPTS
import com.gomusicdl.android.player.MediaBrowseTree
import com.gomusicdl.android.player.NetworkTransport
import com.gomusicdl.android.player.nextControllerReconnectDelayMs
import com.gomusicdl.android.ui.screens.LyricScrollFollowState
import com.gomusicdl.android.ui.screens.VisibleLyricItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.SocketTimeoutException

class V171FeaturesTest {

    // ==================== 1. TimedLruCache (Search & Stream Short-Term Cache) ====================

    @Test
    fun timedLruCache_respectsTtlEvictionAndInvalidation() {
        var now = 1_000L
        val cache = TimedLruCache<String, String>(maxEntries = 2, ttlMs = 5_000L, clockMs = { now })

        cache.put("k1", "v1")
        cache.put("k2", "v2")
        assertEquals("v1", cache.get("k1")) // k1 becomes MRU, k2 becomes LRU

        cache.put("k3", "v3") // evicts k2
        assertNull(cache.get("k2"))
        assertEquals("v1", cache.get("k1"))
        assertEquals("v3", cache.get("k3"))

        // Expire k1 & k3 after TTL
        now += 5_001L
        assertNull(cache.get("k1"))
        assertNull(cache.get("k3"))

        cache.put("k4", "v4")
        cache.invalidate("k4")
        assertNull(cache.get("k4"))
        assertEquals(0, cache.size())
    }

    // ==================== 2. Playback Recovery Controller Reconnect Backoff ====================

    @Test
    fun controllerReconnectDelay_isBoundedAndExponential() {
        assertEquals(4, MAX_CONTROLLER_RECONNECT_ATTEMPTS)
        assertEquals(500L, nextControllerReconnectDelayMs(-1))
        assertEquals(500L, nextControllerReconnectDelayMs(0))
        assertEquals(1_500L, nextControllerReconnectDelayMs(1))
        assertEquals(3_000L, nextControllerReconnectDelayMs(2))
        assertEquals(6_000L, nextControllerReconnectDelayMs(3))
        assertEquals(6_000L, nextControllerReconnectDelayMs(10))
    }

    // ==================== 3. Android Auto Offline Folder, Hybrid Search & Car Mode ====================

    @Test
    fun androidAutoBrowseTree_exposesDownloadedFolderAndResolvesOfflineQueue() {
        val s1 = Song(id = "1", name = "夜曲", artist = "周杰伦", source = "netease")
        val s2 = Song(id = "2", name = "稻香", artist = "周杰伦", source = "qq")
        val tasks = listOf(
            DownloadTask(
                id = "t1",
                song = s1,
                status = DownloadStatus.COMPLETED,
                savedUri = "content://media/external/audio/media/101",
                ext = "flac",
            ),
            DownloadTask(
                id = "t2",
                song = s1, // duplicate song key
                status = DownloadStatus.SKIPPED,
                savedUri = "content://media/external/audio/media/101",
                ext = "flac",
            ),
            DownloadTask(
                id = "t3",
                song = s2,
                status = DownloadStatus.FAILED,
                savedUri = "",
            ),
        )

        val downloaded = MediaBrowseTree.buildAutoDownloadedSongs(tasks)
        assertEquals(1, downloaded.size)
        assertTrue(downloaded.first().isLocal)
        assertEquals("content://media/external/audio/media/101", downloaded.first().localUri)
        assertEquals("flac", downloaded.first().ext)

        val snapshot = BrowseLibrarySnapshot(
            favorites = emptyList(),
            recentPlayed = emptyList(),
            collections = emptyList(),
            collectionSongsLookup = { emptyList() },
            downloadedSongs = downloaded,
        )

        val root = MediaBrowseTree.getChildren(MediaBrowseTree.ROOT_ID, 0, 10, snapshot)!!
        assertEquals(4, MediaBrowseTree.rootFolderCount(snapshot))
        assertTrue(root.any { it.mediaId == MediaBrowseTree.FOLDER_DOWNLOADED_ID })

        val dlItems = MediaBrowseTree.getChildren(MediaBrowseTree.FOLDER_DOWNLOADED_ID, 0, 10, snapshot)!!
        assertEquals(1, dlItems.size)
        val resolved = MediaBrowseTree.resolveBrowseSelection(dlItems.first().mediaId, snapshot)
        assertNotNull(resolved)
        assertEquals(s1.uniqueKey, resolved!!.first.uniqueKey)
        assertTrue(resolved.first.isLocal)
    }

    @Test
    fun androidAutoHelpers_mergeHybridSearchAndCycleCarPlayMode() {
        val local = listOf(Song(id = "1", name = "晴天", artist = "周杰伦", source = "netease"))
        val online = listOf(
            Song(id = "99", name = "晴天", artist = "周杰伦", source = "qq"), // duplicate title+artist
            Song(id = "100", name = "七里香", artist = "周杰伦", source = "qq"),
        )
        val merged = MediaBrowseTree.mergeSearchResults(local, online, limit = 10)
        assertEquals(listOf("1", "100"), merged.map { it.id })

        assertEquals(PlayMode.SHUFFLE, MediaBrowseTree.nextCarPlayMode(PlayMode.ORDER))
        assertEquals(PlayMode.SINGLE, MediaBrowseTree.nextCarPlayMode(PlayMode.SHUFFLE))
        assertEquals(PlayMode.ORDER, MediaBrowseTree.nextCarPlayMode(PlayMode.SINGLE))
        assertEquals(PlayMode.ORDER, MediaBrowseTree.nextCarPlayMode(PlayMode.HEART))

        assertTrue(MediaBrowseTree.isCarControllerPackage("com.google.android.projection.gearhead"))
        assertTrue(MediaBrowseTree.isCarControllerPackage("com.android.car.media"))
        assertFalse(MediaBrowseTree.isCarControllerPackage("com.android.systemui"))
    }

    // ==================== 4. Download Retry Policy, Network Gating & HTTP Range Resume ====================

    @Test
    fun downloadStatus_waitingNetworkIsActiveWithoutHoldingForegroundService() {
        assertTrue(DownloadStatus.WAITING_NETWORK.isActive)
        assertFalse(DownloadStatus.WAITING_NETWORK.requiresForegroundService)
        assertTrue(DownloadStatus.DOWNLOADING.requiresForegroundService)
        assertFalse(DownloadStatus.COMPLETED.isActive)
        assertFalse(DownloadStatus.COMPLETED.requiresForegroundService)
    }

    @Test
    fun downloadRetryPolicy_classifiesTransportHttpStatusAndExceptions() {
        assertFalse(DownloadRetryPolicy.canDownloadOnTransport(NetworkTransport.OFFLINE, wifiOnly = false))
        assertFalse(DownloadRetryPolicy.canDownloadOnTransport(NetworkTransport.CELLULAR, wifiOnly = true))
        assertTrue(DownloadRetryPolicy.canDownloadOnTransport(NetworkTransport.CELLULAR, wifiOnly = false))
        assertTrue(DownloadRetryPolicy.canDownloadOnTransport(NetworkTransport.WIFI, wifiOnly = true))

        assertEquals(DownloadFailureAction.RETRY_WITH_REFRESH, DownloadRetryPolicy.classifyHttpStatus(403, hasPartialFile = false))
        assertEquals(DownloadFailureAction.RETRY_WITH_REFRESH, DownloadRetryPolicy.classifyHttpStatus(410, hasPartialFile = true))
        assertEquals(DownloadFailureAction.RETRY_WITH_REFRESH, DownloadRetryPolicy.classifyHttpStatus(416, hasPartialFile = true))
        assertEquals(DownloadFailureAction.FAIL_PERMANENT, DownloadRetryPolicy.classifyHttpStatus(416, hasPartialFile = false))
        assertEquals(DownloadFailureAction.RETRY_SAME_URL, DownloadRetryPolicy.classifyHttpStatus(503, hasPartialFile = true))
        assertEquals(DownloadFailureAction.FAIL_PERMANENT, DownloadRetryPolicy.classifyHttpStatus(404, hasPartialFile = false))

        assertEquals(
            DownloadFailureAction.WAIT_NETWORK,
            DownloadRetryPolicy.classifyException(SocketTimeoutException("timeout"), NetworkTransport.OFFLINE, wifiOnly = false),
        )
        assertEquals(
            DownloadFailureAction.WAIT_NETWORK,
            DownloadRetryPolicy.classifyException(EOFException("cut"), NetworkTransport.CELLULAR, wifiOnly = true),
        )
        assertEquals(
            DownloadFailureAction.RETRY_SAME_URL,
            DownloadRetryPolicy.classifyException(SocketTimeoutException("timeout"), NetworkTransport.WIFI, wifiOnly = true),
        )
        assertEquals(
            DownloadFailureAction.FAIL_PERMANENT,
            DownloadRetryPolicy.classifyException(IllegalStateException("bad"), NetworkTransport.WIFI, wifiOnly = false),
        )
    }

    @Test
    fun downloadRetryPolicy_validatesContentRangeAndCompletion() {
        val parsed = DownloadRetryPolicy.parseContentRange("bytes 1024-4095/8192")
        assertNotNull(parsed)
        assertEquals(1024L, parsed!!.start)
        assertEquals(4095L, parsed.end)
        assertEquals(8192L, parsed.total)
        assertNull(DownloadRetryPolicy.parseContentRange("bytes 500-100/1000"))
        assertNull(DownloadRetryPolicy.parseContentRange("invalid"))

        // 206 with matching start -> APPEND
        val append = DownloadRetryPolicy.validateRangeResponse(206, 1024L, "bytes 1024-8191/8192", 7168L)
        assertEquals(RangeResumeMode.APPEND, append.mode)
        assertEquals(8192L, append.expectedTotalBytes)

        // 206 with wrong start -> INVALID_TRUNCATED
        val mismatch = DownloadRetryPolicy.validateRangeResponse(206, 1024L, "bytes 0-8191/8192", 8192L)
        assertEquals(RangeResumeMode.INVALID_TRUNCATED, mismatch.mode)

        // 200 when server ignores Range -> OVERWRITE_FROM_ZERO
        val fallback = DownloadRetryPolicy.validateRangeResponse(200, 1024L, null, 8192L)
        assertEquals(RangeResumeMode.OVERWRITE_FROM_ZERO, fallback.mode)
        assertEquals(8192L, fallback.expectedTotalBytes)

        // Completion check catches truncated downloads
        assertFalse(DownloadRetryPolicy.isDownloadComplete(0L, 8192L))
        assertFalse(DownloadRetryPolicy.isDownloadComplete(4096L, 8192L))
        assertTrue(DownloadRetryPolicy.isDownloadComplete(8192L, 8192L))
        assertTrue(DownloadRetryPolicy.isDownloadComplete(4096L, -1L))
    }

    // ==================== 5. Full-Screen Lyrics Free-Browse Auto-Scroll State Machine ====================

    @Test
    fun lyricScrollFollowState_pausesOnUserDragAndResumesOnlyOnExplicitIntentOrSongChange() {
        var state = LyricScrollFollowState(lastSongKey = "netease::1")
        assertTrue(state.shouldAutoScroll(lyricsVisible = true, activeIdx = 3, totalLines = 20))
        assertFalse(state.shouldAutoScroll(lyricsVisible = false, activeIdx = 3, totalLines = 20))

        // User drags lyrics -> enters free-browsing mode, never snaps back as activeIdx advances
        state = state.onUserDragStarted()
        assertTrue(state.isUserBrowsing)
        assertFalse(state.shouldAutoScroll(lyricsVisible = true, activeIdx = 4, totalLines = 20))
        assertFalse(state.shouldAutoScroll(lyricsVisible = true, activeIdx = 12, totalLines = 20))

        // Tapping "回到当前歌词" re-enables auto-follow and bumps snap token
        val prevToken = state.snapToken
        state = state.onReturnToCurrent()
        assertFalse(state.isUserBrowsing)
        assertEquals(prevToken + 1, state.snapToken)
        assertTrue(state.shouldAutoScroll(lyricsVisible = true, activeIdx = 12, totalLines = 20))

        // Manual toggle chip locks free-browse, tapping a lyric line to seek resumes following
        state = state.onToggleBrowsing()
        assertTrue(state.isUserBrowsing)
        state = state.onLineTappedToSeek()
        assertFalse(state.isUserBrowsing)

        // Song change resets free-browse mode cleanly
        state = state.onUserDragStarted()
        state = state.onSongChanged("qq::2")
        assertFalse(state.isUserBrowsing)
        assertEquals("qq::2", state.lastSongKey)
    }

    @Test
    fun lyricScrollFollowState_computesViewportTargetAndCenterLineIndex() {
        val (targetIdx, offsetPx) = LyricScrollFollowState.computeScrollTarget(
            activeIdx = 5,
            viewportHeightPx = 1000,
            headerItemCount = 1,
        )
        assertEquals(6, targetIdx)
        assertEquals(-340, offsetPx)

        val visible = listOf(
            VisibleLyricItem(listIndex = 0, offsetPx = 0, sizePx = 120),   // top spacer
            VisibleLyricItem(listIndex = 1, offsetPx = 120, sizePx = 100), // lyric 0 (center 170)
            VisibleLyricItem(listIndex = 2, offsetPx = 240, sizePx = 100), // lyric 1 (center 290)
            VisibleLyricItem(listIndex = 3, offsetPx = 360, sizePx = 100), // lyric 2 (center 410)
        )
        assertEquals(1, LyricScrollFollowState.findCenterLyricIndex(visible, viewportCenterY = 300, lineCount = 10))
        assertEquals(2, LyricScrollFollowState.findCenterLyricIndex(visible, viewportCenterY = 420, lineCount = 10))
    }
}
