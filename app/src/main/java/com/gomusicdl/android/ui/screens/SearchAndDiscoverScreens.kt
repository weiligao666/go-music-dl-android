package com.gomusicdl.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.DetailListKind
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.DetailPageState
import com.gomusicdl.android.ui.DiscoverSubTab
import com.gomusicdl.android.ui.MainUiState
import com.gomusicdl.android.ui.SearchTab
import com.gomusicdl.android.ui.components.BrowseChoiceChip
import com.gomusicdl.android.ui.components.BrowseTabs
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.DiscoverHero
import com.gomusicdl.android.ui.components.MusicBrowseEmpty
import com.gomusicdl.android.ui.components.PlaylistRowCard
import com.gomusicdl.android.ui.components.SongRow
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(
    ui: MainUiState,
    settings: AppSettings,
    playback: PlaybackUiState,
    searchHistory: List<String>,
    favorites: List<Song>,
    vm: AppViewModel,
) {
    val favKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }
    val colors = MaterialTheme.colorScheme

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "跨平台搜索",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp).semantics { heading() },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = ui.query,
                onValueChange = vm::updateQuery,
                label = { Text("关键词或分享链接") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (ui.query.isNotEmpty()) {
                        IconButton(onClick = { vm.updateQuery("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除搜索内容")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.performSearch() }),
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerLowest,
                    unfocusedContainerColor = colors.surfaceContainerLow,
                    focusedLeadingIconColor = colors.primary,
                    unfocusedLeadingIconColor = colors.primary,
                ),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { vm.performSearch() },
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("搜索")
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(MusicSource.onlineSources, key = { it.id }) { src ->
                BrowseChoiceChip(
                    label = src.shortName,
                    selected = src.id in settings.selectedSearchSources,
                    onClick = { vm.toggleSearchSource(src.id) },
                )
            }
        }

        BrowseTabs(
            options = SearchTab.entries,
            selected = ui.searchTab,
            label = { it.label },
            onSelect = vm::setSearchTab,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )

        if (ui.searchTab == SearchTab.SONG && ui.songResults.isNotEmpty()) {
            TextButton(
                onClick = vm::toggleBatchMode,
                modifier = Modifier.align(Alignment.End).padding(end = 16.dp),
            ) {
                Icon(Icons.Default.CheckBox, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (ui.batchMode) "完成" else "批量下载")
            }
        }

        if (ui.batchMode) {
            Surface(
                color = colors.secondaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = vm::selectAllSearchSongs, modifier = Modifier.weight(1f)) {
                        Text(if (ui.selectedSongKeys.size == ui.songResults.size) "取消全选" else "全选 (${ui.songResults.size})")
                    }
                    Button(
                        onClick = vm::downloadSelectedSearchSongs,
                        enabled = ui.selectedSongKeys.isNotEmpty(),
                        modifier = Modifier.weight(1.45f),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("下载已选 (${ui.selectedSongKeys.size})")
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)

        if (ui.isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("正在检索多平台曲库…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            return
        }

        // Empty / History view before first search
        val hasResults = when (ui.searchTab) {
            SearchTab.SONG -> ui.songResults.isNotEmpty()
            SearchTab.PLAYLIST -> ui.playlistResults.isNotEmpty()
            SearchTab.ALBUM -> ui.albumResults.isNotEmpty()
        }
        if (!hasResults) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (ui.searchMessage.isNotEmpty()) {
                    Text(ui.searchMessage, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (searchHistory.isNotEmpty()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "搜索历史",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                            TextButton(onClick = { vm.repository.clearSearchHistory() }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("清空历史")
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(searchHistory) { hist ->
                                AssistChip(
                                    onClick = { vm.performSearch(hist) },
                                    label = { Text(hist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    shape = RoundedCornerShape(50),
                                )
                            }
                        }
                    }
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = colors.secondaryContainer),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "一个入口，多个曲库",
                            color = colors.onSecondaryContainer,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = "选择上方平台，按歌曲、歌手或专辑名称搜索。最多可同时搜索 ${MusicSource.onlineSources.size} 个曲库。",
                            color = colors.onSecondaryContainer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "可粘贴网易云、QQ、酷狗、酷我、咪咕、B站或汽水的歌曲及歌单分享链接，也可从其他应用直接分享到 ${settings.effectiveAppName}。",
                            color = colors.onSecondaryContainer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            return
        }

        // Result list with automatic near-bottom infinite scroll pagination
        val searchListState = rememberLazyListState()
        val shouldLoadMoreSearch by remember(ui.canLoadMoreSearch, ui.isLoadingMoreSearch) {
            derivedStateOf {
                val info = searchListState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                ui.canLoadMoreSearch && !ui.isLoadingMoreSearch && info.totalItemsCount > 3 && lastVisible >= info.totalItemsCount - 3
            }
        }
        LaunchedEffect(shouldLoadMoreSearch) {
            if (shouldLoadMoreSearch) vm.loadMoreSearch()
        }

        LazyColumn(state = searchListState, modifier = Modifier.fillMaxSize()) {
            if (ui.searchMessage.isNotEmpty()) {
                item {
                    Text(
                        text = ui.searchMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
            when (ui.searchTab) {
                SearchTab.SONG -> {
                    items(ui.songResults, key = { it.uniqueKey }) { song ->
                        SongRow(
                            song = song,
                            isPlayingCurrent = playback.currentSong?.uniqueKey == song.uniqueKey,
                            isFavorite = song.uniqueKey in favKeys,
                            batchMode = ui.batchMode,
                            selected = song.uniqueKey in ui.selectedSongKeys,
                            onToggleSelect = { vm.toggleSongSelected(song) },
                            onClick = { vm.playerController.playSong(song, ui.songResults) },
                            onDownload = { vm.downloadSong(song) },
                            onPlayNext = { vm.playerController.addToQueueNext(song); vm.showToast("已添加到下一首") },
                            onToggleFavorite = {
                                val added = vm.repository.toggleFavorite(song)
                                vm.showToast(if (added) "已加入我喜欢" else "已取消喜欢")
                            },
                            onAddToCollection = { vm.openAddToCollection(song) },
                            onSwitchSource = { vm.openSwitchSource(song) },
                        )
                    }
                }
                SearchTab.PLAYLIST -> {
                    items(ui.playlistResults, key = { "${it.source}::${it.id}" }) { pl ->
                        PlaylistRowCard(playlist = pl, onClick = { vm.openPlaylistOrAlbum(pl) })
                    }
                }
                SearchTab.ALBUM -> {
                    items(ui.albumResults, key = { "${it.source}::${it.id}" }) { album ->
                        PlaylistRowCard(playlist = album, onClick = { vm.openPlaylistOrAlbum(album) })
                    }
                }
            }
            item {
                PaginationFooter(
                    isLoadingMore = ui.isLoadingMoreSearch,
                    canLoadMore = ui.canLoadMoreSearch,
                    onLoadMore = vm::loadMoreSearch,
                )
            }
        }
    }
}

private val DiscoverSources = listOf(
    MusicSource.NETEASE,
    MusicSource.QQ,
    MusicSource.KUGOU,
    MusicSource.KUWO,
    MusicSource.MIGU,
    MusicSource.APPLE,
)

@Composable
fun DiscoverScreen(
    ui: MainUiState,
    cookies: Map<String, String>,
    onWebLogin: (MusicSource) -> Unit,
    vm: AppViewModel,
    brandName: String = "Go Music",
) {
    val colors = MaterialTheme.colorScheme
    val source = ui.discoverSource
    val subTab = ui.discoverSubTab
    val isUserPlaylistsTab = subTab == DiscoverSubTab.USER_PLAYLISTS
    val hasSourceCookie = !cookies[source.id].isNullOrBlank()
    var showBindDialog by remember { mutableStateOf(false) }
    var bindInput by remember { mutableStateOf("") }

    if (showBindDialog) {
        val hintText = when (source) {
            MusicSource.KUWO -> "在酷我 App 把歌单设为公开，复制分享链接（或歌单 ID）粘到下方；支持酷我、酷狗、网易云、QQ 歌单链接。"
            MusicSource.KUGOU -> "在酷狗 App 复制歌单分享链接（t1.kugou.com / 含 global_collection_id）或歌单 ID 粘到下方，免登录即可绑定。"
            else -> "粘贴 ${source.displayName}（或酷狗/酷我/网易云/QQ）公开歌单分享链接或歌单 ID，将长期保留在「我的平台歌单」中。"
        }
        AlertDialog(
            onDismissRequest = { if (!ui.isBindingPlaylist) showBindDialog = false },
            title = { Text("绑定歌单分享链接") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(hintText, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    OutlinedTextField(
                        value = bindInput,
                        onValueChange = { bindInput = it },
                        label = { Text("歌单分享链接或歌单 ID") },
                        placeholder = { Text("粘贴分享文本或 https://...") },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !ui.isBindingPlaylist,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (ui.isBindingPlaylist) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("正在解析歌单信息…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !ui.isBindingPlaylist && bindInput.isNotBlank(),
                    onClick = {
                        vm.bindPlaylistFromLink(bindInput, source) { ok ->
                            if (ok) {
                                bindInput = ""
                                showBindDialog = false
                            }
                        }
                    },
                ) {
                    Text("绑定")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !ui.isBindingPlaylist,
                    onClick = { showBindDialog = false },
                ) {
                    Text("取消")
                }
            },
        )
    }

    val availableTabs = remember(source) {
        buildList {
            if (source.supportsTopList) add(DiscoverSubTab.TOPLISTS)
            if (source.supportsCategories) add(DiscoverSubTab.CATEGORIES)
            if (source.supportsUserPlaylists) add(DiscoverSubTab.USER_PLAYLISTS)
        }
    }
    val isCategoryTab = subTab == DiscoverSubTab.CATEGORIES
    val categories = remember(source, ui.categories) {
        ui.categories.filter { it.source == source.id }.take(30)
    }
    val playlists = if (isCategoryTab) ui.categoryPlaylists else ui.userPlaylists
    val hasContent = if (subTab == DiscoverSubTab.TOPLISTS) ui.topLists.isNotEmpty() else playlists.isNotEmpty()
    val browseSubtitle = when (subTab) {
        DiscoverSubTab.TOPLISTS -> "${source.displayName} · 看看最近都在听什么"
        DiscoverSubTab.CATEGORIES -> "${source.displayName} · 按风格探索歌单"
        DiscoverSubTab.USER_PLAYLISTS -> "${source.displayName} · 回到你的收藏"
    }
    val gridState = rememberLazyGridState()
    val autoLoadCategories = isCategoryTab && !ui.isDiscoverLoading && ui.canLoadMoreCategory &&
        !ui.isLoadingMoreCategory && ui.categoryPlaylists.size >= 3
    val shouldLoadMore by remember(gridState, autoLoadCategories) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
            autoLoadCategories && info.totalItemsCount > 3 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) vm.loadMoreCategoryPlaylists()
    }

    // The header and results share one scroll container, so all selectors and messages
    // remain reachable at large font sizes or in a short window.
    LazyVerticalGrid(
        columns = GridCells.Adaptive(132.dp),
        state = gridState,
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "discover-hero", span = { GridItemSpan(maxLineSpan) }) {
            DiscoverHero(subtitle = browseSubtitle, brandName = brandName)
        }
        item(key = "discover-sources", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(
                    text = "音乐平台",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DiscoverSources, key = { it.id }) { src ->
                        BrowseChoiceChip(
                            label = src.displayName,
                            selected = source == src,
                            onClick = { vm.selectDiscoverSource(src) },
                        )
                    }
                }
            }
        }
        if (availableTabs.isNotEmpty()) {
            item(key = "discover-tabs", span = { GridItemSpan(maxLineSpan) }) {
                BrowseTabs(
                    options = availableTabs,
                    selected = subTab,
                    label = { it.label },
                    onSelect = vm::selectDiscoverSubTab,
                )
            }
        }
        if (isUserPlaylistsTab) {
            item(key = "discover-user-actions-${source.id}", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = { showBindDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Default.AddLink, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("绑定歌单链接", fontSize = 13.sp)
                        }
                        if (source.supportsQrLogin && (source == MusicSource.KUGOU || !hasSourceCookie)) {
                            OutlinedButton(
                                onClick = { vm.startQrLogin(source) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("扫码登录", fontSize = 13.sp)
                            }
                        } else if (!hasSourceCookie) {
                            OutlinedButton(
                                onClick = { onWebLogin(source) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("去登录", fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { vm.loadDiscoverData(source, DiscoverSubTab.USER_PLAYLISTS) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新歌单")
                        }
                    }
                    if (hasContent && ui.discoverMessage.isNotBlank()) {
                        Surface(
                            color = colors.secondaryContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = ui.discoverMessage,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
        if (isCategoryTab && categories.isNotEmpty()) {
            item(key = "discover-categories-${source.id}", span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories, key = { "${it.source}_${it.id}_${it.name}" }) { category ->
                        BrowseChoiceChip(
                            label = category.name,
                            selected = ui.selectedCategoryId == category.id,
                            onClick = { vm.selectCategory(category.id) },
                        )
                    }
                }
            }
        }

        when {
            ui.isDiscoverLoading -> {
                item(key = "discover-loading", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                        Text("正在加载${subTab.label}…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
            !hasContent -> {
                item(key = "discover-empty", span = { GridItemSpan(maxLineSpan) }) {
                    val message = ui.discoverMessage.ifBlank {
                        if (isUserPlaylistsTab) "确认已在账号中心登录后再试，或点上方「绑定歌单链接」直接添加。"
                        else "可重新加载，也可看看其他音乐平台。"
                    }
                    MusicBrowseEmpty(
                        title = "暂无${subTab.label}",
                        message = message,
                        action = {
                            if (isUserPlaylistsTab) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (source.supportsQrLogin) {
                                        Button(onClick = { vm.startQrLogin(source) }) {
                                            Icon(Icons.Default.QrCode2, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("扫码登录${source.shortName}")
                                        }
                                    } else {
                                        Button(onClick = { onWebLogin(source) }) {
                                            Text("登录${source.shortName}账号")
                                        }
                                    }
                                    FilledTonalButton(onClick = { showBindDialog = true }) {
                                        Text("绑定歌单链接")
                                    }
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = {
                                        if (isCategoryTab && categories.any { it.id == ui.selectedCategoryId }) {
                                            vm.selectCategory(ui.selectedCategoryId)
                                        } else {
                                            vm.loadDiscoverData(source, subTab)
                                        }
                                    },
                                ) { Text("重新加载") }
                            }
                        },
                    )
                }
            }
            subTab == DiscoverSubTab.TOPLISTS -> {
                items(ui.topLists, key = { "chart:${it.source}::${it.id}" }) { chart ->
                    Card(
                        onClick = { vm.openTopList(chart) },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                    ) {
                        CoverArt(
                            url = chart.cover,
                            modifier = Modifier.fillMaxWidth().aspectRatio(1.18f),
                            cornerRadius = 0,
                        )
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = chart.name,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = chart.updateFrequency.ifBlank { chart.group.ifBlank { "热门榜单" } },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            else -> {
                items(
                    playlists,
                    key = { "playlist:${it.source}::${it.id}" },
                    span = { GridItemSpan(maxLineSpan) },
                ) { playlist ->
                    val isBound = isUserPlaylistsTab && playlist.extra["bound"] == "true"
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
                    ) {
                        PlaylistRowCard(
                            playlist = playlist,
                            onClick = { vm.openPlaylistOrAlbum(playlist) },
                            badgeText = if (isBound) "已绑定" else "",
                            onRemove = if (isBound) ({ vm.removeBoundPlaylist(playlist) }) else null,
                        )
                    }
                }
                if (isCategoryTab) {
                    item(key = "discover-pagination", span = { GridItemSpan(maxLineSpan) }) {
                        PaginationFooter(
                            isLoadingMore = ui.isLoadingMoreCategory,
                            canLoadMore = ui.canLoadMoreCategory,
                            onLoadMore = vm::loadMoreCategoryPlaylists,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailPageOverlay(
    detail: DetailPageState,
    playback: PlaybackUiState,
    favorites: List<Song>,
    onExportM3u8: () -> Unit,
    vm: AppViewModel,
) {
    val favKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }
    val filteredSongs = remember(detail.songs, detail.searchQuery, detail.isReordering) {
        if (detail.isReordering || detail.searchQuery.isBlank()) detail.songs
        else PlaylistSorter.filterSongs(detail.songs, detail.searchQuery)
    }
    val rowKeys = remember(filteredSongs) { PlaylistSorter.stableRowKeys(filteredSongs) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember(detail.localCollectionId, detail.title) { mutableStateOf(detail.title) }
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var draggedIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val latestKeys by rememberUpdatedState(rowKeys)
    val latestSongCount by rememberUpdatedState(filteredSongs.size)

    val currentPlayingKey = playback.currentSong?.uniqueKey
    val currentIndexInVisible = remember(filteredSongs, currentPlayingKey) {
        if (currentPlayingKey == null) -1
        else filteredSongs.indexOfFirst { it.uniqueKey == currentPlayingKey }
    }
    val currentIndexInAll = remember(detail.songs, currentPlayingKey) {
        if (currentPlayingKey == null) -1
        else detail.songs.indexOfFirst { it.uniqueKey == currentPlayingKey }
    }

    LaunchedEffect(detail.isReordering) {
        if (!detail.isReordering) {
            draggedKey = null
            draggedIndex = -1
            dragOffsetY = 0f
        }
    }

    if (showRenameDialog && detail.localCollectionId != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("重命名自建歌单") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it.take(40) },
                    label = { Text("歌单名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameInput.isNotBlank(),
                    onClick = {
                        vm.renameDetailCollection(renameInput)
                        showRenameDialog = false
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("取消") }
            },
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Text(
                        when {
                            detail.isReordering -> "调整歌曲顺序"
                            detail.batchMode -> "已选 ${detail.selectedSongKeys.size} 首"
                            else -> detail.title
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            detail.isReordering -> vm.setDetailReordering(false)
                            detail.batchMode -> vm.toggleDetailBatchMode(false)
                            else -> vm.closeDetailPage()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (detail.isReordering) {
                        TextButton(onClick = { vm.setDetailReordering(false) }) {
                            Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完成", fontWeight = FontWeight.Bold)
                        }
                    } else if (detail.batchMode) {
                        val allVisibleSelected = filteredSongs.isNotEmpty() &&
                            filteredSongs.all { it.uniqueKey in detail.selectedSongKeys }
                        TextButton(onClick = { vm.selectAllVisibleDetailSongs(filteredSongs) }) {
                            Text(if (allVisibleSelected) "取消全选" else "全选(${filteredSongs.size})")
                        }
                        TextButton(onClick = { vm.toggleDetailBatchMode(false) }) {
                            Text("完成", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        if (detail.songs.isNotEmpty()) {
                            IconButton(onClick = { vm.setDetailSearchVisible(!detail.searchVisible) }) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = "歌单内搜索",
                                    tint = if (detail.searchVisible || detail.searchQuery.isNotBlank()) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            }
                            if (currentIndexInAll >= 0) {
                                IconButton(onClick = {
                                    if (currentIndexInVisible >= 0) {
                                        scope.launch {
                                            listState.animateScrollToItem((currentIndexInVisible - 2).coerceAtLeast(0))
                                        }
                                        vm.showToast("已定位至第 ${currentIndexInVisible + 1} 首正在播放的歌曲")
                                    } else {
                                        vm.updateDetailSearchQuery("")
                                        scope.launch {
                                            listState.animateScrollToItem((currentIndexInAll - 2).coerceAtLeast(0))
                                        }
                                        vm.showToast("已清空筛选并定位到当前播放歌曲")
                                    }
                                }) {
                                    Icon(
                                        Icons.Default.MyLocation,
                                        contentDescription = "定位当前播放",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            IconButton(onClick = { vm.toggleDetailBatchMode(true) }) {
                                Icon(Icons.Default.CheckBox, contentDescription = "批量多选")
                            }
                        }
                        if (detail.songs.isNotEmpty()) {
                            Box {
                                IconButton(onClick = { sortMenuExpanded = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "排序与更多")
                                }
                                DropdownMenu(
                                    expanded = sortMenuExpanded,
                                    onDismissRequest = { sortMenuExpanded = false },
                                ) {
                                    if (detail.songs.size > 1) {
                                        DropdownMenuItem(
                                            text = { Text("手动调整顺序", fontWeight = FontWeight.SemiBold) },
                                            leadingIcon = { Icon(Icons.Default.DragHandle, null) },
                                            onClick = {
                                                sortMenuExpanded = false
                                                vm.setDetailSearchVisible(false)
                                                vm.setDetailReordering(true)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("智能去重（移除同曲重复）") },
                                            leadingIcon = { Icon(Icons.Default.CleaningServices, null) },
                                            onClick = {
                                                sortMenuExpanded = false
                                                vm.deduplicateDetailSongs()
                                            },
                                        )
                                    }
                                    if (detail.localCollectionId != null) {
                                        DropdownMenuItem(
                                            text = { Text("重命名歌单") },
                                            leadingIcon = { Icon(Icons.Default.Edit, null) },
                                            onClick = {
                                                sortMenuExpanded = false
                                                renameInput = detail.title
                                                showRenameDialog = true
                                            },
                                        )
                                    } else {
                                        DropdownMenuItem(
                                            text = { Text("导入为自建歌单") },
                                            leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) },
                                            onClick = {
                                                sortMenuExpanded = false
                                                vm.importDetailToLocalCollection()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("导出为 .m3u8 歌单") },
                                        leadingIcon = { Icon(Icons.Default.FileUpload, null) },
                                        onClick = {
                                            sortMenuExpanded = false
                                            onExportM3u8()
                                        },
                                    )
                                    if (detail.songs.size > 1) {
                                        HorizontalDivider()
                                        val menuOrders = buildList {
                                            add(PlaylistSortOrder.NAME_ASC)
                                            add(PlaylistSortOrder.NAME_DESC)
                                            add(PlaylistSortOrder.ARTIST_ASC)
                                            add(PlaylistSortOrder.ALBUM_ASC)
                                            add(PlaylistSortOrder.DURATION_ASC)
                                            add(PlaylistSortOrder.DURATION_DESC)
                                            add(PlaylistSortOrder.SOURCE_ASC)
                                            add(PlaylistSortOrder.REVERSE)
                                            add(PlaylistSortOrder.SHUFFLE)
                                            if (!detail.isPersistedList && detail.sortOrder != PlaylistSortOrder.DEFAULT) {
                                                add(PlaylistSortOrder.DEFAULT)
                                            }
                                        }
                                        menuOrders.forEach { order ->
                                            val selected = detail.sortOrder == order &&
                                                order != PlaylistSortOrder.REVERSE &&
                                                order != PlaylistSortOrder.SHUFFLE &&
                                                order != PlaylistSortOrder.DEFAULT
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        order.label,
                                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    )
                                                },
                                                trailingIcon = if (selected) {
                                                    { Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
                                                } else null,
                                                onClick = {
                                                    sortMenuExpanded = false
                                                    vm.sortDetailSongs(order)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            )

            // Inline playlist search bar
            if (detail.searchVisible && !detail.isReordering) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = detail.searchQuery,
                        onValueChange = vm::updateDetailSearchQuery,
                        placeholder = { Text("搜索歌单内歌名 / 歌手 / 专辑 / 平台...", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (detail.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { vm.updateDetailSearchQuery("") }) {
                                    Icon(Icons.Default.Clear, contentDescription = "清空搜索", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    if (detail.searchQuery.isNotBlank()) {
                        Text(
                            text = "${filteredSongs.size}/${detail.songs.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            if (detail.isReordering) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (detail.isPersistedList) {
                            "拖动右侧手柄或点箭头调整歌曲顺序，调整后自动保存"
                        } else {
                            "拖动右侧手柄或点箭头调整顺序（点击导入自建歌单可长期保存）"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            } else if (!detail.batchMode && detail.searchQuery.isBlank()) {
                // Header Card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(url = detail.cover, modifier = Modifier.size(86.dp), cornerRadius = 14)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(detail.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (detail.subtitle.isNotBlank()) {
                            val subText = if (detail.sortOrder != PlaylistSortOrder.DEFAULT) {
                                "${detail.subtitle} · ${detail.sortOrder.label}"
                            } else {
                                detail.subtitle
                            }
                            Text(subText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (detail.description.isNotBlank()) {
                            Text(detail.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // Action Buttons
                if (detail.songs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { vm.playerController.playSong(detail.songs.first(), detail.songs) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("播放全部 (${detail.songs.size})")
                        }
                        OutlinedButton(
                            onClick = {
                                val online = detail.songs.filterNot { it.isLocal }
                                if (online.isEmpty()) vm.showToast("当前歌单全是本地歌曲")
                                else vm.enqueueBatchWithNetworkNotice(online)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("全部下载")
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp)

            if (detail.isLoading) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (filteredSongs.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        if (detail.searchQuery.isNotBlank()) "未找到包含「${detail.searchQuery}」的歌曲" else "暂无歌曲数据",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    itemsIndexed(filteredSongs, key = { idx, _ -> rowKeys[idx] }) { idx, song ->
                        val rowKey = rowKeys[idx]
                        if (detail.isReordering) {
                            val isDragging = draggedKey == rowKey
                            ReorderableSongRow(
                                song = song,
                                rankNumber = idx + 1,
                                canMoveUp = idx > 0,
                                canMoveDown = idx < filteredSongs.lastIndex,
                                isDragging = isDragging,
                                dragOffsetY = if (isDragging) dragOffsetY else 0f,
                                onMoveToTop = { vm.moveDetailSongToTop(idx) },
                                onMoveUp = { vm.moveDetailSong(idx, idx - 1) },
                                onMoveDown = { vm.moveDetailSong(idx, idx + 1) },
                                dragHandleModifier = Modifier.pointerInput(rowKey) {
                                    detectDragGestures(
                                        onDragStart = {
                                            draggedKey = rowKey
                                            draggedIndex = latestKeys.indexOf(rowKey)
                                            dragOffsetY = 0f
                                        },
                                        onDragEnd = {
                                            draggedKey = null
                                            draggedIndex = -1
                                            dragOffsetY = 0f
                                            vm.commitDetailSongOrder()
                                        },
                                        onDragCancel = {
                                            draggedKey = null
                                            draggedIndex = -1
                                            dragOffsetY = 0f
                                            vm.commitDetailSongOrder()
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                            val fromIndex = draggedIndex
                                            if (fromIndex !in 0 until latestSongCount) return@detectDragGestures
                                            val layoutInfo = listState.layoutInfo
                                            val currentInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey }
                                                ?: return@detectDragGestures
                                            if (currentInfo.index != fromIndex) return@detectDragGestures
                                            val draggedCenter = currentInfo.offset + currentInfo.size / 2f + dragOffsetY
                                            val targetIndex = when {
                                                dragOffsetY > 0f && fromIndex < latestSongCount - 1 -> {
                                                    val nextKey = latestKeys.getOrNull(fromIndex + 1)
                                                    val nextInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == nextKey }
                                                    if (nextInfo != null && draggedCenter > nextInfo.offset + nextInfo.size / 2f) {
                                                        dragOffsetY -= (nextInfo.offset - currentInfo.offset)
                                                        fromIndex + 1
                                                    } else null
                                                }
                                                dragOffsetY < 0f && fromIndex > 0 -> {
                                                    val prevKey = latestKeys.getOrNull(fromIndex - 1)
                                                    val prevInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == prevKey }
                                                    if (prevInfo != null && draggedCenter < prevInfo.offset + prevInfo.size / 2f) {
                                                        dragOffsetY -= (prevInfo.offset - currentInfo.offset)
                                                        fromIndex - 1
                                                    } else null
                                                }
                                                else -> null
                                            }
                                            if (targetIndex != null) {
                                                draggedIndex = targetIndex
                                                vm.moveDetailSong(fromIndex, targetIndex, persistNow = false)
                                            }
                                            val edgePx = 120f
                                            val topEdge = currentInfo.offset + dragOffsetY
                                            val bottomEdge = topEdge + currentInfo.size
                                            when {
                                                topEdge < layoutInfo.viewportStartOffset + edgePx -> {
                                                    scope.launch { listState.scrollBy(-22f) }
                                                }
                                                bottomEdge > layoutInfo.viewportEndOffset - edgePx -> {
                                                    scope.launch { listState.scrollBy(22f) }
                                                }
                                            }
                                        },
                                    )
                                },
                            )
                        } else {
                            SongRow(
                                song = song,
                                rankNumber = if (detail.batchMode) null else idx + 1,
                                isPlayingCurrent = playback.currentSong?.uniqueKey == song.uniqueKey,
                                isFavorite = song.uniqueKey in favKeys,
                                batchMode = detail.batchMode,
                                selected = song.uniqueKey in detail.selectedSongKeys,
                                onToggleSelect = { vm.toggleDetailSongSelected(song) },
                                onClick = { vm.playerController.playSong(song, detail.songs) },
                                onDownload = { vm.downloadSong(song) },
                                onPlayNext = { vm.playerController.addToQueueNext(song); vm.showToast("已添加到下一首") },
                                onToggleFavorite = { vm.toggleFavoriteFromDetail(song) },
                                onAddToCollection = { vm.openAddToCollection(song) },
                                onSwitchSource = { vm.openSwitchSource(song) },
                                onRemoveFromCollection = if (detail.listKind == DetailListKind.LOCAL_COLLECTION) {
                                    { vm.removeSongFromDetailCollection(song) }
                                } else null,
                            )
                        }
                    }
                    item(key = "__detail_bottom_spacer__") { Spacer(Modifier.height(24.dp)) }
                }
            }

            // Bottom Batch Action Bar
            if (detail.batchMode) {
                val hasSelection = detail.selectedSongKeys.isNotEmpty()
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = vm::downloadSelectedDetailSongs,
                            enabled = hasSelection,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("下载", fontSize = 12.sp, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = vm::openBatchAddSelectedDetailToCollection,
                            enabled = hasSelection,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlaylistAdd, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("加歌单", fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = vm::addSelectedDetailSongsToQueueNext,
                            enabled = hasSelection,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.QueueMusic, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("下一首", fontSize = 12.sp, maxLines = 1)
                        }
                        if (detail.isPersistedList) {
                            OutlinedButton(
                                onClick = vm::removeSelectedFromDetail,
                                enabled = hasSelection,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(3.dp))
                                Text("移出", fontSize = 12.sp, color = MaterialTheme.colorScheme.error, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReorderableSongRow(
    song: Song,
    rankNumber: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isDragging: Boolean,
    dragOffsetY: Float,
    onMoveToTop: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    dragHandleModifier: Modifier,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 1f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                shadowElevation = if (isDragging) 10.dp.toPx() else 0f
            }
            .background(
                if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.background
            )
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rankNumber.toString(),
            modifier = Modifier.width(26.dp),
            fontWeight = if (rankNumber <= 3) FontWeight.Bold else FontWeight.Medium,
            color = if (rankNumber <= 3) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
        )
        CoverArt(url = song.cover, modifier = Modifier.size(44.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = song.artist.ifBlank { "未知歌手" },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = onMoveToTop,
            enabled = canMoveUp,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Default.VerticalAlignTop,
                contentDescription = "置顶",
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(
            onClick = onMoveUp,
            enabled = canMoveUp,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Default.KeyboardArrowUp,
                contentDescription = "上移",
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(
            onClick = onMoveDown,
            enabled = canMoveDown,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = "下移",
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            modifier = dragHandleModifier
                .size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.DragHandle,
                contentDescription = "拖动排序",
                tint = if (isDragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun PaginationFooter(
    isLoadingMore: Boolean,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isLoadingMore -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("正在加载下一页...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            canLoadMore -> {
                TextButton(onClick = onLoadMore) {
                    Text("加载更多结果")
                }
            }
            else -> {
                Text("— 已加载全部结果 —", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
