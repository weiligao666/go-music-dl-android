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
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.automirrored.filled.QueueMusic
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
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("加歌单", fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = vm::addSelectedDetailSongsToQueueNext,
                            enabled = hasSelection,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, null, modifier = Modifier.size(16.dp))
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
