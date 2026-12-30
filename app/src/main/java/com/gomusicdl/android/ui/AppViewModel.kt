package com.gomusicdl.android.ui

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.io.FileOutputStream
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gomusicdl.android.BuildConfig
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.data.AppBackupPayload
import com.gomusicdl.android.data.AppUpdater
import com.gomusicdl.android.data.BackupManager
import com.gomusicdl.android.data.DiagnosticSummary
import com.gomusicdl.android.data.LocalAudioDeleter
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.data.PendingLocalDeleteRequest
import com.gomusicdl.android.di.AppContainer
import com.gomusicdl.android.ui.navigation.AppBackStackResolver
import com.gomusicdl.android.ui.navigation.BackNavigationAction
import com.gomusicdl.android.ui.navigation.MainTabRoute
import com.gomusicdl.android.data.PinShortcutResult
import com.gomusicdl.android.data.ReleaseUpdateInfo
import com.gomusicdl.android.data.RestoreMergeMode
import com.gomusicdl.android.data.UpdateStage
import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.CollectionRef
import com.gomusicdl.android.engine.ParsedLinkResult
import com.gomusicdl.android.player.AudioCacheManager
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.LyricsOverlayState
import com.gomusicdl.android.player.NetworkQualityPolicy
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DetailListKind
import com.gomusicdl.android.model.EqPreset
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.formatListenDuration
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.model.SurroundPreset
import com.gomusicdl.android.model.TopList
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SearchTab(val label: String) {
    SONG("单曲"),
    PLAYLIST("歌单"),
    ALBUM("专辑"),
}

enum class DiscoverSubTab(val label: String) {
    TOPLISTS("排行榜"),
    CATEGORIES("歌单分类"),
    USER_PLAYLISTS("我的平台歌单"),
}

data class DetailPageState(
    val title: String,
    val subtitle: String = "",
    val cover: String = "",
    val source: String = "",
    val onlineId: String = "",
    val description: String = "",
    val songs: List<Song> = emptyList(),
    val originalSongs: List<Song> = songs,
    val isLoading: Boolean = false,
    val errorMessage: String = "",
    val isOnlineAlbum: Boolean = false,
    val isOnlineTopList: Boolean = false,
    val localCollectionId: Long? = null,
    val listKind: DetailListKind = DetailListKind.ONLINE,
    val sortOrder: PlaylistSortOrder = PlaylistSortOrder.DEFAULT,
    val isReordering: Boolean = false,
    val searchVisible: Boolean = false,
    val searchQuery: String = "",
    val batchMode: Boolean = false,
    val selectedSongKeys: Set<String> = emptySet(),
) {
    val isPersistedList: Boolean
        get() = listKind == DetailListKind.LOCAL_COLLECTION ||
            listKind == DetailListKind.FAVORITES ||
            listKind == DetailListKind.RECENT
}

data class QrLoginUiState(
    val source: MusicSource,
    val session: QRLoginSession? = null,
    val bitmap: Bitmap? = null,
    val status: QRLoginStatus = QRLoginStatus.WAITING,
    val message: String = "正在生成二维码...",
    val isLoading: Boolean = true,
)

data class AppUpdateUiState(
    val dialogVisible: Boolean = false,
    val isChecking: Boolean = false,
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val latestRelease: ReleaseUpdateInfo? = null,
    val hasUpdate: Boolean = false,
    val checkError: String = "",
    val isDownloading: Boolean = false,
    val downloadStage: UpdateStage = UpdateStage.FULL,
    val downloadBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val downloadProgress: Float = 0f,
    val downloadedApkPath: String = "",
    val downloadError: String = "",
    val isVerifyingInstall: Boolean = false,
    val awaitingInstallPermission: Boolean = false,
) {
    val isBusy: Boolean get() = isChecking || isDownloading || isVerifyingInstall
}

data class MainUiState(
    val activeTab: MainTabRoute = MainTabRoute.DISCOVER,
    val showSearchPage: Boolean = false,
    val searchReturnToPlayer: Boolean = false,
    val query: String = "",
    val searchTab: SearchTab = SearchTab.SONG,
    val isSearching: Boolean = false,
    val isLoadingMoreSearch: Boolean = false,
    val searchPage: Int = 1,
    val canLoadMoreSearch: Boolean = false,
    val songResults: List<Song> = emptyList(),
    val playlistResults: List<Playlist> = emptyList(),
    val albumResults: List<Playlist> = emptyList(),
    val searchMessage: String = "",
    val batchMode: Boolean = false,
    val selectedSongKeys: Set<String> = emptySet(),

    // Discover
    val discoverSource: MusicSource = MusicSource.NETEASE,
    val discoverSubTab: DiscoverSubTab = DiscoverSubTab.TOPLISTS,
    val isDiscoverLoading: Boolean = false,
    val isLoadingMoreCategory: Boolean = false,
    val categoryPage: Int = 1,
    val canLoadMoreCategory: Boolean = false,
    val topLists: List<TopList> = emptyList(),
    val categories: List<PlaylistCategory> = emptyList(),
    val selectedCategoryId: String = "",
    val categoryPlaylists: List<Playlist> = emptyList(),
    val userPlaylists: List<Playlist> = emptyList(),
    val isBindingPlaylist: Boolean = false,
    val discoverMessage: String = "",

    // Detail overlay
    val detailPage: DetailPageState? = null,

    // Local music & Cache
    val localSongs: List<Song> = emptyList(),
    val isScanningLocal: Boolean = false,
    val isDeletingLocal: Boolean = false,
    val audioCacheBytes: Long = 0L,
    val syncingListenSources: Set<String> = emptySet(),

    // Modals
    val showNowPlaying: Boolean = false,
    val showQueueSheet: Boolean = false,
    val showEqualizerSheet: Boolean = false,
    val showSurroundSheet: Boolean = false,
    val songsForCollectionDialog: List<Song> = emptyList(),
    val songForSwitchSource: Song? = null,
    val songDetails: Song? = null,
    val songToShare: Song? = null,
    val pendingDownload: PendingDownload? = null,
    val alternativeSources: List<Song> = emptyList(),
    val isLoadingAlternatives: Boolean = false,
    val lyricSearchCandidates: List<Song> = emptyList(),
    val isSearchingLyrics: Boolean = false,
    val pendingBackupRestore: AppBackupPayload? = null,
    val pendingBackupSourceLabel: String = "",
    val isBackupBusy: Boolean = false,
    val qrLogin: QrLoginUiState? = null,
    val overlayAllowed: Boolean = false,
    val notificationsAllowed: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
    val activeLauncherIcon: AppIconPreset = AppIconPreset.WAVE,
    val updateState: AppUpdateUiState = AppUpdateUiState(),
    val diagnosticSummary: DiagnosticSummary = DiagnosticSummary(),
    val diagnosticViewerVisible: Boolean = false,
    val diagnosticPreviewText: String = "",
    val toastMessage: String = "",
)

