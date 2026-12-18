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
import androidx.compose.material3.LinearProgressIndicator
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

        // Empty / History view before first search
        val hasResults = when (ui.searchTab) {
            SearchTab.SONG -> ui.songResults.isNotEmpty()
            SearchTab.PLAYLIST -> ui.playlistResults.isNotEmpty()
            SearchTab.ALBUM -> ui.albumResults.isNotEmpty()
        }

        if (ui.isSearching && !hasResults) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("正在检索多平台曲库…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            return
        }

        if (ui.isSearching && hasResults) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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

internal val DiscoverSources = listOf(
    MusicSource.NETEASE,
    MusicSource.QQ,
    MusicSource.KUGOU,
    MusicSource.KUWO,
    MusicSource.MIGU,
    MusicSource.APPLE,
)


@Composable
internal fun PaginationFooter(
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
