package com.gomusicdl.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.MainUiState
import com.gomusicdl.android.ui.SearchTab
import com.gomusicdl.android.ui.components.BrowseChoiceChip
import com.gomusicdl.android.ui.components.BrowseTabs
import com.gomusicdl.android.ui.components.PaceHeader
import com.gomusicdl.android.ui.components.PlaylistRowCard
import com.gomusicdl.android.ui.components.SongRow
import com.gomusicdl.android.ui.components.TrackPanel
import com.gomusicdl.android.ui.navigation.MainTabRoute
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    ui: MainUiState,
    settings: AppSettings,
    playback: PlaybackUiState,
    searchHistory: List<String>,
    favorites: List<Song>,
    vm: AppViewModel,
    onBack: (() -> Unit)? = null,
) {
    val favKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }
    val colors = MaterialTheme.colorScheme
    val sources = MusicSource.searchableSources
    val selectedSources = settings.selectedSearchSources
    var expandSources by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishInput() {
        // Clearing focus in keyboard mode makes Android re-focus the first field
        // and reopen the IME. Preserve keyboard navigation, hide only the IME.
        if (inputMode.inputMode == InputMode.Touch) focusManager.clearFocus()
        keyboard?.hide()
    }
    val submit: (String) -> Unit = { text ->
        if (text.isNotBlank()) {
            finishInput()
            expandSources = false
            vm.performSearch(text)
        }
    }
    val hasResults = when (ui.searchTab) {
        SearchTab.SONG -> ui.songResults.isNotEmpty()
        SearchTab.PLAYLIST -> ui.playlistResults.isNotEmpty()
        SearchTab.ALBUM -> ui.albumResults.isNotEmpty()
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showTop by remember { derivedStateOf { list.firstVisibleItemIndex > 3 } }
    val canPaginate = hasResults && ui.canLoadMoreSearch && !ui.isSearching && !ui.isLoadingMoreSearch
    val shouldLoadMore by remember(list, canPaginate) {
        derivedStateOf {
            val info = list.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            canPaginate && info.totalItemsCount > 3 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) vm.loadMoreSearch()
    }

    Column(Modifier.fillMaxSize()) {
        // Keep the selection actions within reach, even at the end of a long result set.
        if (ui.batchMode && ui.searchTab == SearchTab.SONG) {
            Surface(color = colors.primaryContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = vm::toggleBatchMode) { Icon(Icons.Default.Clear, "退出批量下载") }
                    TextButton(onClick = vm::selectAllSearchSongs, modifier = Modifier.weight(1f)) {
                        Text(if (ui.selectedSongKeys.size == ui.songResults.size) "取消全选" else "全选 ${ui.songResults.size}")
                    }
                    Button(
                        onClick = vm::downloadSelectedSearchSongs,
                        enabled = ui.selectedSongKeys.isNotEmpty(),
                        modifier = Modifier.weight(1.25f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("下载 ${ui.selectedSongKeys.size}")
                    }
                }
            }
        }
        Box(Modifier.weight(1f)) {
            // One scroll container: a keyboard, a short landscape window or expanded sources
            // must never push the tabs or the first result below a fixed header.
            LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
                item(key = "input") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        PaceHeader("搜索音乐", onBack = onBack) {
                            TextButton(
                                onClick = { expandSources = !expandSources },
                                modifier = Modifier.semantics { stateDescription = if (expandSources) "已展开" else "已收起" },
                            ) {
                                Text("音源 ${sources.count { it.id in selectedSources }}/${sources.size}")
                                Icon(if (expandSources) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = ui.query,
                                onValueChange = vm::updateQuery,
                                placeholder = { Text("歌曲、歌手或分享链接", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, "关键词或分享链接") },
                                trailingIcon = if (ui.query.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { vm.updateQuery("") }) {
                                            Icon(Icons.Default.Clear, "清除搜索内容")
                                        }
                                    }
                                } else null,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submit(ui.query) }),
                                shape = MaterialTheme.shapes.large,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = colors.surface,
                                    unfocusedContainerColor = colors.surface,
                                    unfocusedBorderColor = colors.outlineVariant,
                                    focusedLeadingIconColor = colors.primary,
                                    unfocusedLeadingIconColor = colors.primary,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { submit(ui.query) },
                                shape = MaterialTheme.shapes.large,
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                                modifier = Modifier.heightIn(min = 56.dp),
                            ) { Text("搜索") }
                        }
                    }
                }
                item(key = "sources") {
                    val chip: @Composable (MusicSource) -> Unit = { src ->
                        BrowseChoiceChip(
                            label = if (expandSources) src.displayName else src.shortName,
                            selected = src.id in selectedSources,
                            onClick = { vm.toggleSearchSource(src.id) },
                        )
                    }
                    if (expandSources) {
                        TextButton(onClick = vm::selectAllMusicSources, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text("选择全部 12 个音乐平台")
                        }
                        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            sources.forEach { chip(it) }
                        }
                    } else {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(sources, key = { it.id }) { chip(it) }
                        }
                    }
                }
                item(key = "types") {
                    BrowseTabs(
                        options = SearchTab.entries,
                        selected = ui.searchTab,
                        label = { it.label },
                        onSelect = { tab -> finishInput(); vm.setSearchTab(tab) },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (ui.isSearching) {
                    item(key = "loading") {
                        if (hasResults) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                                Text("正在检索多平台曲库…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                val offerBatch = ui.searchTab == SearchTab.SONG && hasResults && !ui.batchMode
                if (ui.searchMessage.isNotEmpty() || offerBatch) {
                    item(key = "feedback") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(ui.searchMessage, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            if (offerBatch) {
                                TextButton(onClick = { finishInput(); vm.toggleBatchMode() }) {
                                    Icon(Icons.Default.CheckBox, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("批量下载")
                                }
                            }
                        }
                    }
                }
                if (!hasResults) {
                    if (!ui.isSearching) {
                        item(key = "start") {
                            SearchStart(
                                brandName = settings.effectiveAppName,
                                history = searchHistory,
                                onHistory = submit,
                                onClear = vm.repository::clearSearchHistory,
                                favoriteCount = favorites.size,
                                onQuickStart = {
                                    if (favorites.isEmpty()) vm.selectTab(MainTabRoute.DISCOVER, closeDetail = false)
                                    else vm.playerController.playSong(favorites.first(), favorites)
                                },
                            )
                        }
                    }
                    return@LazyColumn
                }
                when (ui.searchTab) {
                    SearchTab.SONG -> items(ui.songResults, key = { it.uniqueKey }) { song ->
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
                    SearchTab.PLAYLIST, SearchTab.ALBUM -> items(
                        if (ui.searchTab == SearchTab.PLAYLIST) ui.playlistResults else ui.albumResults,
                        key = { "${it.source}::${it.id}" },
                    ) { entry ->
                        PlaylistRowCard(playlist = entry, onClick = { vm.openPlaylistOrAlbum(entry) })
                    }
                }
                if (!ui.isSearching) {
                    item(key = "pagination") {
                        PaginationFooter(ui.isLoadingMoreSearch, ui.canLoadMoreSearch, vm::loadMoreSearch)
                    }
                }
            }
            if (showTop) {
                FilledTonalIconButton(
                    onClick = { scope.launch { list.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 8.dp).size(48.dp),
                ) { Icon(Icons.Default.VerticalAlignTop, "回到搜索框") }
            }
        }
    }
}

@Composable
private fun SearchStart(
    brandName: String,
    history: List<String>,
    onHistory: (String) -> Unit,
    onClear: () -> Unit,
    favoriteCount: Int,
    onQuickStart: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (history.isNotEmpty()) {
            Column {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("搜索历史", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                    TextButton(onClick = onClear) {
                        Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("清空历史")
                    }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history) { text ->
                        AssistChip(
                            onClick = { onHistory(text) },
                            label = { Text(text, Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = CircleShape,
                        )
                    }
                }
            }
        }
        val hasFavorites = favoriteCount > 0
        TrackPanel(
            eyebrow = brandName,
            title = if (hasFavorites) "播放我喜欢" else "发现音乐",
            subtitle = if (hasFavorites) "从第一首开始 · 共 $favoriteCount 首" else "浏览热门榜单和分类歌单",
            modifier = Modifier.padding(horizontal = 16.dp),
            actionIcon = if (hasFavorites) Icons.Default.PlayArrow else Icons.AutoMirrored.Filled.ArrowForward,
            onClickLabel = if (hasFavorites) "播放全部喜欢的歌曲" else "打开发现页",
            onClick = onQuickStart,
        )
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.AddLink, null, tint = colors.secondary)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("粘贴链接，或从其他应用分享到这里", style = MaterialTheme.typography.titleSmall)
                Text(
                    "支持网易云、QQ、酷狗、酷我、咪咕、B 站、汽水链接，以及英文播客 RSS / Apple Podcasts 链接。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

internal val DiscoverSources = listOf(
    MusicSource.NETEASE,
    MusicSource.PODCAST,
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
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
        when {
            isLoadingMore -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("正在加载下一页…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            canLoadMore -> TextButton(onClick = onLoadMore) { Text("加载更多结果") }
            else -> Text("已加载全部结果", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
