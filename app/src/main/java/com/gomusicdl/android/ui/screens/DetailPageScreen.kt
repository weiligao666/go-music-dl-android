package com.gomusicdl.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.gomusicdl.android.model.DetailListKind
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.engine.CollectionRef
import androidx.compose.ui.platform.LocalContext
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.DetailPageState
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.MusicBrowseEmpty
import com.gomusicdl.android.ui.components.SongRow
import com.gomusicdl.android.ui.theme.Pace
import kotlinx.coroutines.launch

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
    val boundPlaylists by vm.repository.boundPlaylists.collectAsState()
    val isPodcastShow = detail.source == MusicSource.PODCAST.id && detail.onlineId.isNotBlank()
    val isSubscribedPodcast = remember(boundPlaylists, detail.onlineId, isPodcastShow) {
        isPodcastShow && boundPlaylists.any { it.source == MusicSource.PODCAST.id && it.id == detail.onlineId }
    }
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

    // The hero scrolls with the songs. In reorder mode the list contains no leading
    // item, so gesture indices continue to map directly to the original song list.
    val showHero = !detail.isReordering && !detail.batchMode && !detail.searchVisible && detail.searchQuery.isBlank()
    var locateRequested by remember { mutableStateOf(false) }
    val currentPlayingKey = playback.currentSong?.uniqueKey
    val currentIndexInVisible = remember(filteredSongs, currentPlayingKey) {
        if (currentPlayingKey == null) -1
        else filteredSongs.indexOfFirst { it.uniqueKey == currentPlayingKey }
    }
    val currentIndexInAll = remember(detail.songs, currentPlayingKey) {
        if (currentPlayingKey == null) -1
        else detail.songs.indexOfFirst { it.uniqueKey == currentPlayingKey }
    }

    // Wait for a cleared filter to be reflected in the actual list before locating.
    LaunchedEffect(locateRequested, currentIndexInVisible, showHero, currentIndexInAll) {
        if (!locateRequested) return@LaunchedEffect
        if (currentIndexInVisible >= 0) {
            val index = currentIndexInVisible + if (showHero) 1 else 0
            listState.animateScrollToItem(index, -listState.layoutInfo.viewportSize.height / 4)
        }
        if (currentIndexInVisible >= 0 || currentIndexInAll < 0) locateRequested = false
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
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Text(
                        when {
                            detail.isReordering -> "调整歌曲顺序"
                            detail.batchMode -> "已选 ${detail.selectedSongKeys.size} 首"
                            else -> detail.title
                        },
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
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
                                        vm.showToast("已定位至第 ${currentIndexInVisible + 1} 首正在播放的歌曲")
                                    } else {
                                        vm.updateDetailSearchQuery("")
                                        vm.showToast("已清空筛选并定位到当前播放歌曲")
                                    }
                                    locateRequested = true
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
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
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
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = detail.searchQuery,
                        onValueChange = vm::updateDetailSearchQuery,
                        placeholder = { Text("歌名、歌手、专辑或平台", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (detail.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { vm.updateDetailSearchQuery("") }) {
                                    Icon(Icons.Default.Clear, contentDescription = "清空搜索", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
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
                            "拖动右侧手柄或点箭头调序，自动保存。"
                        } else {
                            "拖动手柄或点箭头调序。导入自建歌单可保存。"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (showHero) {
                    item(key = "__detail_hero__") {
                        DetailHero(
                            detail = detail,
                            isPodcastShow = isPodcastShow,
                            isSubscribedPodcast = isSubscribedPodcast,
                            onToggleSubscribe = { vm.togglePodcastSubscription(detail) },
                            onPlay = { vm.playerController.playSong(detail.songs.first(), detail.songs) },
                            onDownload = {
                                val online = detail.songs.filterNot { it.isLocal }
                                if (online.isEmpty()) vm.showToast("当前歌单全是本地歌曲")
                                else vm.enqueueBatchWithNetworkNotice(online)
                            },
                        )
                    }
                }
                if (detail.isLoading) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator()
                            if (isPodcastShow) {
                                Text(
                                    text = "正在并发拉取最新播客单集…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else if (filteredSongs.isEmpty()) {
                    item {
                        MusicBrowseEmpty(
                            title = when {
                                detail.searchQuery.isNotBlank() -> if (isPodcastShow) "没有匹配的单集" else "没有匹配的歌曲"
                                detail.errorMessage.isNotBlank() -> if (isPodcastShow) "单集列表加载失败" else "列表加载失败"
                                else -> if (isPodcastShow) "暂无播客单集" else "暂无歌曲数据"
                            },
                            message = when {
                                detail.searchQuery.isNotBlank() -> "未找到包含「${detail.searchQuery}」的内容"
                                detail.errorMessage.isNotBlank() -> detail.errorMessage
                                else -> ""
                            },
                        ) {
                            if (detail.searchQuery.isNotBlank()) {
                                TextButton(onClick = { vm.updateDetailSearchQuery("") }) { Text("清空搜索") }
                            } else if (detail.listKind == DetailListKind.ONLINE && detail.onlineId.isNotBlank()) {
                                FilledTonalButton(onClick = { vm.retryDetailPage() }) {
                                    Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("重新加载")
                                }
                                val officialPage = MusicSource.fromId(detail.source)?.let {
                                    CollectionRef(it, detail.onlineId, detail.isOnlineAlbum).page()
                                }
                                if (officialPage != null) {
                                    val context = LocalContext.current
                                    TextButton(onClick = {
                                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(officialPage))
                                        runCatching { context.startActivity(intent) }
                                            .onSuccess { vm.pauseForExternalPlayback(detail.source) }
                                            .onFailure { vm.showToast("未找到可以打开此链接的应用") }
                                    }) { Text("打开官方页") }
                                }
                            }
                        }
                    }
                } else {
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
                }
            }

            if (detail.batchMode) {
                val hasSelection = detail.selectedSongKeys.isNotEmpty()
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
                        val cell = Modifier.weight(1f)
                        BatchAction("下载", Icons.Default.Download, hasSelection, cell, vm::downloadSelectedDetailSongs)
                        BatchAction("加歌单", Icons.AutoMirrored.Filled.PlaylistAdd, hasSelection, cell, vm::openBatchAddSelectedDetailToCollection)
                        BatchAction("下一首", Icons.AutoMirrored.Filled.QueueMusic, hasSelection, cell, vm::addSelectedDetailSongsToQueueNext)
                        if (detail.isPersistedList) {
                            BatchAction("移出", Icons.Default.Delete, hasSelection, cell, vm::removeSelectedFromDetail, MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailHero(
    detail: DetailPageState,
    isPodcastShow: Boolean = false,
    isSubscribedPodcast: Boolean = false,
    onToggleSubscribe: () -> Unit = {},
    onPlay: () -> Unit,
    onDownload: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(Brush.linearGradient(listOf(Pace.Ink, Pace.Track)))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CoverArt(url = detail.cover, modifier = Modifier.size(88.dp), cornerRadius = 16)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(detail.title, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val info = buildList {
                    if (detail.subtitle.isNotBlank()) add(detail.subtitle)
                    if (detail.sortOrder != PlaylistSortOrder.DEFAULT) add(detail.sortOrder.label)
                }.joinToString(" · ")
                if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall, color = Pace.Ice)
                if (detail.description.isNotBlank()) {
                    Text(detail.description, style = MaterialTheme.typography.bodySmall, color = Pace.Frost, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (detail.songs.isNotEmpty() || isPodcastShow) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < 252.dp * LocalDensity.current.fontScale
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (detail.songs.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val button = Modifier.heightIn(min = 52.dp).fillMaxHeight()
                            Button(
                                onClick = onPlay,
                                modifier = button.weight(if (compact) 1f else 1.5f),
                                contentPadding = PaddingValues(4.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Pace.Volt, contentColor = Pace.Ink),
                            ) {
                                if (!compact) {
                                    Icon(Icons.Default.PlayArrow, null, Modifier.size(24.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(if (compact) "播放全部" else "播放全部 ${detail.songs.size}")
                            }
                            Button(
                                onClick = onDownload,
                                modifier = button.weight(1f),
                                contentPadding = PaddingValues(4.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Pace.Frost, contentColor = Pace.Ink),
                            ) {
                                if (!compact) {
                                    Icon(Icons.Default.Download, null, Modifier.size(20.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text("全部下载")
                            }
                        }
                    }
                    if (isPodcastShow) {
                        Button(
                            onClick = onToggleSubscribe,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSubscribedPodcast) Pace.Track else Pace.Ice.copy(alpha = 0.2f),
                                contentColor = if (isSubscribedPodcast) Pace.Volt else Color.White,
                            ),
                        ) {
                            Icon(
                                imageVector = if (isSubscribedPodcast) Icons.Default.Check else Icons.Default.RssFeed,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isSubscribedPodcast) "已订阅到「我的订阅」（点击取消）" else "一键订阅该 RSS 播客")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchAction(
    title: String,
    icon: ImageVector,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 56.dp),
        contentPadding = PaddingValues(4.dp),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(title, style = MaterialTheme.typography.labelMedium)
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
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rankNumber.toString(),
            modifier = Modifier.width(32.dp),
            fontWeight = if (rankNumber <= 3) FontWeight.Bold else FontWeight.Medium,
            color = if (rankNumber <= 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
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
        ) {
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = "下移",
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            modifier = dragHandleModifier.size(48.dp),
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
