package com.gomusicdl.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.ParsedLinkResult
import com.gomusicdl.android.player.AudioCacheManager
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.LyricsOverlayState
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DetailListKind
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.model.TopList
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val description: String = "",
    val songs: List<Song> = emptyList(),
    val originalSongs: List<Song> = songs,
    val isLoading: Boolean = false,
    val localCollectionId: Long? = null,
    val listKind: DetailListKind = DetailListKind.ONLINE,
    val sortOrder: PlaylistSortOrder = PlaylistSortOrder.DEFAULT,
    val isReordering: Boolean = false,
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

data class MainUiState(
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
    val discoverMessage: String = "",

    // Detail overlay
    val detailPage: DetailPageState? = null,

    // Local music & Cache
    val localSongs: List<Song> = emptyList(),
    val isScanningLocal: Boolean = false,
    val audioCacheBytes: Long = 0L,

    // Modals
    val showNowPlaying: Boolean = false,
    val showQueueSheet: Boolean = false,
    val songForCollectionDialog: Song? = null,
    val songForSwitchSource: Song? = null,
    val alternativeSources: List<Song> = emptyList(),
    val isLoadingAlternatives: Boolean = false,
    val qrLogin: QrLoginUiState? = null,
    val overlayAllowed: Boolean = false,
    val notificationsAllowed: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
    val activeLauncherIcon: AppIconPreset = AppIconPreset.GIRL,
    val toastMessage: String = "",
)

class AppViewModel : ViewModel() {

    private val app = GoMusicApp.instance
    val repository = app.repository
    val aggregator = app.aggregator
    val downloadManager = app.downloadManager
    val playerController = app.playerController

    private val _ui = MutableStateFlow(MainUiState())
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    private var qrPollJob: Job? = null

