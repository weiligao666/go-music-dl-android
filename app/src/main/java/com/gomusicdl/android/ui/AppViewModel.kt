package com.gomusicdl.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.ParsedLinkResult
import com.gomusicdl.android.player.AudioCacheManager
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.Song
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
    val isLoading: Boolean = false,
    val localCollectionId: Long? = null,
)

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
                                discoverMessage = "请先在「设置 -> 账号中心」扫码或粘贴 ${source.displayName} Cookie",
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
                )
            )
        }
        viewModelScope.launch {
            val songs = aggregator.getTopListSongs(topList.source, topList.id)
            _ui.update { st ->
                st.detailPage?.let { d ->
                    st.copy(detailPage = d.copy(songs = songs, isLoading = false, subtitle = "${d.subtitle} · ${songs.size} 首"))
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
                    localCollectionId = col.id,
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
                )
            )
        }
    }

    fun closeDetailPage() {
        _ui.update { it.copy(detailPage = null) }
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

    // --- Accounts & QR Login ---
    fun saveCookie(sourceId: String, cookie: String) {
        repository.setCookie(sourceId, cookie)
        aggregator.updateCookie(sourceId, cookie)
        showToast(if (cookie.isBlank()) "已清除 Cookie" else "Cookie 已保存")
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
        val changed = DesktopLyricsService.setEnabled(app, enabled, showControls = enabled)
        showToast(when {
            !changed -> "桌面歌词未能启动，请检查悬浮窗权限"
            enabled -> "已开启桌面歌词，通知栏媒体卡片上的「词」可锁定或解锁"
            else -> "已关闭桌面歌词"
        })
    }

    fun onAppResumed() {
        val overlayAllowed = Settings.canDrawOverlays(app)
        val notificationsAllowed = NotificationManagerCompat.from(app).areNotificationsEnabled()
        _ui.update { it.copy(overlayAllowed = overlayAllowed, notificationsAllowed = notificationsAllowed) }
        if (!overlayAllowed && repository.settings.value.desktopLyricsEnabled) {
            DesktopLyricsService.setEnabled(app, enabled = false)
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
