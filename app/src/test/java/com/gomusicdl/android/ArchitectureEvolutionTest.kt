package com.gomusicdl.android

import com.gomusicdl.android.model.DetailListKind
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.BrowseLibrarySnapshot
import com.gomusicdl.android.player.MediaBrowseTree
import com.gomusicdl.android.ui.adaptive.WindowWidthSizeTier
import com.gomusicdl.android.ui.adaptive.computeAdaptiveWindowLayout
import com.gomusicdl.android.ui.navigation.AppBackStackResolver
import com.gomusicdl.android.ui.navigation.BackNavigationAction
import com.gomusicdl.android.ui.navigation.MainTabRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchitectureEvolutionTest {

    // ==================== 1. Deterministic Navigation Back-Stack & Process-Death State ====================

    @Test
    fun backStackResolver_prioritizesOverlaysDetailModesAndTabFallback() {
        // Highest priority: Diagnostic log viewer
        assertEquals(
            BackNavigationAction.CLOSE_DIAGNOSTIC_VIEWER,
            AppBackStackResolver.resolveBackAction(
                diagnosticViewerVisible = true,
                showEqualizerSheet = true,
                showNowPlaying = true,
                hasDetailPage = true,
                activeTab = MainTabRoute.SETTINGS,
            ),
        )

        // Equalizer sheet before Queue and NowPlaying
        assertEquals(
            BackNavigationAction.CLOSE_EQUALIZER_SHEET,
            AppBackStackResolver.resolveBackAction(
                showEqualizerSheet = true,
                showQueueSheet = true,
                showNowPlaying = true,
            ),
        )

        // Detail sub-modes unwind before closing detail page itself
        assertEquals(
            BackNavigationAction.EXIT_DETAIL_BATCH_MODE,
            AppBackStackResolver.resolveBackAction(
                hasDetailPage = true,
                detailBatchMode = true,
                detailIsReordering = true,
                detailSearchVisible = true,
            ),
        )
        assertEquals(
            BackNavigationAction.EXIT_DETAIL_REORDER,
            AppBackStackResolver.resolveBackAction(
                hasDetailPage = true,
                detailIsReordering = true,
                detailSearchVisible = true,
            ),
        )
        assertEquals(
            BackNavigationAction.EXIT_DETAIL_SEARCH,
            AppBackStackResolver.resolveBackAction(
                hasDetailPage = true,
                detailSearchVisible = true,
            ),
        )
        assertEquals(
            BackNavigationAction.CLOSE_DETAIL_PAGE,
            AppBackStackResolver.resolveBackAction(
                hasDetailPage = true,
                activeTab = MainTabRoute.LIBRARY,
            ),
        )

        // Detail closes before standalone search page; search page closes before tab fallback
        assertEquals(
            BackNavigationAction.CLOSE_DETAIL_PAGE,
            AppBackStackResolver.resolveBackAction(
                hasDetailPage = true,
                showSearchPage = true,
                activeTab = MainTabRoute.SEARCH,
            ),
        )
        assertEquals(
            BackNavigationAction.CLOSE_SEARCH_PAGE,
            AppBackStackResolver.resolveBackAction(
                showSearchPage = true,
                activeTab = MainTabRoute.DISCOVER,
            ),
        )

        // 4-tab home mode (DISCOVER as base tab): player closes to DISCOVER, non-DISCOVER tabs return to DISCOVER
        assertEquals(
            BackNavigationAction.CLOSE_NOW_PLAYING,
            AppBackStackResolver.resolveBackAction(
                showNowPlaying = true,
                activeTab = MainTabRoute.DISCOVER,
                homeTab = MainTabRoute.DISCOVER,
            ),
        )
        assertEquals(
            BackNavigationAction.RETURN_TO_SEARCH_TAB,
            AppBackStackResolver.resolveBackAction(
                activeTab = MainTabRoute.LIBRARY,
                homeTab = MainTabRoute.DISCOVER,
            ),
        )
        assertEquals(
            BackNavigationAction.NONE,
            AppBackStackResolver.resolveBackAction(
                activeTab = MainTabRoute.DISCOVER,
                homeTab = MainTabRoute.DISCOVER,
            ),
        )

        // Non-search tab returns to SEARCH before allowing system app exit
        assertEquals(
            BackNavigationAction.RETURN_TO_SEARCH_TAB,
            AppBackStackResolver.resolveBackAction(activeTab = MainTabRoute.DISCOVER),
        )
        assertEquals(
            BackNavigationAction.NONE,
            AppBackStackResolver.resolveBackAction(activeTab = MainTabRoute.SEARCH),
        )
    }

    @Test
    fun savedStateCodec_roundTripsPersistedRoutesAndExcludesTransientOnlineLists() {
        assertEquals(MainTabRoute.LIBRARY, MainTabRoute.fromId("library"))
        assertEquals(MainTabRoute.SEARCH, MainTabRoute.fromId("unknown_route"))

        assertEquals(
            DetailListKind.FAVORITES,
            AppBackStackResolver.decodePersistedDetailKind(
                AppBackStackResolver.encodePersistedDetailKind(DetailListKind.FAVORITES)
            ),
        )
        assertEquals(
            DetailListKind.LOCAL_COLLECTION,
            AppBackStackResolver.decodePersistedDetailKind(
                AppBackStackResolver.encodePersistedDetailKind(DetailListKind.LOCAL_COLLECTION)
            ),
        )
        assertEquals("", AppBackStackResolver.encodePersistedDetailKind(DetailListKind.ONLINE))
        assertNull(AppBackStackResolver.decodePersistedDetailKind(""))
    }

    // ==================== 2. Adaptive Foldable & Tablet Responsive Breakpoints ====================

    @Test
    fun adaptiveWindowLayout_switchesBetweenBottomBarRailAndMasterDetailSplitPane() {
        val compactPhone = computeAdaptiveWindowLayout(widthDp = 392, heightDp = 852)
        assertEquals(WindowWidthSizeTier.COMPACT, compactPhone.widthTier)
        assertFalse(compactPhone.useNavigationRail)
        assertFalse(compactPhone.useMasterDetailSplitPane)

        val unfoldedFoldable = computeAdaptiveWindowLayout(widthDp = 712, heightDp = 820)
        assertEquals(WindowWidthSizeTier.MEDIUM, unfoldedFoldable.widthTier)
        assertTrue(unfoldedFoldable.useNavigationRail)
        assertFalse(unfoldedFoldable.useMasterDetailSplitPane)

        val tabletLandscape = computeAdaptiveWindowLayout(widthDp = 1024, heightDp = 768)
        assertEquals(WindowWidthSizeTier.EXPANDED, tabletLandscape.widthTier)
        assertTrue(tabletLandscape.useNavigationRail)
        assertTrue(tabletLandscape.useMasterDetailSplitPane)
    }

    // ==================== 3. Android Auto / MediaLibraryService Browse & Search Tree ====================

    @Test
    fun mediaBrowseTree_exposesHierarchicalFoldersPaginationSearchAndQueueResolution() {
        val fav1 = Song(id = "10", name = "晴天", artist = "周杰伦", album = "叶惠美", source = "netease")
        val fav2 = Song(id = "11", name = "七里香", artist = "周杰伦", album = "七里香", source = "qq")
        val fav3 = Song(id = "12", name = "夜曲", artist = "周杰伦", album = "十一月的萧邦", source = "kuwo")
        val colSong = Song(id = "99", name = "Lemon", artist = "米津玄师", album = "STRAY SHEEP", source = "kugou")

        val col = LocalCollection(id = 777L, name = "通勤歌单", trackCount = 1, createdAt = 1000L)
        val snapshot = BrowseLibrarySnapshot(
            favorites = listOf(fav1, fav2, fav3),
            recentPlayed = listOf(fav3),
            collections = listOf(col),
            collectionSongsLookup = { id -> if (id == 777L) listOf(colSong) else emptyList() },
        )

        // Root has 3 browsable top-level folders
        val rootChildren = MediaBrowseTree.getChildren(MediaBrowseTree.ROOT_ID, page = 0, pageSize = 10, snapshot = snapshot)
        assertNotNull(rootChildren)
        assertEquals(
            listOf(
                MediaBrowseTree.FOLDER_FAVORITES_ID,
                MediaBrowseTree.FOLDER_RECENT_ID,
                MediaBrowseTree.FOLDER_COLLECTIONS_ID,
            ),
            rootChildren!!.map { it.mediaId },
        )
        assertTrue(rootChildren.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })

        // Paginated favorites folder
        val favPage0 = MediaBrowseTree.getChildren(MediaBrowseTree.FOLDER_FAVORITES_ID, page = 0, pageSize = 2, snapshot = snapshot)
        val favPage1 = MediaBrowseTree.getChildren(MediaBrowseTree.FOLDER_FAVORITES_ID, page = 1, pageSize = 2, snapshot = snapshot)
        assertEquals(2, favPage0?.size)
        assertEquals(1, favPage1?.size)
        assertTrue(favPage0!!.first().mediaMetadata.isPlayable == true)

        // Resolve browse track ID back to Song + full Favorites queue
        val resolvedFav = MediaBrowseTree.resolveBrowseSelection(favPage0[1].mediaId, snapshot)
        assertNotNull(resolvedFav)
        assertEquals("11", resolvedFav!!.first.id)
        assertEquals(listOf("10", "11", "12"), resolvedFav.second.map { it.id })

        // Nested custom collection folder -> track resolution
        val colFolders = MediaBrowseTree.getChildren(MediaBrowseTree.FOLDER_COLLECTIONS_ID, 0, 10, snapshot)
        assertEquals(1, colFolders?.size)
        val colTracks = MediaBrowseTree.getChildren(colFolders!!.first().mediaId, 0, 10, snapshot)
        assertEquals(1, colTracks?.size)
        val resolvedCol = MediaBrowseTree.resolveBrowseSelection(colTracks!!.first().mediaId, snapshot)
        assertEquals("99", resolvedCol?.first?.id)
        assertEquals(listOf("99"), resolvedCol?.second?.map { it.id })

        // Android Auto local voice/text search across favorites + recent + collections (deduplicated)
        val searchHits = MediaBrowseTree.searchLocalLibrary("米津 lemon", snapshot)
        assertEquals(listOf("99"), searchHits.map { it.id })
    }
}