class AppViewModel(
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val container: AppContainer = GoMusicApp.instance.container,
) : ViewModel() {

    private val app = GoMusicApp.instance
    val repository = container.repository
    val aggregator = container.aggregator
    val downloadManager = container.downloadManager
    val playerController = container.playerController

    private val _ui = MutableStateFlow(buildInitialUiState())
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    private val _pendingLocalDeleteRequest = MutableStateFlow<PendingLocalDeleteRequest?>(null)
    val pendingLocalDeleteRequest: StateFlow<PendingLocalDeleteRequest?> = _pendingLocalDeleteRequest.asStateFlow()

    private var qrPollJob: Job? = null
    private var searchJob: Job? = null
    private var switchSourceJob: Job? = null
    private var lyricSearchJob: Job? = null
    private var detailRequestSeq: Long = 0L
    private var discoverLoadedOnce: Boolean = false
    private var podcastPrewarmJob: Job? = null
    private var localScanJob: Job? = null
    private var launchAutoPlayJob: Job? = null
    private var launchAutoPlayAttempted: Boolean = false

    private val updateAndDiag = UpdateAndDiagnosticCoordinator(
        appContext = app,
        repository = repository,
        scope = viewModelScope,
        uiState = _ui,
        onToast = ::showToast,
    )

    init {
        val initial = _ui.value
        restorePersistedDetailFromSavedState()
        if (initial.activeTab == MainTabRoute.DISCOVER) {
            discoverLoadedOnce = true
            loadDiscoverData(initial.discoverSource, initial.discoverSubTab)
        }
        // Stage non-critical startup I/O after the first frame so cold launch stays fast and jank-free.
        viewModelScope.launch {
            delay(750L)
            scanLocalMusic()
            refreshDiagnosticSummary()
        }
        // Apply selections and restored limits in order, keeping potentially large evictions off the UI thread.
        viewModelScope.launch(Dispatchers.IO) {
            delay(750L)
            repository.settings.map { it.audioCacheMaxMb }.distinctUntilChanged().collect { limit ->
                AudioCacheManager.updateCacheLimitMb(limit)
                readCacheSize()
            }
        }
        viewModelScope.launch {
            delay(2_200L)
            if (!discoverLoadedOnce) {
                discoverLoadedOnce = true
                val latest = _ui.value
                loadDiscoverData(latest.discoverSource, latest.discoverSubTab)
            }
        }
        if (repository.settings.value.autoCheckUpdates) {
            viewModelScope.launch {
                delay(2_500L)
                checkForUpdates(userInitiated = false)
            }
        }
    }

    private fun buildInitialUiState(): MainUiState {
        val rawTab = savedStateHandle.get<String>(AppBackStackResolver.KEY_ACTIVE_TAB)
        val restoredTab = rawTab
            ?.let { MainTabRoute.fromId(it) }
            ?.takeIf { it in MainTabRoute.bottomBarTabs }
            ?: MainTabRoute.DISCOVER
        val restoredQuery = savedStateHandle.get<String>(AppBackStackResolver.KEY_SEARCH_QUERY).orEmpty()
        val restoredSearchTab = savedStateHandle.get<String>(AppBackStackResolver.KEY_SEARCH_TAB)
            ?.let { raw -> SearchTab.entries.firstOrNull { it.name == raw } }
            ?: SearchTab.SONG
        val restoredDiscoverSrc = MusicSource.fromId(savedStateHandle[AppBackStackResolver.KEY_DISCOVER_SOURCE])
            ?.takeIf { it != MusicSource.LOCAL }
            ?: MusicSource.NETEASE
        val restoredDiscoverSub = savedStateHandle.get<String>(AppBackStackResolver.KEY_DISCOVER_SUBTAB)
            ?.let { raw -> DiscoverSubTab.entries.firstOrNull { it.name == raw } }
            ?: DiscoverSubTab.TOPLISTS
        val startOnPlayer = rawTab == null &&
            savedStateHandle.get<String>(AppBackStackResolver.KEY_DETAIL_KIND).isNullOrBlank()

        return MainUiState(
            activeTab = restoredTab,
            showNowPlaying = startOnPlayer,
            query = restoredQuery,
            searchTab = restoredSearchTab,
            discoverSource = restoredDiscoverSrc,
            discoverSubTab = restoredDiscoverSub,
        )
    }

    private fun restorePersistedDetailFromSavedState() {
        val kind = AppBackStackResolver.decodePersistedDetailKind(
            savedStateHandle[AppBackStackResolver.KEY_DETAIL_KIND]
        ) ?: return
        when (kind) {
            DetailListKind.FAVORITES -> openFavorites()
            DetailListKind.RECENT -> openRecentPlayed()
            DetailListKind.LOCAL_COLLECTION -> {
                val colId = savedStateHandle.get<Long>(AppBackStackResolver.KEY_DETAIL_COLLECTION_ID) ?: return
                repository.collections.value.firstOrNull { it.id == colId }?.let { openLocalCollection(it) }
            }
            else -> Unit
        }
    }

    private fun saveDetailRouteState(kind: DetailListKind?, collectionId: Long? = null) {
        val encoded = AppBackStackResolver.encodePersistedDetailKind(kind)
        if (encoded.isEmpty()) {
            savedStateHandle.remove<String>(AppBackStackResolver.KEY_DETAIL_KIND)
            savedStateHandle.remove<Long>(AppBackStackResolver.KEY_DETAIL_COLLECTION_ID)
        } else {
            savedStateHandle[AppBackStackResolver.KEY_DETAIL_KIND] = encoded
            if (collectionId != null) {
                savedStateHandle[AppBackStackResolver.KEY_DETAIL_COLLECTION_ID] = collectionId
            } else {
                savedStateHandle.remove<Long>(AppBackStackResolver.KEY_DETAIL_COLLECTION_ID)
            }
        }
    }

    fun openSearch(returnToPlayer: Boolean = false) {
        if (_ui.value.detailPage != null) {
            closeDetailPage()
        }
        _ui.update {
            it.copy(
                showSearchPage = true,
                showNowPlaying = false,
                searchReturnToPlayer = returnToPlayer,
            )
        }
    }

    fun closeSearch() {
        _ui.update {
            val backToPlayer = it.searchReturnToPlayer
            it.copy(
                showSearchPage = false,
                searchReturnToPlayer = false,
                showNowPlaying = if (backToPlayer) true else it.showNowPlaying,
                batchMode = false,
                selectedSongKeys = emptySet(),
            )
        }
    }

    fun selectTab(tab: MainTabRoute, closeDetail: Boolean = true) {
        val targetTab = tab.takeIf { it in MainTabRoute.bottomBarTabs } ?: MainTabRoute.DISCOVER
        if (closeDetail && _ui.value.detailPage != null) {
            closeDetailPage()
        }
        savedStateHandle[AppBackStackResolver.KEY_ACTIVE_TAB] = targetTab.id
        _ui.update {
            it.copy(
                activeTab = targetTab,
                showSearchPage = false,
                searchReturnToPlayer = false,
                showNowPlaying = false,
                batchMode = false,
                selectedSongKeys = emptySet(),
            )
        }
        when (targetTab) {
            MainTabRoute.DISCOVER -> if (!discoverLoadedOnce) {
                discoverLoadedOnce = true
                val latest = _ui.value
                loadDiscoverData(latest.discoverSource, latest.discoverSubTab)
            }
            MainTabRoute.DOWNLOADS -> if (_ui.value.localSongs.isEmpty() && !_ui.value.isScanningLocal) {
                scanLocalMusic()
            }
            MainTabRoute.SETTINGS -> {
                refreshCacheSize()
                refreshDiagnosticSummary()
            }
            else -> Unit
        }
    }

    fun currentBackAction(): BackNavigationAction {
        val st = _ui.value
        val detail = st.detailPage
        return AppBackStackResolver.resolveBackAction(
            diagnosticViewerVisible = st.diagnosticViewerVisible,
            showSurroundSheet = st.showSurroundSheet,
            showEqualizerSheet = st.showEqualizerSheet,
            showQueueSheet = st.showQueueSheet,
            showNowPlaying = st.showNowPlaying,
            hasDetailPage = detail != null,
            detailBatchMode = detail?.batchMode == true,
            detailIsReordering = detail?.isReordering == true,
            detailSearchVisible = detail?.searchVisible == true,
            showSearchPage = st.showSearchPage,
            activeTab = st.activeTab,
            homeTab = MainTabRoute.DISCOVER,
        )
    }

    fun handleBackNavigation(): Boolean {
        return when (currentBackAction()) {
            BackNavigationAction.CLOSE_DIAGNOSTIC_VIEWER -> {
                dismissDiagnosticViewer()
                true
            }
            BackNavigationAction.CLOSE_SURROUND_SHEET -> {
                setShowSurroundSheet(false)
                true
            }
            BackNavigationAction.CLOSE_EQUALIZER_SHEET -> {
                setShowEqualizerSheet(false)
                true
            }
            BackNavigationAction.CLOSE_QUEUE_SHEET -> {
                setShowQueueSheet(false)
                true
            }
            BackNavigationAction.CLOSE_NOW_PLAYING -> {
                setShowNowPlaying(false)
                true
            }
            BackNavigationAction.EXIT_DETAIL_BATCH_MODE -> {
                toggleDetailBatchMode(false)
                true
            }
            BackNavigationAction.EXIT_DETAIL_REORDER -> {
                setDetailReordering(false)
                true
            }
            BackNavigationAction.EXIT_DETAIL_SEARCH -> {
                setDetailSearchVisible(false)
                true
            }
            BackNavigationAction.CLOSE_DETAIL_PAGE -> {
                closeDetailPage()
                true
            }
            BackNavigationAction.CLOSE_SEARCH_PAGE -> {
                closeSearch()
                true
            }
            BackNavigationAction.RETURN_TO_SEARCH_TAB -> {
                selectTab(MainTabRoute.DISCOVER, closeDetail = false)
                true
            }
            BackNavigationAction.NONE -> false
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) { readCacheSize() }
    }

    private fun readCacheSize() {
        val bytes = AudioCacheManager.getCacheSizeBytes(app)
        _ui.update { it.copy(audioCacheBytes = bytes) }
    }

    fun clearAudioCache() {
        viewModelScope.launch(Dispatchers.IO) {
            AudioCacheManager.clearAllCache(app)
            readCacheSize()
            showToast("已清理音频缓存")
        }
    }

    fun setAudioCacheMaxMb(maxMb: Int) {
        repository.updateSettings { it.copy(audioCacheMaxMb = maxMb) }
        val limit = repository.settings.value.audioCacheMaxMb
        showToast("音频缓存上限已调整为 ${AppSettings.cacheLimitLabel(limit)}")
    }

    fun showToast(msg: String) {
        _ui.update { it.copy(toastMessage = msg) }
    }

    fun clearToast() {
        _ui.update { it.copy(toastMessage = "") }
    }

    fun updateQuery(q: String) {
        savedStateHandle[AppBackStackResolver.KEY_SEARCH_QUERY] = q
        _ui.update { it.copy(query = q) }
    }

    fun setSearchTab(tab: SearchTab) {
        savedStateHandle[AppBackStackResolver.KEY_SEARCH_TAB] = tab.name
        _ui.update { it.copy(searchTab = tab) }
        if (_ui.value.query.isNotBlank() && !aggregator.looksLikeLink(_ui.value.query)) {
            performSearch(_ui.value.query)
        }
    }

    fun selectAllMusicSources() {
        repository.updateSettings { it.copy(selectedSearchSources = MusicSource.onlineSources.map { src -> src.id }.toSet()) }
    }

    fun toggleSearchSource(sourceId: String) {
        repository.updateSettings { s ->
            val next = s.selectedSearchSources.toMutableSet()
            if (!next.add(sourceId) && next.size > 1) next.remove(sourceId)
            s.copy(selectedSearchSources = next)
        }
    }

    fun performSearch(rawInput: String = _ui.value.query) {
        val text = rawInput.trim()
        if (text.isEmpty()) return
        searchJob?.cancel()
        val activeSearchTab = _ui.value.searchTab
        _ui.update {
            it.copy(
                query = text,
                isSearching = true,
                isLoadingMoreSearch = false,
                searchPage = 1,
                canLoadMoreSearch = false,
                songResults = if (activeSearchTab == SearchTab.SONG) emptyList() else it.songResults,
                playlistResults = if (activeSearchTab == SearchTab.PLAYLIST) emptyList() else it.playlistResults,
                albumResults = if (activeSearchTab == SearchTab.ALBUM) emptyList() else it.albumResults,
                searchMessage = "",
                batchMode = false,
                selectedSongKeys = emptySet(),
            )
        }

        searchJob = viewModelScope.launch {
            if (aggregator.looksLikeLink(text)) {
                CollectionRef.parse(aggregator.firstLink(text))?.let { ref ->
                    _ui.update { it.copy(isSearching = false) }
                    openPlaylistOrAlbum(Playlist(
                        ref.id, ref.source.displayName + if (ref.album) "专辑" else "歌单",
                        source = ref.source.id, isAlbum = ref.album, link = ref.page().orEmpty(),
                    ))
                    return@launch
                }
                val parsed = try {
                    aggregator.parseLink(text)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _ui.update { it.copy(isSearching = false, searchMessage = "读取链接失败，请检查网络或原平台的分享权限") }
                    return@launch
                }
                when (parsed) {
                    is ParsedLinkResult.SingleSong -> {
                        _ui.update {
                            it.copy(
                                isSearching = false,
                                searchTab = SearchTab.SONG,
                                songResults = listOf(parsed.song),
                                canLoadMoreSearch = false,
                                searchMessage = "已识别单曲链接：${parsed.song.name}",
                            )
                        }
                    }
                    is ParsedLinkResult.TrackCollection -> {
                        _ui.update {
                            it.copy(
                                isSearching = false,
                                detailPage = DetailPageState(
                                    title = parsed.playlist.name,
                                    subtitle = "${parsed.playlist.creator} · 共 ${parsed.songs.size} 首",
                                    cover = parsed.playlist.cover,
                                    source = parsed.playlist.source,
                                    onlineId = parsed.playlist.id,
                                    isOnlineAlbum = parsed.playlist.isAlbum,
                                    description = parsed.playlist.description,
                                    songs = parsed.songs,
                                ),
                            )
                        }
                    }
                    null -> {
                        _ui.update { it.copy(isSearching = false, searchMessage = "未能识别该链接，请检查是否完整") }
                    }
                }
                return@launch
            }

            repository.addSearchHistory(text)
            val settings = repository.settings.value
            val sources = settings.selectedSearchSources
            when (_ui.value.searchTab) {
                SearchTab.SONG -> {
                    val songs = aggregator.searchSongsProgressive(
                        keyword = text,
                        sourceIds = sources,
                        settings = settings,
                        page = 1,
                        onPartialResults = { partial, done, total ->
                            if (done < total && partial.isNotEmpty()) {
                                _ui.update {
                                    if (it.query != text || it.searchTab != SearchTab.SONG) it
                                    else it.copy(
                                        songResults = partial,
                                        searchMessage = "已找到 ${partial.size} 首（正在补充其余平台 $done/$total…）",
                                    )
                                }
                            }
                        },
                    )
                    _ui.update {
                        it.copy(
                            isSearching = false,
                            searchPage = 1,
                            canLoadMoreSearch = songs.size >= 8,
                            songResults = songs,
                            searchMessage = if (songs.isEmpty()) "未找到相关歌曲，请尝试勾选更多平台" else "找到 ${songs.size} 首结果（上拉可加载更多）",
                        )
                    }
                }
                SearchTab.PLAYLIST -> {
                    val lists = aggregator.searchPlaylists(text, sources, page = 1).distinctBy { "${it.source}::${it.id}" }
                    _ui.update {
                        it.copy(
                            isSearching = false,
                            searchPage = 1,
                            canLoadMoreSearch = lists.size >= 6,
                            playlistResults = lists,
                            searchMessage = when {
                                lists.isNotEmpty() -> "找到 ${lists.size} 个歌单"
                                sources.singleOrNull() == MusicSource.QIANQIAN.id -> "千千歌单请粘贴官方分享链接打开"
                                sources.singleOrNull() == MusicSource.APPLE.id -> "公开榜单暂无匹配，请粘贴 Apple Music 歌单链接"
                                sources.singleOrNull() == MusicSource.FIVESING.id -> "公开目录暂无匹配，请粘贴 5sing 歌单链接"
                                else -> "未找到相关歌单"
                            },
                        )
                    }
                }
                SearchTab.ALBUM -> {
                    val albums = aggregator.searchAlbums(text, sources, page = 1).distinctBy { "${it.source}::${it.id}" }
                    _ui.update {
                        it.copy(
                            isSearching = false,
                            searchPage = 1,
                            canLoadMoreSearch = albums.size >= 6,
                            albumResults = albums,
                            searchMessage = when {
                                albums.isNotEmpty() -> "找到 ${albums.size} 张专辑"
                                sources.singleOrNull() == MusicSource.FIVESING.id -> "5sing 专辑请粘贴官方分享链接打开"
                                else -> "未找到相关专辑"
                            },
                        )
                    }
                }
            }
        }
    }

    fun loadMoreSearch() {
        val st = _ui.value
        val text = st.query.trim()
        if (text.isEmpty() || st.isSearching || st.isLoadingMoreSearch || !st.canLoadMoreSearch || aggregator.looksLikeLink(text)) {
            return
        }
        val nextPage = st.searchPage + 1
        _ui.update { it.copy(isLoadingMoreSearch = true) }
        viewModelScope.launch {
            val settings = repository.settings.value
            val sources = settings.selectedSearchSources
            when (st.searchTab) {
                SearchTab.SONG -> {
                    val existingKeys = st.songResults.map { it.uniqueKey }.toHashSet()
                    val more = aggregator.searchSongs(text, sources, settings, page = nextPage)
                        .filter { existingKeys.add(it.uniqueKey) }
                    val merged = st.songResults + more
                    _ui.update {
                        it.copy(
                            isLoadingMoreSearch = false,
                            searchPage = nextPage,
                            canLoadMoreSearch = more.isNotEmpty(),
                            songResults = merged,
                            searchMessage = "已加载 ${merged.size} 首结果（第 $nextPage 页）",
                        )
                    }
                }
                SearchTab.PLAYLIST -> {
                    val existingKeys = st.playlistResults.map { "${it.source}::${it.id}" }.toHashSet()
                    val more = aggregator.searchPlaylists(text, sources, page = nextPage)
                        .filter { existingKeys.add("${it.source}::${it.id}") }
                    val merged = st.playlistResults + more
                    _ui.update {
                        it.copy(
                            isLoadingMoreSearch = false,
                            searchPage = nextPage,
                            canLoadMoreSearch = more.isNotEmpty(),
                            playlistResults = merged,
                            searchMessage = "已加载 ${merged.size} 个歌单（第 $nextPage 页）",
                        )
                    }
                }
                SearchTab.ALBUM -> {
                    val existingKeys = st.albumResults.map { "${it.source}::${it.id}" }.toHashSet()
                    val more = aggregator.searchAlbums(text, sources, page = nextPage)
                        .filter { existingKeys.add("${it.source}::${it.id}") }
                    val merged = st.albumResults + more
                    _ui.update {
                        it.copy(
                            isLoadingMoreSearch = false,
                            searchPage = nextPage,
                            canLoadMoreSearch = more.isNotEmpty(),
                            albumResults = merged,
                            searchMessage = "已加载 ${merged.size} 张专辑（第 $nextPage 页）",
                        )
                    }
                }
            }
        }
    }

    fun handleIncomingShareText(sharedText: String) {
        val cleaned = sharedText.trim()
        if (cleaned.isEmpty()) return
        openSearch()
        _ui.update { it.copy(query = cleaned) }
        performSearch(cleaned)
    }

    // --- Batch selection ---
    fun toggleBatchMode() {
        _ui.update { it.copy(batchMode = !it.batchMode, selectedSongKeys = emptySet()) }
    }

    fun toggleSongSelected(song: Song) {
        _ui.update { st ->
            val next = st.selectedSongKeys.toMutableSet()
            if (!next.add(song.uniqueKey)) next.remove(song.uniqueKey)
            st.copy(selectedSongKeys = next)
        }
    }

    fun selectAllSearchSongs() {
        _ui.update { st ->
            val all = st.songResults.map { it.uniqueKey }.toSet()
            val next = if (st.selectedSongKeys.size == all.size) emptySet() else all
            st.copy(selectedSongKeys = next)
        }
    }

    fun downloadSelectedSearchSongs() {
        val state = _ui.value
        val selected = state.songResults.filter { it.uniqueKey in state.selectedSongKeys }
        requestDownload(selected, DownloadOrigin.SEARCH_SELECTION)
    }

    // --- Discover ---
    fun selectDiscoverSource(source: MusicSource) {
        val currentSub = _ui.value.discoverSubTab
        val adjustedSub = when {
            currentSub == DiscoverSubTab.TOPLISTS && !source.supportsTopList -> DiscoverSubTab.CATEGORIES
            currentSub == DiscoverSubTab.CATEGORIES && !source.supportsCategories -> DiscoverSubTab.TOPLISTS
            currentSub == DiscoverSubTab.USER_PLAYLISTS && !source.supportsUserPlaylists -> DiscoverSubTab.TOPLISTS
            else -> currentSub
        }
        loadDiscoverData(source, adjustedSub)
    }

    fun selectDiscoverSubTab(tab: DiscoverSubTab) {
        loadDiscoverData(_ui.value.discoverSource, tab)
    }

    fun loadDiscoverData(source: MusicSource, subTab: DiscoverSubTab) {
        savedStateHandle[AppBackStackResolver.KEY_DISCOVER_SOURCE] = source.id
        savedStateHandle[AppBackStackResolver.KEY_DISCOVER_SUBTAB] = subTab.name
        _ui.update {
            it.copy(
                discoverSource = source,
                discoverSubTab = subTab,
                isDiscoverLoading = true,
                discoverMessage = "",
            )
        }
        viewModelScope.launch {
            if (source == MusicSource.PODCAST) {
                podcastPrewarmJob?.cancel()
                podcastPrewarmJob = launch(Dispatchers.IO) {
                    delay(1_800L)
                    aggregator.prewarmPodcasts(2)
                }
            } else {
                podcastPrewarmJob?.cancel()
            }
            when (subTab) {
                DiscoverSubTab.TOPLISTS -> {
                    val lists = aggregator.getTopLists(source.id)
                    _ui.update {
                        it.copy(
                            isDiscoverLoading = false,
                            topLists = lists,
                            discoverMessage = if (lists.isEmpty()) "该平台暂未获取到排行榜" else "",
                        )
                    }
                }
                DiscoverSubTab.CATEGORIES -> {
                    val cats = aggregator.getPlaylistCategories(source.id)
                    val firstId = cats.firstOrNull()?.id.orEmpty()
                    val pls = aggregator.getCategoryPlaylists(source.id, firstId, page = 1)
                        .distinctBy { "${it.source}::${it.id}" }
                    _ui.update {
                        it.copy(
                            isDiscoverLoading = false,
                            isLoadingMoreCategory = false,
                            categoryPage = 1,
                            canLoadMoreCategory = pls.size >= 10,
                            categories = cats,
                            selectedCategoryId = firstId,
                            categoryPlaylists = pls,
                            discoverMessage = if (pls.isEmpty()) "暂无分类歌单数据" else "",
                        )
                    }
                }
                DiscoverSubTab.USER_PLAYLISTS -> {
                    val hasCookie = !repository.cookies.value[source.id].isNullOrBlank()
                    val boundForSource = repository.boundPlaylists.value.filter { it.source == source.id }
                    val remotePls = if (hasCookie) aggregator.getUserPlaylists(source.id) else emptyList()
                    val merged = mergeUserAndBoundPlaylists(remotePls, boundForSource)
                    val msg = buildUserPlaylistMessage(source, hasCookie, remotePls.isEmpty(), merged.isEmpty())
                    _ui.update {
                        it.copy(
                            isDiscoverLoading = false,
                            userPlaylists = merged,
                            discoverMessage = msg,
                        )
                    }
                }
            }
        }
    }

    private fun mergeUserAndBoundPlaylists(remote: List<Playlist>, bound: List<Playlist>): List<Playlist> {
        val seenIds = HashSet<String>()
        val seenGcids = HashSet<String>()
        val out = mutableListOf<Playlist>()
        // Keep bound playlists tagged so users can always unbind them
        val boundIds = bound.map { it.id }.toSet()
        remote.forEach { pl ->
            val gcid = pl.extra["gcid"].orEmpty()
            val marked = if (pl.id in boundIds || (gcid.isNotEmpty() && gcid in boundIds)) {
                pl.copy(extra = pl.extra + ("bound" to "true"))
            } else {
                pl
            }
            if (seenIds.add(marked.id)) {
                if (gcid.isNotEmpty()) seenGcids.add(gcid)
                out.add(marked)
            }
        }
        bound.forEach { pl ->
            val gcid = pl.extra["gcid"].orEmpty().ifBlank { if (pl.id.startsWith("collection_")) pl.id else "" }
            val duplicateByGcid = gcid.isNotEmpty() && gcid in seenGcids
            if (!duplicateByGcid && seenIds.add(pl.id)) {
                out.add(pl.copy(extra = pl.extra + ("bound" to "true")))
            }
        }
        return out
    }

    private fun buildUserPlaylistMessage(
        source: MusicSource,
        hasCookie: Boolean,
        remoteEmpty: Boolean,
        mergedEmpty: Boolean,
    ): String {
        if (!hasCookie) {
            return when (source) {
                MusicSource.KUGOU -> if (mergedEmpty) {
                    "推荐点击下方「扫码登录酷狗」直拉个人云歌单，也可免登录直接点击「绑定歌单链接」。"
                } else {
                    "当前展示已绑定歌单；扫码登录酷狗后可同步拉取账号云歌单。"
                }
                MusicSource.KUWO -> if (mergedEmpty) {
                    "酷我支持账号拉取或免登录绑定歌单分享链接：在酷我 App 将歌单设为公开、复制分享链接粘进来即可。"
                } else {
                    "当前展示已绑定歌单；可继续绑定更多公开歌单链接或登录酷我账号尝试直拉。"
                }
                MusicSource.PODCAST -> if (mergedEmpty) {
                    "尚未订阅播客：点上方「订阅 RSS 播客」粘贴任意 RSS 地址或 Apple Podcasts 链接，或在「精选播客 / 难度分类」点开节目一键订阅。"
                } else {
                    ""
                }
                else -> if (mergedEmpty) {
                    "请先登录 ${source.displayName} 账号，或点击上方「绑定歌单链接」免登录添加。"
                } else {
                    ""
                }
            }
        }
        if (remoteEmpty) {
            return when (source) {
                MusicSource.KUGOU -> "当前酷狗凭证未拉取到云歌单（网页 Cookie 权限较低，易被拦截），建议使用「扫码登录酷狗」或「绑定歌单链接」。"
                MusicSource.KUWO -> "酷我账号接口未返回歌单（部分私密歌单受平台限制），请点上方「绑定歌单链接」粘贴公开歌单链接作为兜底。"
                else -> if (mergedEmpty) "未获取到个人歌单，请检查登录状态是否有效，或尝试「绑定歌单链接」。" else ""
            }
        }
        return ""
    }

    fun bindPlaylistFromLink(
        rawInput: String,
        preferredSource: MusicSource = _ui.value.discoverSource,
        onComplete: (Boolean) -> Unit = {},
    ) {
        val text = rawInput.trim()
        if (text.isEmpty()) {
            showToast("请先粘贴歌单分享链接或歌单 ID")
            onComplete(false)
            return
        }
        _ui.update { it.copy(isBindingPlaylist = true) }
        viewModelScope.launch {
            val resolved = aggregator.parsePlaylistLink(text, preferredSource)
            _ui.update { it.copy(isBindingPlaylist = false) }
            if (resolved == null) {
                showToast(
                    if (preferredSource == MusicSource.PODCAST) {
                        "未能解析该 RSS 或播客链接，请确认地址有效且网络可访问"
                    } else {
                        "未能解析该歌单链接，请确认歌单已设为公开并复制完整分享链接"
                    }
                )
                onComplete(false)
                return@launch
            }
            val (pl, songs) = resolved
            val saved = pl.copy(
                trackCount = songs.size.takeIf { it > 0 } ?: pl.trackCount,
                cover = pl.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() },
                extra = pl.extra + ("bound" to "true"),
            )
            repository.addBoundPlaylist(saved)
            val targetSrc = MusicSource.fromId(saved.source)
            if (targetSrc != null && targetSrc.supportsUserPlaylists) {
                loadDiscoverData(targetSrc, DiscoverSubTab.USER_PLAYLISTS)
            } else if (_ui.value.discoverSubTab == DiscoverSubTab.USER_PLAYLISTS) {
                loadDiscoverData(_ui.value.discoverSource, DiscoverSubTab.USER_PLAYLISTS)
            }
            val toastText = if (targetSrc == MusicSource.PODCAST) {
                "已订阅播客「${saved.name}」（共 ${saved.trackCount} 期）"
            } else {
                "已绑定「${saved.name}」（共 ${saved.trackCount} 首）"
            }
            showToast(toastText)
            onComplete(true)
        }
    }

    fun togglePodcastSubscription(detail: DetailPageState) {
        val feedId = detail.onlineId.trim()
        if (detail.source != MusicSource.PODCAST.id || feedId.isEmpty()) return
        val existing = repository.boundPlaylists.value.firstOrNull {
            it.source == MusicSource.PODCAST.id && it.id == feedId
        }
        if (existing != null) {
            repository.removeBoundPlaylist(existing.source, existing.id)
            showToast("已取消订阅「${existing.name}」")
        } else {
            val sub = Playlist(
                id = feedId,
                name = detail.title,
                cover = detail.cover.ifBlank { detail.songs.firstOrNull()?.cover.orEmpty() },
                trackCount = detail.songs.size,
                creator = detail.songs.firstOrNull()?.artist.orEmpty().ifBlank { "英文播客" },
                description = detail.description,
                source = MusicSource.PODCAST.id,
                link = feedId,
                extra = mapOf("feedUrl" to feedId, "bound" to "true"),
            )
            repository.addBoundPlaylist(sub)
            showToast("已订阅播客「${sub.name}」")
        }
        if (_ui.value.discoverSource == MusicSource.PODCAST &&
            _ui.value.discoverSubTab == DiscoverSubTab.USER_PLAYLISTS
        ) {
            loadDiscoverData(MusicSource.PODCAST, DiscoverSubTab.USER_PLAYLISTS)
        }
    }

    fun removeBoundPlaylist(playlist: Playlist) {
        repository.removeBoundPlaylist(playlist.source, playlist.id)
        showToast("已移除绑定歌单「${playlist.name}」")
        if (_ui.value.discoverSubTab == DiscoverSubTab.USER_PLAYLISTS) {
            loadDiscoverData(_ui.value.discoverSource, DiscoverSubTab.USER_PLAYLISTS)
        }
    }

    fun saveQrAndOpenApp(source: MusicSource, bitmap: Bitmap) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { saveQrBitmapToGallery(source, bitmap) }
            val launched = launchExternalMusicApp(source)
            val appName = when (source) {
                MusicSource.KUGOU -> "酷狗音乐"
                MusicSource.NETEASE -> "网易云音乐"
                MusicSource.QQ -> "QQ / QQ 音乐"
                MusicSource.BILIBILI -> "哔哩哔哩"
                else -> source.displayName
            }
            when {
                saved && launched -> showToast("二维码已存相册，请在 $appName「扫一扫 → 相册」选图登录")
                saved && !launched -> showToast("二维码已保存到相册，请手动打开 $appName 扫码登录")
                !saved && launched -> showToast("保存图片失败，已为你打开 $appName（可截屏后从相册扫码）")
                else -> showToast("保存二维码失败，请截屏后打开 $appName 相册扫码")
            }
        }
    }

    private fun saveQrBitmapToGallery(source: MusicSource, bitmap: Bitmap): Boolean = runCatching {
        val pad = 48
        val padded = Bitmap.createBitmap(bitmap.width + pad * 2, bitmap.height + pad * 2, Bitmap.Config.ARGB_8888)
        Canvas(padded).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, pad.toFloat(), pad.toFloat(), null)
        }
        val fileName = "gomusic_qr_${source.id}_${System.currentTimeMillis()}.png"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GoMusic")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = app.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
                resolver.openOutputStream(uri)?.use { out ->
                    padded.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return@runCatching false
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val picDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "GoMusic",
                ).apply { mkdirs() }
                val outFile = File(picDir, fileName)
                FileOutputStream(outFile).use { out ->
                    padded.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                MediaScannerConnection.scanFile(app, arrayOf(outFile.absolutePath), arrayOf("image/png"), null)
                true
            }
        } finally {
            padded.recycle()
        }
    }.getOrDefault(false)

    private fun launchExternalMusicApp(source: MusicSource): Boolean {
        val packages = when (source) {
            MusicSource.KUGOU -> listOf("com.kugou.android", "com.kugou.android.lite")
            MusicSource.NETEASE -> listOf("com.netease.cloudmusic")
            MusicSource.QQ -> listOf("com.tencent.mobileqq", "com.tencent.qqmusic", "com.tencent.tim")
            MusicSource.BILIBILI -> listOf("tv.danmaku.bili")
            else -> emptyList()
        }
        val pm = app.packageManager
        for (pkg in packages) {
            val launch = pm.getLaunchIntentForPackage(pkg) ?: continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { app.startActivity(launch) }.isSuccess) {
                return true
            }
        }
        return false
    }

    fun selectCategory(categoryId: String) {
        val src = _ui.value.discoverSource
        _ui.update {
            it.copy(
                selectedCategoryId = categoryId,
                isDiscoverLoading = true,
                isLoadingMoreCategory = false,
                categoryPage = 1,
                canLoadMoreCategory = false,
            )
        }
        viewModelScope.launch {
            val pls = aggregator.getCategoryPlaylists(src.id, categoryId, page = 1)
                .distinctBy { "${it.source}::${it.id}" }
            _ui.update {
                it.copy(
                    isDiscoverLoading = false,
                    categoryPage = 1,
                    canLoadMoreCategory = pls.size >= 10,
                    categoryPlaylists = pls,
                )
            }
        }
    }

    fun loadMoreCategoryPlaylists() {
        val st = _ui.value
        if (st.isDiscoverLoading || st.isLoadingMoreCategory || !st.canLoadMoreCategory) return
        val nextPage = st.categoryPage + 1
        _ui.update { it.copy(isLoadingMoreCategory = true) }
        viewModelScope.launch {
            val existing = st.categoryPlaylists.map { "${it.source}::${it.id}" }.toHashSet()
            val more = aggregator.getCategoryPlaylists(st.discoverSource.id, st.selectedCategoryId, page = nextPage)
                .filter { existing.add("${it.source}::${it.id}") }
            _ui.update {
                it.copy(
                    isLoadingMoreCategory = false,
                    categoryPage = nextPage,
                    canLoadMoreCategory = more.isNotEmpty(),
                    categoryPlaylists = st.categoryPlaylists + more,
                )
            }
        }
    }

    // --- Detail Pages ---
    fun openTopList(topList: TopList) {
        val reqId = ++detailRequestSeq
        if (topList.source == MusicSource.PODCAST.id) {
            val itunesId = topList.extra[com.gomusicdl.android.engine.PodcastProvider.EXTRA_ITUNES_ID].orEmpty()
            val feedUrl = topList.extra[com.gomusicdl.android.engine.PodcastProvider.EXTRA_FEED_URL].orEmpty().ifBlank { topList.id }
            com.gomusicdl.android.engine.PodcastProvider.rememberItunesFeedMapping(itunesId, feedUrl)
        }
        val baseSubtitle = "${MusicSource.fromId(topList.source)?.displayName ?: topList.source} · ${topList.updateFrequency.ifBlank { "排行榜" }}"
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = topList.name,
                    subtitle = baseSubtitle,
                    cover = topList.cover,
                    source = topList.source,
                    onlineId = topList.id,
                    description = topList.description,
                    isLoading = true,
                    errorMessage = "",
                    isOnlineTopList = true,
                    listKind = DetailListKind.ONLINE,
                )
            )
        }
        viewModelScope.launch {
            val songs = aggregator.getTopListSongs(topList.source, topList.id)
            if (reqId != detailRequestSeq) return@launch
            _ui.update { st ->
                st.detailPage?.let { d ->
                    st.copy(
                        detailPage = d.copy(
                            songs = songs,
                            originalSongs = songs,
                            isLoading = false,
                            errorMessage = if (songs.isEmpty()) {
                                if (topList.source == MusicSource.PODCAST.id) {
                                    "拉取节目单集超时或网络波动，请点击下方重试"
                                } else {
                                    "未能加载该榜单曲目，请检查网络后重试"
                                }
                            } else "",
                            subtitle = if (songs.isNotEmpty()) {
                                "$baseSubtitle · ${songs.size} ${if (topList.source == MusicSource.PODCAST.id) "期" else "首"}"
                            } else baseSubtitle,
                        )
                    )
                } ?: st
            }
        }
    }

    fun openPlaylistOrAlbum(playlist: Playlist) {
        val reqId = ++detailRequestSeq
        if (playlist.source == MusicSource.PODCAST.id) {
            val itunesId = playlist.extra[com.gomusicdl.android.engine.PodcastProvider.EXTRA_ITUNES_ID].orEmpty()
            val feedUrl = playlist.extra[com.gomusicdl.android.engine.PodcastProvider.EXTRA_FEED_URL].orEmpty().ifBlank { playlist.id }
            com.gomusicdl.android.engine.PodcastProvider.rememberItunesFeedMapping(itunesId, feedUrl)
        }
        val baseSubtitle = playlist.creator.ifBlank { MusicSource.fromId(playlist.source)?.displayName.orEmpty() }
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = playlist.name,
                    subtitle = baseSubtitle,
                    cover = playlist.cover,
                    source = playlist.source,
                    onlineId = playlist.id,
                    description = playlist.description,
                    isLoading = true,
                    errorMessage = "",
                    isOnlineAlbum = playlist.isAlbum,
                    listKind = DetailListKind.ONLINE,
                )
            )
        }
        viewModelScope.launch {
            val pair = if (playlist.isAlbum) {
                aggregator.getAlbumDetail(playlist.source, playlist.id)
            } else {
                aggregator.getPlaylistDetail(playlist.source, playlist.id)
            }
            if (reqId != detailRequestSeq) return@launch
            if (pair != null && playlist.extra["bound"] == "true") {
                repository.updateBoundPlaylistMeta(
                    playlist.copy(
                        name = pair.first.name.ifBlank { playlist.name },
                        cover = pair.first.cover.ifBlank { playlist.cover },
                        trackCount = pair.second.size.takeIf { it > 0 } ?: pair.first.trackCount.takeIf { it > 0 } ?: playlist.trackCount,
                        creator = pair.first.creator.ifBlank { playlist.creator },
                        description = pair.first.description.ifBlank { playlist.description },
                    )
                )
            }
            _ui.update { st ->
                val cur = st.detailPage ?: return@update st
                if (pair != null && pair.second.isNotEmpty()) {
                    st.copy(
                        detailPage = cur.copy(
                            title = pair.first.name.ifBlank { cur.title },
                            cover = pair.first.cover.ifBlank { cur.cover },
                            onlineId = pair.first.id.ifBlank { cur.onlineId },
                            description = pair.first.description.ifBlank { cur.description },
                            subtitle = "${pair.first.creator.ifBlank { baseSubtitle }} · 共 ${pair.second.size} ${if (cur.source == MusicSource.PODCAST.id) "期" else "首"}",
                            songs = pair.second,
                            originalSongs = pair.second,
                            isLoading = false,
                            errorMessage = "",
                        )
                    )
                } else {
                    st.copy(
                        detailPage = cur.copy(
                            isLoading = false,
                            errorMessage = if (cur.source == MusicSource.PODCAST.id) {
                                "拉取节目单集超时或源站波动，请点击下方重试"
                            } else if (cur.source == MusicSource.JAMENDO.id) {
                                "未能读取列表。请检查网络和账号设置中的 Jamendo client_id。"
                            } else if (cur.source in setOf(MusicSource.APPLE.id, MusicSource.JOOX.id, MusicSource.FIVESING.id)) {
                                "未读取到公开曲目，可能受地区、分享权限或网页加载方式影响。"
                            } else {
                                "暂未获取到歌曲列表，请检查网络或切换代理后重试"
                            },
                        )
                    )
                }
            }
        }
    }

    fun retryDetailPage() {
        val cur = _ui.value.detailPage ?: return
        if (cur.listKind != DetailListKind.ONLINE || cur.source.isBlank() || cur.onlineId.isBlank()) return
        if (cur.isOnlineTopList) {
            openTopList(
                TopList(
                    id = cur.onlineId,
                    name = cur.title,
                    cover = cur.cover,
                    description = cur.description,
                    source = cur.source,
                )
            )
        } else {
            openPlaylistOrAlbum(
                Playlist(
                    id = cur.onlineId,
                    name = cur.title,
                    cover = cur.cover,
                    creator = cur.subtitle.substringBefore(" · 共 "),
                    description = cur.description,
                    source = cur.source,
                    isAlbum = cur.isOnlineAlbum,
                )
            )
        }
    }

    fun openLocalCollection(col: LocalCollection) {
        detailRequestSeq++
        saveDetailRouteState(DetailListKind.LOCAL_COLLECTION, col.id)
        val songs = repository.getCollectionSongs(col.id)
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = col.name,
                    subtitle = "自建歌单 · 共 ${songs.size} 首",
                    cover = col.cover,
                    source = "local",
                    description = col.description,
                    songs = songs,
                    originalSongs = songs,
                    localCollectionId = col.id,
                    listKind = DetailListKind.LOCAL_COLLECTION,
                )
            )
        }
    }

    fun openFavorites() {
        detailRequestSeq++
        saveDetailRouteState(DetailListKind.FAVORITES)
        val songs = repository.favorites.value
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = "我喜欢的音乐",
                    subtitle = "共 ${songs.size} 首",
                    cover = songs.firstOrNull()?.cover.orEmpty(),
                    source = "local",
                    songs = songs,
                    originalSongs = songs,
                    listKind = DetailListKind.FAVORITES,
                )
            )
        }
    }

    fun openRecentPlayed() {
        detailRequestSeq++
        saveDetailRouteState(DetailListKind.RECENT)
        val songs = repository.recentPlayed.value
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = "最近播放",
                    subtitle = "共 ${songs.size} 首",
                    cover = songs.firstOrNull()?.cover.orEmpty(),
                    source = "local",
                    songs = songs,
                    originalSongs = songs,
                    listKind = DetailListKind.RECENT,
                )
            )
        }
    }

    fun openVirtualList(title: String, songs: List<Song>) {
        detailRequestSeq++
        saveDetailRouteState(null)
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = title,
                    subtitle = "共 ${songs.size} 首",
                    cover = songs.firstOrNull()?.cover.orEmpty(),
                    source = "local",
                    songs = songs,
                    originalSongs = songs,
                    listKind = DetailListKind.ONLINE,
                )
            )
        }
    }

    fun closeDetailPage() {
        detailRequestSeq++
        saveDetailRouteState(null)
        _ui.value.detailPage?.let { detail ->
            if (detail.isReordering && detail.isPersistedList) {
                persistDetailSongs(detail, detail.songs)
            }
        }
        _ui.update { it.copy(detailPage = null) }
    }

    fun sortDetailSongs(order: PlaylistSortOrder) {
        val detail = _ui.value.detailPage ?: return
        if (detail.songs.size <= 1) return
        val sorted = if (order == PlaylistSortOrder.DEFAULT && !detail.isPersistedList) {
            detail.originalSongs
        } else {
            PlaylistSorter.sort(detail.songs, order)
        }
        if (detail.isPersistedList) {
            persistDetailSongs(detail, sorted)
        }
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(
                    detailPage = cur.copy(
                        songs = sorted,
                        originalSongs = if (cur.isPersistedList) sorted else cur.originalSongs,
                        sortOrder = order,
                        cover = cur.cover.ifBlank { sorted.firstOrNull()?.cover.orEmpty() },
                    )
                )
            } ?: st
        }
        showToast(if (detail.isPersistedList) "已${order.label}并保存" else "已${order.label}")
    }

    fun setDetailReordering(enabled: Boolean) {
        val detail = _ui.value.detailPage ?: return
        if (!enabled && detail.isReordering) {
            if (detail.isPersistedList) {
                persistDetailSongs(detail, detail.songs)
                showToast("歌单顺序已保存")
            } else {
                showToast("已更新当前歌单顺序")
            }
        }
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(detailPage = cur.copy(isReordering = enabled))
            } ?: st
        }
    }

    fun moveDetailSong(fromIndex: Int, toIndex: Int, persistNow: Boolean = true) {
        val detail = _ui.value.detailPage ?: return
        val moved = PlaylistSorter.moveItem(detail.songs, fromIndex, toIndex)
        if (moved === detail.songs) return
        if (persistNow && detail.isPersistedList) {
            persistDetailSongs(detail, moved)
        }
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(
                    detailPage = cur.copy(
                        songs = moved,
                        originalSongs = if (cur.isPersistedList) moved else cur.originalSongs,
                        sortOrder = PlaylistSortOrder.DEFAULT,
                    )
                )
            } ?: st
        }
    }

    fun moveDetailSongToTop(index: Int) {
        moveDetailSong(index, 0, persistNow = true)
    }

    fun commitDetailSongOrder() {
        val detail = _ui.value.detailPage ?: return
        if (detail.isPersistedList) {
            persistDetailSongs(detail, detail.songs)
        }
    }

    fun removeSongFromDetailCollection(song: Song) {
        val detail = _ui.value.detailPage ?: return
        val colId = detail.localCollectionId ?: return
        if (detail.listKind != DetailListKind.LOCAL_COLLECTION) return
        repository.removeSongFromCollection(colId, song.uniqueKey)
        val remaining = detail.songs.filterNot { it.uniqueKey == song.uniqueKey }
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(
                    detailPage = cur.copy(
                        songs = remaining,
                        originalSongs = remaining,
                        subtitle = "自建歌单 · 共 ${remaining.size} 首",
                    )
                )
            } ?: st
        }
        showToast("已从歌单移除：${song.name}")
    }

    fun toggleFavoriteFromDetail(song: Song) {
        val added = repository.toggleFavorite(song)
        showToast(if (added) "已加入我喜欢" else "已取消喜欢")
        val detail = _ui.value.detailPage ?: return
        if (detail.listKind == DetailListKind.FAVORITES) {
            val updated = repository.favorites.value
            _ui.update { st ->
                st.detailPage?.let { cur ->
                    st.copy(
                        detailPage = cur.copy(
                            songs = updated,
                            originalSongs = updated,
                            subtitle = "共 ${updated.size} 首",
                        )
                    )
                } ?: st
            }
        }
    }

    private fun persistDetailSongs(detail: DetailPageState, songs: List<Song>) {
        when (detail.listKind) {
            DetailListKind.LOCAL_COLLECTION -> {
                detail.localCollectionId?.let { repository.reorderCollectionSongs(it, songs) }
            }
            DetailListKind.FAVORITES -> repository.reorderFavorites(songs)
            DetailListKind.RECENT -> repository.reorderRecentPlayed(songs)
            DetailListKind.ONLINE -> Unit
        }
    }

    fun importDetailToLocalCollection() {
        val detail = _ui.value.detailPage ?: return
        if (detail.songs.isEmpty()) return
        repository.createCollection(detail.title, detail.description, detail.songs)
        showToast("已导入「${detail.title}」到自建歌单")
    }

    // --- Detail Page Search, Batch Selection, Dedup & Rename ---

    fun setDetailSearchVisible(visible: Boolean) {
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(
                    detailPage = cur.copy(
                        searchVisible = visible,
                        searchQuery = if (visible) cur.searchQuery else "",
                    )
                )
            } ?: st
        }
    }

    fun updateDetailSearchQuery(query: String) {
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(detailPage = cur.copy(searchQuery = query))
            } ?: st
        }
    }

    fun toggleDetailBatchMode(enabled: Boolean? = null) {
        _ui.update { st ->
            st.detailPage?.let { cur ->
                val target = enabled ?: !cur.batchMode
                st.copy(
                    detailPage = cur.copy(
                        batchMode = target,
                        isReordering = if (target) false else cur.isReordering,
                        selectedSongKeys = if (target) cur.selectedSongKeys else emptySet(),
                    )
                )
            } ?: st
        }
    }

    fun toggleDetailSongSelected(song: Song) {
        _ui.update { st ->
            st.detailPage?.let { cur ->
                val next = cur.selectedSongKeys.toMutableSet()
                if (!next.add(song.uniqueKey)) next.remove(song.uniqueKey)
                st.copy(detailPage = cur.copy(selectedSongKeys = next))
            } ?: st
        }
    }

    fun selectAllVisibleDetailSongs(visibleSongs: List<Song>) {
        val visibleKeys = visibleSongs.map { it.uniqueKey }.toSet()
        if (visibleKeys.isEmpty()) return
        _ui.update { st ->
            st.detailPage?.let { cur ->
                val allSelected = visibleKeys.all { it in cur.selectedSongKeys }
                val next = if (allSelected) {
                    cur.selectedSongKeys - visibleKeys
                } else {
                    cur.selectedSongKeys + visibleKeys
                }
                st.copy(detailPage = cur.copy(selectedSongKeys = next))
            } ?: st
        }
    }

    fun downloadSelectedDetailSongs() {
        val detail = _ui.value.detailPage ?: return
        val selected = detail.songs.filter { it.uniqueKey in detail.selectedSongKeys }
        requestDownload(selected, DownloadOrigin.DETAIL_SELECTION)
    }

    fun addSelectedDetailSongsToQueueNext() {
        val detail = _ui.value.detailPage ?: return
        val selected = detail.songs.filter { it.uniqueKey in detail.selectedSongKeys }
        if (selected.isEmpty()) return
        val added = playerController.addBatchToQueueNext(selected)
        toggleDetailBatchMode(false)
        showToast(if (added > 0) "已将 $added 首加入下一首待播" else "所选曲目已在播放中")
    }

    fun openBatchAddSelectedDetailToCollection() {
        val detail = _ui.value.detailPage ?: return
        val selected = detail.songs.filter { it.uniqueKey in detail.selectedSongKeys }
        if (selected.isEmpty()) return
        openBatchAddToCollection(selected)
    }

    fun removeSelectedFromDetail() {
        val detail = _ui.value.detailPage ?: return
        if (!detail.isPersistedList || detail.selectedSongKeys.isEmpty()) return
        val keys = detail.selectedSongKeys
        val removedCount = when (detail.listKind) {
            DetailListKind.LOCAL_COLLECTION -> {
                detail.localCollectionId?.let { repository.removeSongsFromCollection(it, keys) } ?: 0
            }
            DetailListKind.FAVORITES -> repository.removeFavoritesBatch(keys)
            DetailListKind.RECENT -> repository.removeRecentPlayedBatch(keys)
            DetailListKind.ONLINE -> 0
        }
        val remaining = detail.songs.filterNot { it.uniqueKey in keys }
        val newSub = when (detail.listKind) {
            DetailListKind.LOCAL_COLLECTION -> "自建歌单 · 共 ${remaining.size} 首"
            else -> "共 ${remaining.size} 首"
        }
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(
                    detailPage = cur.copy(
                        songs = remaining,
                        originalSongs = remaining,
                        subtitle = newSub,
                        batchMode = false,
                        selectedSongKeys = emptySet(),
                    )
                )
            } ?: st
        }
        showToast("已移出 $removedCount 首歌曲")
    }

    fun renameDetailCollection(newName: String) {
        val detail = _ui.value.detailPage ?: return
        val colId = detail.localCollectionId ?: return
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) {
            showToast("歌单名称不能为空")
            return
        }
        if (repository.renameCollection(colId, cleaned)) {
            _ui.update { st ->
                st.detailPage?.let { cur -> st.copy(detailPage = cur.copy(title = cleaned)) } ?: st
            }
            showToast("歌单已重命名为「$cleaned」")
        }
    }

    fun renameLocalCollection(collectionId: Long, newName: String) {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) {
            showToast("歌单名称不能为空")
            return
        }
        if (repository.renameCollection(collectionId, cleaned)) {
            _ui.update { st ->
                val cur = st.detailPage
                if (cur != null && cur.localCollectionId == collectionId) {
                    st.copy(detailPage = cur.copy(title = cleaned))
                } else st
            }
            showToast("歌单已重命名为「$cleaned」")
        }
    }

    fun deduplicateDetailSongs() {
        val detail = _ui.value.detailPage ?: return
        if (detail.songs.size <= 1) return
        val deduped = PlaylistSorter.deduplicateSongs(detail.songs)
        val removed = detail.songs.size - deduped.size
        if (removed <= 0) {
            showToast("当前歌单没有检测到重复歌曲")
            return
        }
        if (detail.isPersistedList) {
            persistDetailSongs(detail, deduped)
        }
        val newSub = when (detail.listKind) {
            DetailListKind.LOCAL_COLLECTION -> "自建歌单 · 共 ${deduped.size} 首"
            DetailListKind.FAVORITES, DetailListKind.RECENT -> "共 ${deduped.size} 首"
            DetailListKind.ONLINE -> "${detail.subtitle.substringBefore(" · 共")} · 共 ${deduped.size} 首"
        }
        _ui.update { st ->
            st.detailPage?.let { cur ->
                st.copy(
                    detailPage = cur.copy(
                        songs = deduped,
                        originalSongs = if (cur.isPersistedList) deduped else cur.originalSongs,
                        subtitle = newSub,
                    )
                )
            } ?: st
        }
        showToast(if (detail.isPersistedList) "已智能去重 $removed 首并保存" else "已智能去重 $removed 首")
    }

    // --- Local Music ---
    fun scanLocalMusic() {
        if (localScanJob?.isActive == true) return
        _ui.update { it.copy(isScanningLocal = true) }
        localScanJob = viewModelScope.launch {
            val scanned = LocalMusicScanner.scanDeviceAudio(app)
            _ui.update { it.copy(localSongs = scanned, isScanningLocal = false) }
        }
    }

    fun deleteLocalAudioFiles(songs: List<Song>) {
        val targets = songs.filter { it.isLocal }.distinctBy { it.uniqueKey }
        if (targets.isEmpty() || _ui.value.isDeletingLocal) return
        _ui.update { it.copy(isDeletingLocal = true) }
        viewModelScope.launch {
            val outcome = LocalAudioDeleter.deleteLocalSongs(app, targets)
            if (outcome.deletedSongs.isNotEmpty()) {
                finalizeDeletedLocalSongs(outcome.deletedSongs)
            }
            val pending = outcome.pendingRequest
            if (pending != null) {
                _pendingLocalDeleteRequest.value = pending
            } else {
                _ui.update { it.copy(isDeletingLocal = false) }
                showToast(
                    LocalAudioDeleter.buildDeleteResultToast(
                        deletedSongs = outcome.deletedSongs,
                        failedCount = outcome.failedSongs.size,
                    )
                )
            }
        }
    }

    fun onLocalDeleteConsentResult(granted: Boolean) {
        val pending = _pendingLocalDeleteRequest.value ?: return
        _pendingLocalDeleteRequest.value = null
        viewModelScope.launch {
            if (!granted) {
                _ui.update { it.copy(isDeletingLocal = false) }
                val cancelledTotal = pending.pendingSongs.size + pending.remainingQueueAfterGrant.size
                showToast(
                    LocalAudioDeleter.buildDeleteResultToast(
                        deletedSongs = pending.alreadyDeletedSongs,
                        failedCount = pending.failedSongs.size,
                        cancelledCount = cancelledTotal,
                    )
                )
                return@launch
            }

            if (!pending.requiresManualRetryAfterGrant) {
                LocalAudioDeleter.cleanupSidecarLyricsForSongs(app, pending.pendingSongs)
                finalizeDeletedLocalSongs(pending.pendingSongs)
                val allDeleted = pending.alreadyDeletedSongs + pending.pendingSongs
                _ui.update { it.copy(isDeletingLocal = false) }
                showToast(
                    LocalAudioDeleter.buildDeleteResultToast(
                        deletedSongs = allDeleted,
                        failedCount = pending.failedSongs.size,
                    )
                )
                return@launch
            }

            // Android 10 (API 29) RecoverableSecurityException grants consent for one item at a time.
            val (newlyDeleted, newlyFailed) = LocalAudioDeleter.retryDeleteAfterLegacyGrant(app, pending.pendingSongs)
            if (newlyDeleted.isNotEmpty()) {
                finalizeDeletedLocalSongs(newlyDeleted)
            }
            val totalDeleted = pending.alreadyDeletedSongs + newlyDeleted
            val totalFailed = pending.failedSongs + newlyFailed
            if (pending.remainingQueueAfterGrant.isNotEmpty()) {
                val nextOutcome = LocalAudioDeleter.deleteLocalSongs(app, pending.remainingQueueAfterGrant)
                if (nextOutcome.deletedSongs.isNotEmpty()) {
                    finalizeDeletedLocalSongs(nextOutcome.deletedSongs)
                }
                val combinedDeleted = totalDeleted + nextOutcome.deletedSongs
                val combinedFailed = totalFailed + nextOutcome.failedSongs
                val nextPending = nextOutcome.pendingRequest
                if (nextPending != null) {
                    _pendingLocalDeleteRequest.value = nextPending.copy(
                        alreadyDeletedSongs = combinedDeleted,
                        failedSongs = combinedFailed,
                    )
                    return@launch
                }
                _ui.update { it.copy(isDeletingLocal = false) }
                showToast(
                    LocalAudioDeleter.buildDeleteResultToast(
                        deletedSongs = combinedDeleted,
                        failedCount = combinedFailed.size,
                    )
                )
            } else {
                _ui.update { it.copy(isDeletingLocal = false) }
                showToast(
                    LocalAudioDeleter.buildDeleteResultToast(
                        deletedSongs = totalDeleted,
                        failedCount = totalFailed.size,
                    )
                )
            }
        }
    }

    private fun finalizeDeletedLocalSongs(deletedSongs: List<Song>) {
        val deletedKeys = deletedSongs.mapTo(HashSet()) { it.uniqueKey }
        if (deletedKeys.isEmpty()) return

        playerController.removeSongsFromQueue(deletedKeys)
        repository.removeFavoritesBatch(deletedKeys)
        repository.removeRecentPlayedBatch(deletedKeys)
        repository.collections.value.forEach { col ->
            repository.removeSongsFromCollection(col.id, deletedKeys)
        }

        _ui.update { st ->
            val updatedLocal = st.localSongs.filterNot { it.uniqueKey in deletedKeys }
            val updatedDetail = st.detailPage?.let { detail ->
                if (!detail.isPersistedList) detail
                else {
                    val nextSongs = detail.songs.filterNot { it.uniqueKey in deletedKeys }
                    val nextOrig = detail.originalSongs.filterNot { it.uniqueKey in deletedKeys }
                    if (nextSongs.size == detail.songs.size && nextOrig.size == detail.originalSongs.size) detail
                    else detail.copy(
                        songs = nextSongs,
                        originalSongs = nextOrig,
                        selectedSongKeys = detail.selectedSongKeys - deletedKeys,
                        subtitle = "${nextSongs.size} 首曲目",
                    )
                }
            }
            st.copy(
                localSongs = updatedLocal,
                detailPage = updatedDetail,
            )
        }
    }

    // --- Player & Dialogs ---
    fun setShowNowPlaying(show: Boolean) {
        _ui.update { it.copy(showNowPlaying = show) }
    }

    fun setShowQueueSheet(show: Boolean) {
        _ui.update { it.copy(showQueueSheet = show) }
    }

    fun setShowEqualizerSheet(show: Boolean) {
        _ui.update { it.copy(showEqualizerSheet = show) }
    }

    fun setShowSurroundSheet(show: Boolean) {
        _ui.update { it.copy(showSurroundSheet = show) }
    }

    fun openAddToCollection(song: Song) {
        _ui.update { it.copy(songsForCollectionDialog = listOf(song)) }
    }

    fun openBatchAddToCollection(songs: List<Song>) {
        if (songs.isEmpty()) return
        _ui.update { it.copy(songsForCollectionDialog = songs) }
    }

    fun closeAddToCollection() {
        _ui.update { it.copy(songsForCollectionDialog = emptyList()) }
    }

    fun addDialogSongsToCollection(collectionId: Long) {
        val songs = _ui.value.songsForCollectionDialog
        if (songs.isEmpty()) return
        val added = repository.addSongsToCollection(collectionId, songs)
        closeAddToCollection()
        toggleDetailBatchMode(false)
        showToast(
            if (songs.size == 1) {
                if (added > 0) "已收藏到歌单" else "该歌曲已在歌单中"
            } else {
                "已收藏 $added 首到歌单"
            }
        )
    }

    fun createCollectionWithDialogSongs(name: String) {
        val songs = _ui.value.songsForCollectionDialog
        if (songs.isEmpty()) return
        repository.createCollection(name, songs = songs)
        closeAddToCollection()
        toggleDetailBatchMode(false)
        showToast("已新建歌单「$name」并加入 ${songs.size} 首")
    }

    // --- Equalizer & Sound FX ---

    fun setEqEnabled(enabled: Boolean) {
        repository.updateSettings { it.copy(eqEnabled = enabled) }
    }

    fun selectEqPreset(preset: EqPreset) {
        repository.updateSettings {
            it.copy(
                eqEnabled = true,
                eqPreset = preset,
                eqBandLevelsMb = if (preset == EqPreset.CUSTOM) it.normalizedEqBands else preset.bandLevelsMb,
            )
        }
    }

    fun setEqBandLevel(bandIndex: Int, levelMb: Int) {
        if (bandIndex !in 0..4) return
        repository.updateSettings { s ->
            val next = s.normalizedEqBands.toMutableList()
            next[bandIndex] = levelMb.coerceIn(-1200, 1200)
            s.copy(
                eqEnabled = true,
                eqPreset = EqPreset.CUSTOM,
                eqBandLevelsMb = next,
            )
        }
    }

    fun setBassBoostStrength(strength: Int) {
        repository.updateSettings { it.copy(bassBoostStrength = strength.coerceIn(0, 1000)) }
    }

    fun resetEqualizer() {
        repository.updateSettings {
            it.copy(
                eqPreset = EqPreset.FLAT,
                eqBandLevelsMb = EqPreset.FLAT.bandLevelsMb,
                bassBoostStrength = 0,
            )
        }
        showToast("已重置均衡器曲线与重低音")
    }

    fun setSurroundEnabled(enabled: Boolean) {
        repository.updateSettings { it.copy(surroundEnabled = enabled) }
    }

    fun toggleSurroundAudio() {
        val next = !repository.settings.value.surroundEnabled
        repository.updateSettings { it.copy(surroundEnabled = next) }
        showToast(if (next) "已开启沉浸环绕声 (${repository.settings.value.surroundPreset.label})" else "已切换为标准原声")
    }

    fun selectSurroundPreset(preset: SurroundPreset) {
        repository.updateSettings {
            it.copy(
                surroundEnabled = true,
                surroundPreset = preset,
            )
        }
    }

    fun setSurroundStrength(strength: Int) {
        repository.updateSettings {
            it.copy(
                surroundEnabled = true,
                surroundStrength = strength.coerceIn(0, 100),
            )
        }
    }

    fun resetSurroundAudio() {
        repository.updateSettings {
            it.copy(
                surroundPreset = SurroundPreset.SURROUND_51,
                surroundStrength = AppSettings.DEFAULT_SURROUND_STRENGTH,
            )
        }
        showToast("已恢复默认 5.1 环绕声参数")
    }

    // --- Manual Lyric Search & Replace ---

    fun importLyricFile(ownerKey: String, uri: Uri) {
        if (uri.scheme != "content") {
            showToast("请使用系统文件选择器选择歌词文件")
            return
        }
        changeImportedLyrics(ownerKey, "歌词已保存到本机") {
            repository.importedLyrics.save(ownerKey) { app.contentResolver.openInputStream(uri) }
        }
    }

    fun clearImportedLyrics(ownerKey: String) {
        changeImportedLyrics(ownerKey, "已清除本机歌词副本") { repository.importedLyrics.clear(ownerKey) }
    }

    private fun changeImportedLyrics(ownerKey: String, success: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
                playerController.reloadImportedLyrics(ownerKey)
                showToast(success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: IllegalArgumentException) {
                showToast(invalid.message ?: "歌词文件格式不正确")
            } catch (_: Exception) {
                showToast("无法读写歌词文件，请检查文件和访问权限")
            }
        }
    }

    fun searchLyricCandidates(keyword: String) {
        val q = keyword.trim()
        if (q.isEmpty()) return
        lyricSearchJob?.cancel()
        val owner = playerController.state.value.currentSong?.uniqueKey
        _ui.update { it.copy(isSearchingLyrics = true, lyricSearchCandidates = emptyList()) }
        lyricSearchJob = viewModelScope.launch {
            val results = aggregator.searchLyricCandidates(q)
            val valid = playerController.state.value.currentSong?.uniqueKey == owner
            _ui.update { it.copy(isSearchingLyrics = false, lyricSearchCandidates = if (valid) results else emptyList()) }
        }
    }

    fun applyManualLyricCandidate(candidate: Song, onApplied: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = playerController.applyManualLyricCandidate(candidate)
            showToast(if (ok) "已更换歌词并按曲记忆" else "该候选曲目暂无可用歌词，请换一条试试")
            onApplied(ok)
        }
    }

    fun clearManualLyricOverride() {
        playerController.clearManualLyricOverride()
        showToast("已恢复当前歌曲默认歌词")
    }

    // --- Backup, Restore & M3U8 Playlist Sync ---

    fun exportBackupToUri(uri: Uri, includeSensitive: Boolean, libraryOnly: Boolean = false) {
        if (_ui.value.isBackupBusy) return
        _ui.update { it.copy(isBackupBusy = true) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val snapshot = BackupManager.buildSnapshot(repository, BuildConfig.VERSION_NAME, includeSensitive, libraryOnly)
                    val json = BackupManager.encodeBackupJson(snapshot, includeSensitive && !libraryOnly)
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("无法写入目标文件")
                    snapshot.summarize()
                }
            }
            _ui.update { it.copy(isBackupBusy = false) }
            res.onSuccess { summary ->
                showToast("已导出喜欢 ${summary.favoritesCount} 首 · 最近播放 ${summary.recentCount} 首 · 自建歌单 ${summary.collectionsCount} 个")
            }.onFailure { err ->
                showToast("导出备份失败：${err.message ?: "写入出错"}")
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        if (_ui.value.isBackupBusy) return
        _ui.update { it.copy(isBackupBusy = true) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("无法读取所选文件")
                    BackupManager.decodeBackupJson(text, repository.settings.value).getOrThrow()
                }
            }
            _ui.update { it.copy(isBackupBusy = false) }
            res.onSuccess { payload ->
                _ui.update {
                    it.copy(
                        pendingBackupRestore = payload,
                        pendingBackupSourceLabel = "本地 JSON 备份文件",
                    )
                }
            }.onFailure { err ->
                showToast("解析备份失败：${err.message ?: "格式错误"}")
            }
        }
    }

    fun backupToWebDav(includeSensitive: Boolean) {
        if (_ui.value.isBackupBusy) return
        val cfg = repository.settings.value.webDav
        if (cfg.url.isBlank()) {
            showToast("请先在上方填写 WebDAV 服务器地址与账号")
            return
        }
        _ui.update { it.copy(isBackupBusy = true) }
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                BackupManager.buildSnapshot(repository, BuildConfig.VERSION_NAME, includeSensitive)
            }
            val json = withContext(Dispatchers.Default) {
                BackupManager.encodeBackupJson(snapshot, includeSensitive)
            }
            val res = BackupManager.uploadBackupToWebDav(cfg, json)
            _ui.update { it.copy(isBackupBusy = false) }
            res.onSuccess { msg ->
                repository.setLastWebDavBackupMs(System.currentTimeMillis())
                showToast(msg)
            }.onFailure { err ->
                showToast(err.message ?: "WebDAV 备份失败")
            }
        }
    }

    fun fetchBackupFromWebDav() {
        if (_ui.value.isBackupBusy) return
        val cfg = repository.settings.value.webDav
        if (cfg.url.isBlank()) {
            showToast("请先在上方填写 WebDAV 服务器地址与账号")
            return
        }
        _ui.update { it.copy(isBackupBusy = true) }
        viewModelScope.launch {
            val rawRes = BackupManager.downloadBackupFromWebDav(cfg)
            val decoded = rawRes.mapCatching { text ->
                BackupManager.decodeBackupJson(text, repository.settings.value).getOrThrow()
            }
            _ui.update { it.copy(isBackupBusy = false) }
            decoded.onSuccess { payload ->
                _ui.update {
                    it.copy(
                        pendingBackupRestore = payload,
                        pendingBackupSourceLabel = "WebDAV 云端备份",
                    )
                }
            }.onFailure { err ->
                showToast(err.message ?: "拉取 WebDAV 备份失败")
            }
        }
    }

    fun confirmApplyBackupRestore(mode: RestoreMergeMode, restoreCookies: Boolean) {
        val payload = _ui.value.pendingBackupRestore ?: return
        if (_ui.value.isBackupBusy) return
        _ui.update { it.copy(pendingBackupRestore = null, pendingBackupSourceLabel = "", isBackupBusy = true) }
        viewModelScope.launch {
            val previousAccounts = repository.cookies.value
            try {
                withContext(Dispatchers.IO) {
                    BackupManager.applyRestore(repository, payload, mode, restoreCookies)
                }
                val currentAccounts = repository.cookies.value
                if (currentAccounts != previousAccounts) {
                    aggregator.updateCookies(currentAccounts)
                    _ui.update { it.copy(syncingListenSources = emptySet()) }
                    playerController.onAccountsChanged()
                }
                val action = if (mode == RestoreMergeMode.OVERWRITE) "已覆盖" else "已合并"
                showToast("${action}，本机现有喜欢 ${repository.favorites.value.size} 首 · 最近播放 ${repository.recentPlayed.value.size} 首 · 自建歌单 ${repository.collections.value.size} 个")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast("恢复未完成，请检查备份文件与本机数据")
            } finally {
                _ui.update { it.copy(isBackupBusy = false) }
            }
        }
    }

    fun dismissPendingBackupRestore() {
        _ui.update { it.copy(pendingBackupRestore = null, pendingBackupSourceLabel = "") }
    }

    fun exportDetailPlaylistToM3u8Uri(uri: Uri) {
        val detail = _ui.value.detailPage ?: return
        if (detail.songs.isEmpty()) return
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val content = BackupManager.exportPlaylistToM3u8(detail.title, detail.songs)
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("无法写入 M3U8 文件")
                    detail.songs.size
                }
            }
            res.onSuccess { count ->
                showToast("已导出「${detail.title}」（$count 首）为 M3U8 歌单")
            }.onFailure { err ->
                showToast("导出 M3U8 失败：${err.message ?: "写入出错"}")
            }
        }
    }

    fun importM3u8FromUri(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("无法读取 M3U8 文件")
                    val (name, songs) = BackupManager.parseM3u8(text)
                    require(songs.isNotEmpty()) { "M3U8 文件中未解析到任何歌曲条目" }
                    repository.createCollection(name, "导入自 M3U8 歌单", songs)
                }
            }
            res.onSuccess { col ->
                showToast("已导入歌单「${col.name}」（共 ${col.trackCount} 首）")
            }.onFailure { err ->
                showToast("导入 M3U8 失败：${err.message ?: "格式错误"}")
            }
        }
    }

    fun openSongDetails(song: Song) {
        _ui.update { it.copy(songDetails = song) }
    }

    fun closeSongDetails() {
        _ui.update { it.copy(songDetails = null) }
    }

    fun openSongShare(song: Song) {
        _ui.update { it.copy(songDetails = null, songToShare = song) }
    }

    fun closeSongShare() {
        _ui.update { it.copy(songToShare = null) }
    }

    fun openSwitchSource(song: Song) {
        switchSourceJob?.cancel()
        _ui.update {
            it.copy(
                songDetails = null,
                songForSwitchSource = song,
                alternativeSources = emptyList(),
                isLoadingAlternatives = true,
            )
        }
        switchSourceJob = viewModelScope.launch {
            val alts = aggregator.findAlternativeSources(song)
            _ui.update {
                if (it.songForSwitchSource?.uniqueKey == song.uniqueKey) {
                    it.copy(alternativeSources = alts, isLoadingAlternatives = false)
                } else it
            }
        }
    }

    fun closeSwitchSource() {
        switchSourceJob?.cancel()
        _ui.update { it.copy(songForSwitchSource = null, alternativeSources = emptyList(), isLoadingAlternatives = false) }
    }

    // --- Accounts, WebView Login & QR Login ---
    private fun updateAccount(sourceId: String, cookie: String) {
        repository.setCookie(sourceId, cookie)
        aggregator.updateCookie(sourceId, cookie)
        _ui.update { it.copy(syncingListenSources = it.syncingListenSources - sourceId) }
        playerController.onAccountsChanged(sourceId)
    }

    fun saveCookie(sourceId: String, cookie: String) {
        updateAccount(sourceId, cookie)
        val src = MusicSource.fromId(sourceId)
        val label = src?.displayName ?: sourceId
        showToast(if (cookie.isBlank()) "已退出 $label 账号" else "$label 登录凭证已保存")
        if (_ui.value.discoverSubTab == DiscoverSubTab.USER_PLAYLISTS && _ui.value.discoverSource.id == sourceId) {
            loadDiscoverData(_ui.value.discoverSource, DiscoverSubTab.USER_PLAYLISTS)
        }
        if (cookie.isNotBlank() && src != null && src in ListeningStats.SYNCED_LISTEN_SOURCES) {
            syncSinglePlatformListenStat(src, silentToast = true)
        }
    }

    fun onWebLoginSuccess(sourceId: String, cookie: String) {
        if (cookie.isBlank()) return
        updateAccount(sourceId, cookie)
        val src = MusicSource.fromId(sourceId)
        if (src != null && src in ListeningStats.SYNCED_LISTEN_SOURCES) {
            syncSinglePlatformListenStat(src, silentToast = true)
        }
        showToast("${src?.displayName ?: sourceId} 网页登录成功！")
        if (_ui.value.discoverSubTab == DiscoverSubTab.USER_PLAYLISTS && _ui.value.discoverSource.id == sourceId) {
            loadDiscoverData(_ui.value.discoverSource, DiscoverSubTab.USER_PLAYLISTS)
        }
    }

    fun startQrLogin(source: MusicSource) {
        qrPollJob?.cancel()
        _ui.update { it.copy(qrLogin = QrLoginUiState(source = source, isLoading = true, message = "正在获取二维码...")) }
        viewModelScope.launch {
            val session = aggregator.createQrLogin(source.id)
            if (session == null) {
                _ui.update {
                    it.copy(qrLogin = QrLoginUiState(source = source, isLoading = false, status = QRLoginStatus.FAILED, message = "获取二维码失败，请稍后重试或手动粘贴 Cookie"))
                }
                return@launch
            }
            val bmp = withContext(Dispatchers.Default) {
                if (session.imageDataBase64.isNotBlank()) {
                    val bytes = CryptoUtils.base64Decode(session.imageDataBase64)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } else if (session.qrContentUrl.isNotBlank()) {
                    generateQrBitmap(session.qrContentUrl, 520)
                } else null
            }
            _ui.update {
                it.copy(
                    qrLogin = QrLoginUiState(
                        source = source,
                        session = session,
                        bitmap = bmp,
                        status = QRLoginStatus.WAITING,
                        message = "请使用 ${source.displayName} App 扫描二维码",
                        isLoading = false,
                    )
                )
            }
            startQrPolling(source, session.key)
        }
    }

    private fun startQrPolling(source: MusicSource, key: String) {
        qrPollJob?.cancel()
        qrPollJob = viewModelScope.launch {
            while (isActive) {
                delay(2200L)
                val res = aggregator.checkQrLogin(source.id, key) ?: continue
                _ui.update { st ->
                    st.qrLogin?.let { qr ->
                        st.copy(qrLogin = qr.copy(status = res.status, message = res.message.ifBlank { res.status.label }))
                    } ?: st
                }
                when (res.status) {
                    QRLoginStatus.SUCCESS -> {
                        if (res.cookie.isNotBlank()) {
                            saveCookie(source.id, res.cookie)
                        }
                        showToast("${source.displayName} 扫码登录成功！")
                        delay(800L)
                        closeQrLogin()
                        break
                    }
                    QRLoginStatus.EXPIRED, QRLoginStatus.FAILED -> break
                    else -> Unit
                }
            }
        }
    }

    fun closeQrLogin() {
        qrPollJob?.cancel()
        qrPollJob = null
        _ui.update { it.copy(qrLogin = null) }
    }

    fun testWebDav() {
        val cfg = repository.settings.value.webDav
        viewModelScope.launch {
            val res = downloadManager.testWebDav(cfg)
            showToast(res.getOrElse { "WebDAV 测试失败: ${it.message}" })
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        repository.updateSettings(transform)
    }

    // --- Desktop Floating Lyrics (桌面悬浮歌词) ---

    fun setDesktopLyricsEnabled(enabled: Boolean) {
        if (enabled) {
            // The window is added asynchronously; a failed attach is reported through the state.
            DesktopLyricsService.setEnabled(app, enabled = true, showControls = true)
            val attached = DesktopLyricsService.overlayState.value == LyricsOverlayState.ATTACHED
            showToast(
                if (attached) "桌面歌词已开启，切出软件后自动显示"
                else "正在准备桌面歌词，切出软件后自动显示",
            )
        } else {
            DesktopLyricsService.setEnabled(app, enabled = false)
            showToast("已关闭桌面歌词")
        }
    }

    fun onLaunchSplashFinished() {
        if (launchAutoPlayAttempted) return
        launchAutoPlayAttempted = true
        if (!repository.settings.value.autoPlayOnLaunch) return
        if (playerController.startPlaybackIfIdle()) return

        launchAutoPlayJob?.cancel()
        launchAutoPlayJob = viewModelScope.launch {
            if (tryPlayImmediateFallback()) return@launch
            // Fresh install with empty history: wait briefly for local scan or initial discover toplists.
            val deadlineMs = System.currentTimeMillis() + 3_500L
            while (isActive && System.currentTimeMillis() < deadlineMs) {
                if (hasPlaybackStartedOrRequested()) return@launch
                if (tryPlayImmediateFallback()) return@launch
                val firstTopList = _ui.value.topLists.firstOrNull()
                if (firstTopList != null) {
                    val songs = runCatching {
                        withContext(Dispatchers.IO) {
                            aggregator.getTopListSongs(firstTopList.source, firstTopList.id)
                        }
                    }.getOrDefault(emptyList())
                    if (songs.isNotEmpty() && !hasPlaybackStartedOrRequested()) {
                        playerController.playSong(songs.first(), songs)
                    }
                    return@launch
                }
                delay(200L)
            }
        }
    }

    private fun hasPlaybackStartedOrRequested(): Boolean {
        val st = playerController.state.value
        return st.currentSong != null || st.isPlaying || st.playRequested || st.isResolving
    }

    private fun tryPlayImmediateFallback(): Boolean {
        if (hasPlaybackStartedOrRequested()) return true
        val candidates = listOf(
            repository.recentPlayed.value,
            repository.favorites.value,
            _ui.value.localSongs,
        ).firstOrNull { it.isNotEmpty() } ?: return false
        playerController.playSong(candidates.first(), candidates)
        return true
    }

    private var externalPlaybackSource: MusicSource? = null

    fun pauseForExternalPlayback(sourceId: String) {
        playerController.pauseForExternalPlayback()
        externalPlaybackSource = MusicSource.fromId(sourceId)?.takeIf {
            it in ListeningStats.SYNCED_LISTEN_SOURCES && !repository.cookies.value[it.id].isNullOrBlank()
        }
    }

    fun onAppResumed() {
        val returningFrom = externalPlaybackSource
        externalPlaybackSource = null
        if (returningFrom != null && !repository.cookies.value[returningFrom.id].isNullOrBlank()) {
            syncSinglePlatformListenStat(returningFrom, silentToast = true)
        }
        val overlayAllowed = Settings.canDrawOverlays(app)
        val notificationsAllowed = NotificationManagerCompat.from(app).areNotificationsEnabled()
        val ignoringBattery = app.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(app.packageName) == true
        val activeIcon = AppAppearanceManager.activeLauncherIcon(app)
        _ui.update {
            it.copy(
                overlayAllowed = overlayAllowed,
                notificationsAllowed = notificationsAllowed,
                ignoringBatteryOptimizations = ignoringBattery,
                activeLauncherIcon = activeIcon,
            )
        }
        playerController.ensureConnectedIfNeeded()
        if (overlayAllowed) {
            DesktopLyricsService.restoreIfRequested(app, retryFailed = true)
        } else if (repository.settings.value.desktopLyricsEnabled) {
            DesktopLyricsService.setEnabled(app, enabled = false)
        }
        val upd = _ui.value.updateState
        if (upd.awaitingInstallPermission && upd.downloadedApkPath.isNotBlank() && AppUpdater.canRequestPackageInstalls(app)) {
            _ui.update { it.copy(updateState = it.updateState.copy(awaitingInstallPermission = false)) }
            installDownloadedUpdate()
        }
    }

    // --- App Name, Icon & Launch Splash Customization ---

    fun setCustomAppName(rawName: String): String {
        val normalized = AppAppearanceManager.normalizeAppDisplayName(rawName)
        repository.updateSettings { it.copy(customAppName = normalized) }
        val effective = AppAppearanceManager.resolveEffectiveAppName(normalized)
        showToast(
            if (normalized.isEmpty()) {
                "已恢复默认名称「${AppSettings.DEFAULT_APP_NAME}」"
            } else {
                "已将软件内与多任务卡片名称改为「$effective」"
            }
        )
        return effective
    }

    fun resetCustomAppName() {
        repository.updateSettings { it.copy(customAppName = "") }
        showToast("已恢复默认名称「${AppSettings.DEFAULT_APP_NAME}」")
    }

    fun createCustomDesktopShortcut(rawName: String) {
        val normalized = AppAppearanceManager.normalizeAppDisplayName(rawName)
        if (repository.settings.value.customAppName != normalized) {
            repository.updateSettings { it.copy(customAppName = normalized) }
        }
        val effective = AppAppearanceManager.resolveEffectiveAppName(normalized)
        val iconPreset = repository.settings.value.appIconPreset
        when (AppAppearanceManager.pinCustomLauncherShortcut(app, effective, iconPreset)) {
            PinShortcutResult.REQUESTED -> showToast(
                "已请求在桌面生成「$effective」图标（若桌面未自动出现，请在系统应用权限中允许「创建桌面快捷方式」）"
            )
            PinShortcutResult.NOT_SUPPORTED -> showToast(
                "当前系统桌面未开放快捷方式创建，请先在系统应用权限中开启「创建桌面快捷方式」"
            )
            PinShortcutResult.FAILED -> showToast("生成桌面图标失败，请稍后重试")
        }
    }

    fun selectAppearanceBundle(preset: AppIconPreset) {
        val splashMode = when (preset) {
            AppIconPreset.WAVE -> SplashCoverMode.WAVE
            AppIconPreset.GIRL -> SplashCoverMode.GIRL
            AppIconPreset.BOY -> SplashCoverMode.BOY
            AppIconPreset.CLASSIC -> repository.settings.value.splashCoverMode
        }
        val iconChanged = _ui.value.activeLauncherIcon != preset
        repository.updateSettings {
            it.copy(appIconPreset = preset, splashCoverMode = splashMode)
        }
        showToast(
            if (iconChanged) {
                "已切换为「${preset.label}」套系，返回桌面后图标自动生效"
            } else {
                "已切换为「${preset.label}」启动封面与图标"
            }
        )
    }

    fun selectAppIcon(preset: AppIconPreset) {
        val iconChanged = _ui.value.activeLauncherIcon != preset
        repository.updateSettings { it.copy(appIconPreset = preset) }
        showToast(
            if (iconChanged) {
                "已选择「${preset.label}」桌面图标，返回桌面后自动切换"
            } else {
                "桌面图标已保持「${preset.label}」"
            }
        )
    }

    fun selectSplashCover(mode: SplashCoverMode) {
        if (mode == SplashCoverMode.CUSTOM) {
            val effective = AppAppearanceManager.resolveEffectiveSplashMode(
                SplashCoverMode.CUSTOM,
                repository.settings.value.customSplashPath,
            )
            if (effective != SplashCoverMode.CUSTOM) {
                showToast("请先从相册选择一张启动封面图片或动图")
                return
            }
        }
        repository.updateSettings { it.copy(splashCoverMode = mode) }
        showToast("启动封面已切换为「${mode.label}」")
    }

    fun importCustomSplash(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                AppAppearanceManager.importCustomSplash(app, uri)
            }
            result.onSuccess { path ->
                repository.updateSettings {
                    it.copy(
                        splashCoverMode = SplashCoverMode.CUSTOM,
                        customSplashPath = path,
                    )
                }
                showToast("已设置自定义启动封面，可点击「预览开屏」查看效果")
            }.onFailure { err ->
                showToast(err.message ?: "导入启动封面失败")
            }
        }
    }

    fun clearCustomSplash() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AppAppearanceManager.clearCustomSplash(app)
            }
            val fallback = when (repository.settings.value.appIconPreset) {
                AppIconPreset.WAVE, AppIconPreset.CLASSIC -> SplashCoverMode.WAVE
                AppIconPreset.GIRL -> SplashCoverMode.GIRL
                AppIconPreset.BOY -> SplashCoverMode.BOY
            }
            repository.updateSettings {
                it.copy(
                    customSplashPath = "",
                    splashCoverMode = if (it.splashCoverMode == SplashCoverMode.CUSTOM) fallback else it.splashCoverMode,
                )
            }
            showToast("已清除自定义启动封面")
        }
    }

    // --- Listening Duration Sync & Calibration (本机听歌时长 + 四平台累加) ---

    fun syncAllFourPlatformListenStats() {
        val allIds = ListeningStats.SYNCED_LISTEN_SOURCES.map { it.id }.toSet()
        if (_ui.value.syncingListenSources.any { it in allIds }) return
        val versions = ListeningStats.SYNCED_LISTEN_SOURCES.associateWith(aggregator::accountVersionFor)
        fun currentIds() = versions.filter { (source, version) -> aggregator.accountVersionFor(source) == version }
            .keys.map { it.id }.toSet()
        _ui.update { it.copy(syncingListenSources = it.syncingListenSources + allIds) }
        viewModelScope.launch {
            try {
                val responses = aggregator.syncAllFourPlatformListenStats()
                val validIds = currentIds()
                val results = responses.filter { it.sourceId in validIds }
                if (results.isEmpty()) return@launch
                results.forEach { repository.updatePlatformListenStat(it) }
                val syncedCount = results.count { it.status == PlatformListenSyncStatus.SYNCED }
                val needLoginCount = results.count { it.status == PlatformListenSyncStatus.NEED_LOGIN }
                val manualCount = results.count {
                    it.status == PlatformListenSyncStatus.PARTIAL || it.status == PlatformListenSyncStatus.UNSUPPORTED
                }
                val summary = buildString {
                    append("已读取 $syncedCount 个平台的累计时长")
                    if (manualCount > 0) append("，可手动校准 $manualCount 个")
                    if (needLoginCount > 0) append("，未登录 $needLoginCount 个")
                }
                showToast(summary)
            } finally {
                _ui.update { it.copy(syncingListenSources = it.syncingListenSources - currentIds()) }
            }
        }
    }

    fun syncSinglePlatformListenStat(source: MusicSource, silentToast: Boolean = false) {
        if (source.id in _ui.value.syncingListenSources) return
        val version = aggregator.accountVersionFor(source)
        _ui.update { it.copy(syncingListenSources = it.syncingListenSources + source.id) }
        viewModelScope.launch {
            try {
                val stat = aggregator.syncPlatformListenStat(source)
                if (version != aggregator.accountVersionFor(source) || stat.sourceId != source.id) return@launch
                repository.updatePlatformListenStat(stat)
                if (!silentToast) {
                    val toast = when (stat.status) {
                        PlatformListenSyncStatus.SYNCED -> "${source.shortName} 官方累计 ${formatListenDuration(stat.syncedSeconds)}"
                        else -> "${source.shortName}：${stat.message.ifBlank { stat.status.label }}"
                    }
                    showToast(toast)
                }
            } finally {
                if (version == aggregator.accountVersionFor(source)) {
                    _ui.update { it.copy(syncingListenSources = it.syncingListenSources - source.id) }
                }
            }
        }
    }

    fun setManualPlatformListenDuration(source: MusicSource, hours: Long, minutes: Long) {
        val totalSeconds = (hours.coerceAtLeast(0L) * 3600L) + (minutes.coerceAtLeast(0L) * 60L)
        repository.setManualPlatformListenSeconds(source.id, totalSeconds)
        showToast("已设置 ${source.shortName} 听歌时长：${formatListenDuration(totalSeconds)}")
    }

    fun clearManualPlatformListenDuration(source: MusicSource) {
        repository.setManualPlatformListenSeconds(source.id, -1L)
        showToast("已清除 ${source.shortName} 手动校准，恢复使用云端同步值")
    }

    fun setPlatformListenIncluded(source: MusicSource, included: Boolean) {
        repository.setPlatformIncludedInTotal(source.id, included)
    }

    fun setLocalListenIncluded(included: Boolean) {
        repository.setLocalIncludedInTotal(included)
    }

    fun resetLocalListenStats() {
        repository.resetLocalListenStats()
        showToast("已清空 Go Music 本机听歌时长记录")
    }

    fun downloadSong(song: Song) = requestDownload(listOf(song), DownloadOrigin.SINGLE)

    fun downloadAllSongs(songs: List<Song>) = requestDownload(songs, DownloadOrigin.PLAYLIST)

    private fun requestDownload(songs: List<Song>, origin: DownloadOrigin) {
        val request = PendingDownload(songs, repository.settings.value.defaultQuality, origin)
        if (request.songs.isEmpty()) {
            showToast(if (origin == DownloadOrigin.PLAYLIST) "当前歌单全是本地歌曲" else "所选曲目中没有可下载的在线歌曲")
            return
        }
        if (canDownload(request)) _ui.update { it.copy(pendingDownload = request) }
    }

    private fun canDownload(request: PendingDownload): Boolean {
        if (!NetworkQualityPolicy.shouldBlockDownloadForContext(app, repository.settings.value)) return true
        val action = if (request.origin == DownloadOrigin.SINGLE) "下载" else "再批量下载"
        showToast("已开启「仅 Wi-Fi 下载」，当前为移动网络，请连接 Wi-Fi 后$action")
        return false
    }

    fun finishDownloadSelection(request: PendingDownload, choice: AudioQuality?) {
        // The network may have changed while the dialog was open.
        val quality = choice?.takeIf { canDownload(request) }
        _ui.finishDownloadSelection(
            request, quality,
            enqueue = { song, selected ->
                downloadManager.enqueue(song, selected)
                showToast("已加入下载队列：${song.name}")
            },
            enqueueBatch = { songs, selected ->
                downloadManager.enqueueBatch(songs, selected)
                showToast("已将 ${songs.size} 首歌曲加入下载队列")
            },
        )
    }

    // --- GitHub Release Auto-Update & Diagnostic Log Delegation ---

    fun openUpdateDialog() = updateAndDiag.openUpdateDialog()
    fun dismissUpdateDialog() = updateAndDiag.dismissUpdateDialog()
    fun checkForUpdates(userInitiated: Boolean) = updateAndDiag.checkForUpdates(userInitiated)
    fun startUpdateDownload() = updateAndDiag.startUpdateDownload()
    fun cancelUpdateDownload() = updateAndDiag.cancelUpdateDownload()
    fun installDownloadedUpdate() = updateAndDiag.installDownloadedUpdate()
    fun ignoreLatestUpdateVersion() = updateAndDiag.ignoreLatestUpdateVersion()
    fun openReleasePage() = updateAndDiag.openReleasePage()

    fun refreshDiagnosticSummary() = updateAndDiag.refreshDiagnosticSummary()
    fun openDiagnosticViewer() = updateAndDiag.openDiagnosticViewer()
    fun dismissDiagnosticViewer() = updateAndDiag.dismissDiagnosticViewer()
    fun shareDiagnosticReport() = updateAndDiag.shareDiagnosticReport()
    fun clearDiagnosticLogs() = updateAndDiag.clearDiagnosticLogs()

    private fun generateQrBitmap(content: String, size: Int): Bitmap? = runCatching {
        val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val rowOffset = y * size
            for (x in 0 until size) {
                pixels[rowOffset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, size, 0, 0, size, size)
        }
    }.getOrNull()

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val savedStateHandle = createSavedStateHandle()
                AppViewModel(
                    savedStateHandle = savedStateHandle,
                    container = GoMusicApp.instance.container,
                )
            }
        }
    }
}
