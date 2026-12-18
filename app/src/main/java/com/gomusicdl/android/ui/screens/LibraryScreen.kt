package com.gomusicdl.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import coil.compose.AsyncImage
import com.gomusicdl.android.R
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.data.DiagnosticSummary
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.formatListenDuration
import com.gomusicdl.android.model.formatListenDurationDaysHint
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.model.ThemeMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.LyricsOverlayState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppUpdateUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.MainUiState
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.SongRow
import com.gomusicdl.android.ui.components.SourcePill
import com.gomusicdl.android.ui.components.TagPill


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
                TextButton(onClick = {
                    if (newColName.isNotBlank()) {
                        vm.repository.createCollection(newColName.trim())
                        newColName = ""
                        showCreateDialog = false
                    }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("取消") } },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Text("我的音乐库", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }

        // Listening Duration & 4-Platform Sync Summary Card
        item {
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

        // Quick cards: Favorites & Recent & Local
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Card(
                    onClick = { vm.openFavorites() },
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Icon(Icons.Default.Favorite, null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.height(8.dp))
                        Text("我喜欢的音乐", fontWeight = FontWeight.Bold)
                        Text("${favorites.size} 首", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Card(
                    onClick = { vm.openRecentPlayed() },
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.height(8.dp))
                        Text("最近播放", fontWeight = FontWeight.Bold)
                        Text("${recentPlayed.size} 首", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Local Collections
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("自建歌单 (${collections.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onImportM3u8) {
                    Icon(Icons.Default.FileDownload, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("导入M3U8", fontSize = 12.sp)
                }
                TextButton(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Text("新建歌单")
                }
            }
        }
        if (collections.isEmpty()) {
            item {
                Text("还没有自建歌单，可新建或在歌单详情页点击右上角一键导入", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            items(collections, key = { it.id }) { col ->
                Card(
                    onClick = { vm.openLocalCollection(col) },
                    modifier = Modifier.fillMaxWidth(),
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
                            Icon(Icons.Default.Edit, contentDescription = "重命名歌单", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { vm.repository.deleteCollection(col.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "删除歌单", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Local Device Audio
        item {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("本地音频 (${ui.localSongs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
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
                Text("未扫描到本地音频文件（授予音频读取权限或下载歌曲后刷新即可看到）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            items(ui.localSongs, key = { it.uniqueKey }) { song ->
                SongRow(
                    song = song,
                    isPlayingCurrent = playback.currentSong?.uniqueKey == song.uniqueKey,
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
    var expanded by remember { mutableStateOf(false) }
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

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    Icons.Default.Headphones,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("全平台听歌时长", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "本机 + 网易云 / QQ / 酷狗 / 酷我 累加",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onSyncAll,
                    enabled = !isSyncingAll,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    if (isSyncingAll) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("同步中", fontSize = 12.sp)
                    } else {
                        Icon(Icons.Default.Sync, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("同步四平台", fontSize = 12.sp)
                    }
                }
            }

            // Hero total duration
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = formatListenDuration(grandTotalSec),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (daysHint.isNotBlank()) {
                    Text(
                        text = daysHint,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }

            // Today + Local summary chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        Text("今日听歌", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatListenDuration(todaySec), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        Text("本机累计", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            formatListenDuration(stats.localTotalSeconds),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Compact 4-platform overview pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ListeningStats.SYNCED_LISTEN_SOURCES.forEach { src ->
                    val stat = stats.platforms[src.id] ?: PlatformListenStat(sourceId = src.id)
                    Surface(
                        onClick = { expanded = true },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(
                            alpha = if (stat.includeInTotal) 0.85f else 0.45f,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = src.shortName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Text(
                                text = if (stat.effectiveSeconds > 0L) formatListenDuration(stat.effectiveSeconds, compact = true) else "--",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Expand / collapse toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (expanded) "收起四平台明细与校准" else "展开四平台明细与校准",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(thickness = 0.5.dp)

                    // Local breakdown row
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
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
                                    modifier = Modifier.size(32.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Go Music 本机播放", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "仅在真实播放时自动累计（暂停/拖拽不计入）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    formatListenDuration(stats.localTotalSeconds),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (stats.localTotalSeconds > 0L) {
                                    IconButton(
                                        onClick = { showResetConfirm = true },
                                        modifier = Modifier.size(30.dp),
                                    ) {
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
        stat.isManualOverride -> Color(0xFF2563EB)
        stat.status == PlatformListenSyncStatus.SYNCED -> Color(0xFF16A34A)
        stat.status == PlatformListenSyncStatus.NEED_LOGIN -> Color(0xFFD97706)
        stat.status == PlatformListenSyncStatus.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    val badgeLabel = if (stat.isManualOverride) "手动校准" else stat.status.label

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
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
                    modifier = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SourcePill(source.id)
                        TagPill(badgeLabel, badgeColor)
                        if (stat.levelText.isNotBlank()) {
                            TagPill(stat.levelText, MaterialTheme.colorScheme.tertiary)
                        }
                    }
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
                Text(
                    text = if (stat.effectiveSeconds > 0L) formatListenDuration(stat.effectiveSeconds) else "0 分钟",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (stat.includeInTotal) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (stat.message.isNotBlank()) {
                Text(
                    text = stat.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onSync,
                    enabled = !isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("同步中", fontSize = 11.sp)
                    } else {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("同步", fontSize = 11.sp)
                    }
                }
                OutlinedButton(
                    onClick = onEditManual,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Default.Edit, null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("校准", fontSize = 11.sp)
                }
                if (!hasCookie || stat.status == PlatformListenSyncStatus.NEED_LOGIN) {
                    if (source == MusicSource.KUGOU) {
                        TextButton(
                            onClick = onQrLogin,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.Default.QrCode2, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("扫码登录", fontSize = 11.sp)
                        }
                    } else {
                        TextButton(
                            onClick = onWebLogin,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("去登录", fontSize = 11.sp)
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
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

