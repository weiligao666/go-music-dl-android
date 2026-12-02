package com.gomusicdl.android.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.MusicSource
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
                            text = "可粘贴网易云、QQ、酷狗、酷我、咪咕、B站或汽水的歌曲及歌单分享链接，也可从其他应用直接分享到 Go Music。",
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
    vm: AppViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val source = ui.discoverSource
    val subTab = ui.discoverSubTab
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
            DiscoverHero(subtitle = browseSubtitle)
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
                        if (subTab == DiscoverSubTab.USER_PLAYLISTS) "确认已在账号中心登录后，再试一次。"
                        else "可重新加载，也可看看其他音乐平台。"
                    }
                    MusicBrowseEmpty(
                        title = "暂无${subTab.label}",
                        message = message,
                        action = {
                            FilledTonalButton(
                                onClick = {
                                    if (isCategoryTab && categories.any { it.id == ui.selectedCategoryId }) {
                                        vm.selectCategory(ui.selectedCategoryId)
                                    } else {
                                        vm.loadDiscoverData(source, subTab)
                                    }
                                },
                            ) { Text("重新加载") }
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
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
                    ) {
                        PlaylistRowCard(playlist = playlist, onClick = { vm.openPlaylistOrAlbum(playlist) })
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
    vm: AppViewModel,
) {
    val favKeys = favorites.map { it.uniqueKey }.toSet()

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(detail.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = vm::closeDetailPage) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (detail.localCollectionId == null && detail.songs.isNotEmpty()) {
                        IconButton(onClick = vm::importDetailToLocalCollection) {
                            Icon(Icons.Default.PlaylistAdd, contentDescription = "导入自建歌单")
                        }
                    }
                },
            )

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
                        Text(detail.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            vm.downloadManager.enqueueBatch(detail.songs.filterNot { it.isLocal })
                            vm.showToast("已将 ${detail.songs.count { !it.isLocal }} 首加入下载队列")
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("全部下载")
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp)

            if (detail.isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (detail.songs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无歌曲数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(detail.songs, key = { idx, s -> "${s.uniqueKey}_$idx" }) { idx, song ->
                        SongRow(
                            song = song,
                            rankNumber = idx + 1,
                            isPlayingCurrent = playback.currentSong?.uniqueKey == song.uniqueKey,
                            isFavorite = song.uniqueKey in favKeys,
                            onClick = { vm.playerController.playSong(song, detail.songs) },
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
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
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