    init {
        loadDiscoverData(MusicSource.NETEASE, DiscoverSubTab.TOPLISTS)
        scanLocalMusic()
        refreshCacheSize()
    }

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = AudioCacheManager.getCacheSizeBytes(app)
            _ui.update { it.copy(audioCacheBytes = bytes) }
        }
    }

    fun clearAudioCache() {
        viewModelScope.launch(Dispatchers.IO) {
            AudioCacheManager.clearAllCache(app)
            val bytes = AudioCacheManager.getCacheSizeBytes(app)
            _ui.update { it.copy(audioCacheBytes = bytes) }
            showToast("已清理试听磁盘缓存")
        }
    }

    fun showToast(msg: String) {
        _ui.update { it.copy(toastMessage = msg) }
    }

    fun clearToast() {
        _ui.update { it.copy(toastMessage = "") }
    }

    fun updateQuery(q: String) {
        _ui.update { it.copy(query = q) }
    }

    fun setSearchTab(tab: SearchTab) {
        _ui.update { it.copy(searchTab = tab) }
        if (_ui.value.query.isNotBlank() && !aggregator.looksLikeLink(_ui.value.query)) {
            performSearch(_ui.value.query)
        }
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
        _ui.update {
            it.copy(
                query = text,
                isSearching = true,
                isLoadingMoreSearch = false,
                searchPage = 1,
                canLoadMoreSearch = false,
                searchMessage = "",
                batchMode = false,
                selectedSongKeys = emptySet(),
            )
        }

        viewModelScope.launch {
            if (aggregator.looksLikeLink(text)) {
                val parsed = aggregator.parseLink(text)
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
                    val songs = aggregator.searchSongs(text, sources, settings, page = 1).distinctBy { it.uniqueKey }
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
                            searchMessage = if (lists.isEmpty()) "未找到相关歌单" else "找到 ${lists.size} 个歌单",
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
                            searchMessage = if (albums.isEmpty()) "未找到相关专辑" else "找到 ${albums.size} 张专辑",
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
        val selected = _ui.value.songResults.filter { it.uniqueKey in _ui.value.selectedSongKeys }
        if (selected.isEmpty()) return
        downloadManager.enqueueBatch(selected)
        _ui.update { it.copy(batchMode = false, selectedSongKeys = emptySet()) }
        showToast("已将 ${selected.size} 首歌曲加入下载队列")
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
        _ui.update {
            it.copy(
                discoverSource = source,
                discoverSubTab = subTab,
                isDiscoverLoading = true,
                discoverMessage = "",
            )
        }
        viewModelScope.launch {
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
                    if (!hasCookie) {
                        _ui.update {
                            it.copy(
                                isDiscoverLoading = false,
                                userPlaylists = emptyList(),
                                discoverMessage = "请先在「设置 -> 多平台账号登录」登录 ${source.displayName} 账号",
                            )
                        }
                        return@launch
                    }
                    val pls = aggregator.getUserPlaylists(source.id)
                    _ui.update {
                        it.copy(
                            isDiscoverLoading = false,
                            userPlaylists = pls,
                            discoverMessage = if (pls.isEmpty()) "未获取到个人歌单，请检查 Cookie 是否有效" else "",
                        )
                    }
                }
            }
        }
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
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = topList.name,
                    subtitle = "${MusicSource.fromId(topList.source)?.displayName ?: topList.source} · ${topList.updateFrequency.ifBlank { "排行榜" }}",
                    cover = topList.cover,
                    source = topList.source,
                    description = topList.description,
                    isLoading = true,
                    listKind = DetailListKind.ONLINE,
                )
            )
        }
        viewModelScope.launch {
            val songs = aggregator.getTopListSongs(topList.source, topList.id)
            _ui.update { st ->
                st.detailPage?.let { d ->
                    st.copy(
                        detailPage = d.copy(
                            songs = songs,
                            originalSongs = songs,
                            isLoading = false,
                            subtitle = "${d.subtitle} · ${songs.size} 首",
                        )
                    )
                } ?: st
            }
        }
    }

    fun openPlaylistOrAlbum(playlist: Playlist) {
        _ui.update {
            it.copy(
                detailPage = DetailPageState(
                    title = playlist.name,
                    subtitle = playlist.creator.ifBlank { MusicSource.fromId(playlist.source)?.displayName.orEmpty() },
                    cover = playlist.cover,
                    source = playlist.source,
                    description = playlist.description,
                    isLoading = true,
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
            _ui.update { st ->
                val cur = st.detailPage ?: return@update st
                if (pair != null) {
                    st.copy(
                        detailPage = cur.copy(
                            title = pair.first.name.ifBlank { cur.title },
                            cover = pair.first.cover.ifBlank { cur.cover },
                            description = pair.first.description.ifBlank { cur.description },
                            subtitle = "${pair.first.creator.ifBlank { cur.subtitle }} · 共 ${pair.second.size} 首",
                            songs = pair.second,
                            originalSongs = pair.second,
                            isLoading = false,
                        )
                    )
                } else {
                    st.copy(detailPage = cur.copy(isLoading = false))
                }
            }
        }
    }

    fun openLocalCollection(col: LocalCollection) {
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

    // --- Local Music ---
    fun scanLocalMusic() {
        _ui.update { it.copy(isScanningLocal = true) }
        viewModelScope.launch {
            val scanned = LocalMusicScanner.scanDeviceAudio(app)
            _ui.update { it.copy(localSongs = scanned, isScanningLocal = false) }
        }
    }

    // --- Player & Dialogs ---
    fun setShowNowPlaying(show: Boolean) {
        _ui.update { it.copy(showNowPlaying = show) }
    }

    fun setShowQueueSheet(show: Boolean) {
        _ui.update { it.copy(showQueueSheet = show) }
    }

    fun openAddToCollection(song: Song) {
        _ui.update { it.copy(songForCollectionDialog = song) }
    }

    fun closeAddToCollection() {
        _ui.update { it.copy(songForCollectionDialog = null) }
    }

    fun openSwitchSource(song: Song) {
        _ui.update {
            it.copy(
                songForSwitchSource = song,
                alternativeSources = emptyList(),
                isLoadingAlternatives = true,
            )
        }
        viewModelScope.launch {
            val alts = aggregator.findAlternativeSources(song)
            _ui.update { it.copy(alternativeSources = alts, isLoadingAlternatives = false) }
        }
    }

    fun closeSwitchSource() {
        _ui.update { it.copy(songForSwitchSource = null, alternativeSources = emptyList()) }
    }

    // --- Accounts, WebView Login & QR Login ---
    fun saveCookie(sourceId: String, cookie: String) {
        repository.setCookie(sourceId, cookie)
        aggregator.updateCookie(sourceId, cookie)
        val src = MusicSource.fromId(sourceId)
        val label = src?.displayName ?: sourceId
        showToast(if (cookie.isBlank()) "已退出 $label 账号" else "$label 登录凭证已保存")
        if (_ui.value.discoverSubTab == DiscoverSubTab.USER_PLAYLISTS && _ui.value.discoverSource.id == sourceId) {
            loadDiscoverData(_ui.value.discoverSource, DiscoverSubTab.USER_PLAYLISTS)
        }
    }

    fun onWebLoginSuccess(sourceId: String, cookie: String) {
        if (cookie.isBlank()) return
        repository.setCookie(sourceId, cookie)
        aggregator.updateCookie(sourceId, cookie)
        val src = MusicSource.fromId(sourceId)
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
                if (attached) "桌面歌词已开启"
                else "正在显示桌面歌词，若未出现可在设置中重试",
            )
        } else {
            DesktopLyricsService.setEnabled(app, enabled = false)
            showToast("已关闭桌面歌词")
        }
    }

    fun onAppResumed() {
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
    }

    // --- App Icon & Launch Splash Customization ---

    fun selectAppearanceBundle(preset: AppIconPreset) {
        val splashMode = when (preset) {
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
                AppIconPreset.GIRL, AppIconPreset.CLASSIC -> SplashCoverMode.GIRL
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

    fun downloadSong(song: Song, quality: AudioQuality = repository.settings.value.defaultQuality) {
        downloadManager.enqueue(song, quality)
        showToast("已加入下载队列：${song.name}")
    }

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
}
