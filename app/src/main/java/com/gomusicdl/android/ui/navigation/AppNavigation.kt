package com.gomusicdl.android.ui.navigation

import com.gomusicdl.android.model.DetailListKind

enum class MainTabRoute(val id: String, val label: String) {
    SEARCH("search", "搜索"),
    DISCOVER("discover", "发现"),
    DOWNLOADS("downloads", "下载"),
    LIBRARY("library", "音乐库"),
    SETTINGS("settings", "设置");

    companion object {
        val bottomBarTabs: List<MainTabRoute> = listOf(DISCOVER, DOWNLOADS, LIBRARY, SETTINGS)

        fun fromId(raw: String?): MainTabRoute {
            return entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: SEARCH
        }
    }
}

enum class BackNavigationAction {
    NONE,
    CLOSE_DIAGNOSTIC_VIEWER,
    CLOSE_SURROUND_SHEET,
    CLOSE_EQUALIZER_SHEET,
    CLOSE_QUEUE_SHEET,
    CLOSE_NOW_PLAYING,
    EXIT_DETAIL_BATCH_MODE,
    EXIT_DETAIL_REORDER,
    EXIT_DETAIL_SEARCH,
    CLOSE_DETAIL_PAGE,
    CLOSE_SEARCH_PAGE,
    RETURN_TO_SEARCH_TAB,
}

/**
 * Deterministic back-stack priority resolver decoupling navigation state transitions from Compose UI code.
 */
object AppBackStackResolver {

    const val KEY_ACTIVE_TAB = "nav_active_tab"
    const val KEY_SEARCH_QUERY = "nav_search_query"
    const val KEY_SEARCH_TAB = "nav_search_tab"
    const val KEY_DISCOVER_SOURCE = "nav_discover_source"
    const val KEY_DISCOVER_SUBTAB = "nav_discover_subtab"
    const val KEY_DETAIL_KIND = "nav_detail_kind"
    const val KEY_DETAIL_COLLECTION_ID = "nav_detail_collection_id"

    fun resolveBackAction(
        diagnosticViewerVisible: Boolean = false,
        showSurroundSheet: Boolean = false,
        showEqualizerSheet: Boolean = false,
        showQueueSheet: Boolean = false,
        showNowPlaying: Boolean = false,
        hasDetailPage: Boolean = false,
        detailBatchMode: Boolean = false,
        detailIsReordering: Boolean = false,
        detailSearchVisible: Boolean = false,
        showSearchPage: Boolean = false,
        activeTab: MainTabRoute = MainTabRoute.SEARCH,
        homeTab: MainTabRoute = MainTabRoute.SEARCH,
    ): BackNavigationAction {
        return when {
            diagnosticViewerVisible -> BackNavigationAction.CLOSE_DIAGNOSTIC_VIEWER
            showSurroundSheet -> BackNavigationAction.CLOSE_SURROUND_SHEET
            showEqualizerSheet -> BackNavigationAction.CLOSE_EQUALIZER_SHEET
            showQueueSheet -> BackNavigationAction.CLOSE_QUEUE_SHEET
            showNowPlaying -> BackNavigationAction.CLOSE_NOW_PLAYING
            hasDetailPage && detailBatchMode -> BackNavigationAction.EXIT_DETAIL_BATCH_MODE
            hasDetailPage && detailIsReordering -> BackNavigationAction.EXIT_DETAIL_REORDER
            hasDetailPage && detailSearchVisible -> BackNavigationAction.EXIT_DETAIL_SEARCH
            hasDetailPage -> BackNavigationAction.CLOSE_DETAIL_PAGE
            showSearchPage -> BackNavigationAction.CLOSE_SEARCH_PAGE
            activeTab != homeTab -> BackNavigationAction.RETURN_TO_SEARCH_TAB
            else -> BackNavigationAction.NONE
        }
    }

    fun encodePersistedDetailKind(kind: DetailListKind?): String {
        return when (kind) {
            DetailListKind.FAVORITES -> "FAVORITES"
            DetailListKind.RECENT -> "RECENT"
            DetailListKind.LOCAL_COLLECTION -> "LOCAL_COLLECTION"
            else -> ""
        }
    }

    fun decodePersistedDetailKind(raw: String?): DetailListKind? {
        return when (raw?.uppercase()) {
            "FAVORITES" -> DetailListKind.FAVORITES
            "RECENT" -> DetailListKind.RECENT
            "LOCAL_COLLECTION" -> DetailListKind.LOCAL_COLLECTION
            else -> null
        }
    }
}
