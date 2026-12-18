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

