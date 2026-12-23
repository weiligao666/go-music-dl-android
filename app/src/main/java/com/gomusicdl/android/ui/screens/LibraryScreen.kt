package com.gomusicdl.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.formatListenDuration
import com.gomusicdl.android.model.formatListenDurationDaysHint
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.MainUiState
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.PaceHeader
import com.gomusicdl.android.ui.components.SongRow
import com.gomusicdl.android.ui.components.SourcePill
import com.gomusicdl.android.ui.components.TagPill
import com.gomusicdl.android.ui.components.TrackPanel
import com.gomusicdl.android.ui.theme.positive
import com.gomusicdl.android.ui.theme.warning


@Composable
fun LibraryScreen(
    ui: MainUiState,
    playback: PlaybackUiState,
    favorites: List<Song>,
    recentPlayed: List<Song>,
    collections: List<LocalCollection>,
    listeningStats: ListeningStats,
    cookies: Map<String, String>,
    onWebLogin: (MusicSource) -> Unit,
    onImportM3u8: () -> Unit,
    vm: AppViewModel,
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var newColName by remember { mutableStateOf("") }
    var renamingCol by remember { mutableStateOf<LocalCollection?>(null) }
    var renameColInput by remember { mutableStateOf("") }
    var deletingCol by remember { mutableStateOf<LocalCollection?>(null) }
    val colors = MaterialTheme.colorScheme
    val favoriteKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }

    deletingCol?.let { col ->
        AlertDialog(
            onDismissRequest = { deletingCol = null },
            title = { Text("删除自建歌单？") },
            text = { Text("确定删除「${col.name}」及其曲目列表？") },
            confirmButton = {
                TextButton(onClick = {
                    vm.repository.deleteCollection(col.id)
                    deletingCol = null
                }) { Text("删除", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { deletingCol = null }) { Text("取消") } },
        )
    }

    renamingCol?.let { col ->
        AlertDialog(
            onDismissRequest = { renamingCol = null },
            title = { Text("重命名歌单") },
            text = {
                OutlinedTextField(
                    value = renameColInput,
                    onValueChange = { renameColInput = it.take(40) },
                    label = { Text("新歌单名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameColInput.isNotBlank(),
                    onClick = {
                        vm.renameLocalCollection(col.id, renameColInput)
                        renamingCol = null
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renamingCol = null }) { Text("取消") } },
        )
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("新建本地歌单") },
            text = {
                OutlinedTextField(
                    value = newColName,
                    onValueChange = { newColName = it },
                    label = { Text("歌单名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = newColName.isNotBlank(), onClick = {
                    vm.repository.createCollection(newColName.trim())
                    newColName = ""
                    showCreateDialog = false
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("取消") } },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(top = 8.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "library-title") {
            PaceHeader("音乐库", Modifier.padding(horizontal = 16.dp)) {
                TextButton(onClick = onImportM3u8) {
                    Icon(Icons.Default.FileDownload, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("导入 M3U8")
                }
            }
        }
        item(key = "library-shortcuts") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LibraryShortcut(
                    title = "我喜欢的音乐", count = favorites.size, icon = Icons.Default.Favorite,
                    tint = colors.tertiary, modifier = Modifier.weight(1f), onClick = vm::openFavorites,
                )
                LibraryShortcut(
                    title = "最近播放", count = recentPlayed.size, icon = Icons.Default.History,
                    tint = colors.primary, modifier = Modifier.weight(1f), onClick = vm::openRecentPlayed,
                )
            }
        }

        // Listening Duration & 4-Platform Sync Summary Card
        item(key = "listening-time") {
            ListeningDurationSummaryCard(
                stats = listeningStats,
                syncingSources = ui.syncingListenSources,
                cookies = cookies,
                onSyncAll = vm::syncAllFourPlatformListenStats,
                onSyncSingle = { src -> vm.syncSinglePlatformListenStat(src) },
                onSaveManual = { src, h, m -> vm.setManualPlatformListenDuration(src, h, m) },
                onClearManual = { src -> vm.clearManualPlatformListenDuration(src) },
                onTogglePlatformIncluded = { src, included -> vm.setPlatformListenIncluded(src, included) },
                onToggleLocalIncluded = vm::setLocalListenIncluded,
                onResetLocal = vm::resetLocalListenStats,
                onWebLogin = onWebLogin,
                onQrLogin = vm::startQrLogin,
            )
        }

        // Local Collections
        item(key = "collections") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text("自建歌单  ${collections.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                FilledTonalButton(onClick = { showCreateDialog = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建歌单")
                }
            }
        }
        if (collections.isEmpty()) {
            item {
                Text("还没有自建歌单，也可以在歌单详情页一键导入。", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        } else {
            items(collections, key = { it.id }) { col ->
                Card(
                    onClick = { vm.openLocalCollection(col) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverArt(url = col.cover, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(col.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${col.trackCount} 首曲目", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = {
                            renamingCol = col
                            renameColInput = col.name
                        }) {
                            Icon(Icons.Default.Edit, contentDescription = "重命名歌单 ${col.name}", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { deletingCol = col }) {
                            Icon(Icons.Default.Delete, contentDescription = "删除歌单 ${col.name}", tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Local Device Audio
        item(key = "device-audio") {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("本地音频  ${ui.localSongs.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                if (ui.isScanningLocal) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = vm::scanLocalMusic) {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重新扫描")
                    }
                }
            }
        }

        if (ui.localSongs.isEmpty()) {
            item {
                Text("未找到本地音频。允许读取音频或下载歌曲后，点「重新扫描」。", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        } else {
            items(ui.localSongs, key = { it.uniqueKey }) { song ->
                SongRow(
                    song = song,
                    isPlayingCurrent = playback.currentSong?.uniqueKey == song.uniqueKey,
                    isFavorite = song.uniqueKey in favoriteKeys,
                    onClick = { vm.playerController.playSong(song, ui.localSongs) },
                    onDownload = {},
                    onPlayNext = { vm.playerController.addToQueueNext(song) },
                    onToggleFavorite = { vm.repository.toggleFavorite(song) },
                    onAddToCollection = { vm.openAddToCollection(song) },
                )
            }
        }
    }
}

@Composable
private fun LibraryShortcut(
    title: String,
    count: Int,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(38.dp).background(tint.copy(alpha = .12f), CircleShape).padding(8.dp))
                Text("$count 首", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListeningDurationSummaryCard(
    stats: ListeningStats,
    syncingSources: Set<String>,
    cookies: Map<String, String>,
    onSyncAll: () -> Unit,
    onSyncSingle: (MusicSource) -> Unit,
    onSaveManual: (MusicSource, Long, Long) -> Unit,
    onClearManual: (MusicSource) -> Unit,
    onTogglePlatformIncluded: (MusicSource, Boolean) -> Unit,
    onToggleLocalIncluded: (Boolean) -> Unit,
    onResetLocal: () -> Unit,
    onWebLogin: (MusicSource) -> Unit,
    onQrLogin: (MusicSource) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<MusicSource?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val todayKey = ListeningStats.dateKeyFor()
    val todaySec = stats.todaySecondsFor(todayKey)
    val grandTotalSec = stats.grandTotalSeconds
    val daysHint = formatListenDurationDaysHint(grandTotalSec)
    val isSyncingAll = ListeningStats.SYNCED_LISTEN_SOURCES.any { it.id in syncingSources }

    editingSource?.let { src ->
        val stat = stats.platforms[src.id] ?: PlatformListenStat(sourceId = src.id)
        ManualListenDurationDialog(
            source = src,
            stat = stat,
            onDismiss = { editingSource = null },
            onSave = { h, m ->
                onSaveManual(src, h, m)
                editingSource = null
            },
            onClear = {
                onClearManual(src)
                editingSource = null
            },
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("清空本机听歌时长？") },
            text = { Text("仅清空 Go Music 本机累计与今日听歌记录，不会影响网易云、QQ、酷狗、酷我已同步或校准的时长。") },
            confirmButton = {
                TextButton(onClick = {
                    onResetLocal()
                    showResetConfirm = false
                }) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            },
        )
    }

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column {
            TrackPanel(
                eyebrow = if (daysHint.isBlank()) "全平台听歌时长" else "全平台听歌时长 · $daysHint",
                title = formatListenDuration(grandTotalSec),
                subtitle = "今日 ${formatListenDuration(todaySec)} · 本机累计 ${formatListenDuration(stats.localTotalSeconds)}",
                actionIcon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                onClickLabel = if (expanded) "收起听歌明细" else "展开听歌明细与校准",
                onClick = { expanded = !expanded },
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起明细" else "明细与校准") }
                TextButton(onClick = onSyncAll, enabled = !isSyncingAll) {
                    if (isSyncingAll) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Sync, null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(if (isSyncingAll) "同步中" else "同步四平台")
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(thickness = 0.5.dp)

                    // Local breakdown row
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = stats.includeLocalInTotal,
                                    onCheckedChange = onToggleLocalIncluded,
                                    modifier = Modifier.semantics { contentDescription = "本机播放计入总时长" },
                                )
                                Spacer(Modifier.width(4.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("本机播放 · ${formatListenDuration(stats.localTotalSeconds)}", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "仅在真实播放时自动累计（暂停/拖拽不计入）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (stats.localTotalSeconds > 0L) {
                                    IconButton(onClick = { showResetConfirm = true }) {
                                        Icon(
                                            Icons.Default.DeleteSweep,
                                            contentDescription = "清空本机记录",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                }
                            }
                            if (stats.localBySourceSeconds.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    stats.localBySourceSeconds.entries
                                        .sortedByDescending { it.value }
                                        .forEach { (srcId, sec) ->
                                            val label = MusicSource.fromId(srcId)?.shortName ?: srcId
                                            TagPill(
                                                text = "$label ${formatListenDuration(sec, compact = true)}",
                                                color = MaterialTheme.colorScheme.secondary,
                                            )
                                        }
                                }
                            }
                        }
                    }

                    // Four platforms detail cards
                    ListeningStats.SYNCED_LISTEN_SOURCES.forEach { src ->
                        val stat = stats.platforms[src.id] ?: PlatformListenStat(sourceId = src.id)
                        val isSyncing = src.id in syncingSources
                        val hasCookie = !cookies[src.id].isNullOrBlank()
                        PlatformListenStatRow(
                            source = src,
                            stat = stat,
                            isSyncing = isSyncing,
                            hasCookie = hasCookie,
                            onToggleIncluded = { onTogglePlatformIncluded(src, it) },
                            onSync = { onSyncSingle(src) },
                            onEditManual = { editingSource = src },
                            onWebLogin = { onWebLogin(src) },
                            onQrLogin = { onQrLogin(src) },
                        )
                    }

                    Text(
                        text = "提示：网易云与酷狗支持登录态直拉云端累计时长；QQ 与酷我受平台接口限制若未能直拉，可点击「校准」填入官方 App 个人页时长参与累加。勾选左侧复选框可自由决定哪些来源计入总时长。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlatformListenStatRow(
    source: MusicSource,
    stat: PlatformListenStat,
    isSyncing: Boolean,
    hasCookie: Boolean,
    onToggleIncluded: (Boolean) -> Unit,
    onSync: () -> Unit,
    onEditManual: () -> Unit,
    onWebLogin: () -> Unit,
    onQrLogin: () -> Unit,
) {
    val badgeColor = when {
        stat.isManualOverride -> MaterialTheme.colorScheme.primary
        stat.status == PlatformListenSyncStatus.SYNCED -> MaterialTheme.colorScheme.positive
        stat.status == PlatformListenSyncStatus.NEED_LOGIN -> MaterialTheme.colorScheme.warning
        stat.status == PlatformListenSyncStatus.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    val badgeLabel = if (stat.isManualOverride) "手动校准" else stat.status.label

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = stat.includeInTotal,
                    onCheckedChange = onToggleIncluded,
                    modifier = Modifier.semantics { contentDescription = "${source.displayName}计入总时长" },
                )
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SourcePill(source.id)
                        TagPill(badgeLabel, badgeColor)
                        if (stat.levelText.isNotBlank()) {
                            TagPill(stat.levelText, MaterialTheme.colorScheme.tertiary)
                        }
                    }
                    Text(
                        text = formatListenDuration(stat.effectiveSeconds),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (stat.includeInTotal) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val meta = buildList {
                        if (stat.accountName.isNotBlank()) add(stat.accountName)
                        if (stat.listenSongsCount > 0L) add("累计 ${stat.listenSongsCount} 首")
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (stat.message.isNotBlank()) {
                Text(
                    text = stat.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = onSync,
                    enabled = !isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("同步中")
                    } else {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("同步")
                    }
                }
                OutlinedButton(
                    onClick = onEditManual,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Edit, null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("校准")
                }
                if (!hasCookie || stat.status == PlatformListenSyncStatus.NEED_LOGIN) {
                    if (source == MusicSource.KUGOU) {
                        TextButton(
                            onClick = onQrLogin,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.Default.QrCode2, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("扫码登录")
                        }
                    } else {
                        TextButton(
                            onClick = onWebLogin,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("去登录")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualListenDurationDialog(
    source: MusicSource,
    stat: PlatformListenStat,
    onDismiss: () -> Unit,
    onSave: (Long, Long) -> Unit,
    onClear: () -> Unit,
) {
    val initSec = stat.effectiveSeconds
    var hoursText by remember(source, initSec) { mutableStateOf((initSec / 3600L).toString()) }
    var minutesText by remember(source, initSec) { mutableStateOf(((initSec % 3600L) / 60L).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("校准 ${source.displayName} 听歌时长") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "可对照 ${source.displayName} 官方 App 个人主页的累计听歌时长填入（小时 + 分钟），保存后将直接参与全平台累加。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (stat.syncedSeconds > 0L) {
                    Text(
                        text = "当前云端同步值：${formatListenDuration(stat.syncedSeconds)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hoursText,
                        onValueChange = { s -> hoursText = s.filter { it.isDigit() }.take(6) },
                        label = { Text("小时") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = minutesText,
                        onValueChange = { s -> minutesText = s.filter { it.isDigit() }.take(4) },
                        label = { Text("分钟") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val h = hoursText.toLongOrNull() ?: 0L
                val m = minutesText.toLongOrNull() ?: 0L
                onSave(h, m)
            }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (stat.isManualOverride) {
                    TextButton(onClick = onClear) { Text("恢复云端值") }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
