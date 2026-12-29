package com.gomusicdl.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.data.LocalAudioDeleter
import com.gomusicdl.android.data.LocalAudioSearch
import com.gomusicdl.android.data.selectedLocalAudio
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.MainUiState
import com.gomusicdl.android.ui.components.BrowseChoiceChip
import com.gomusicdl.android.ui.components.BrowseTabs
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.MusicBrowseEmpty
import com.gomusicdl.android.ui.components.PaceHeader
import com.gomusicdl.android.ui.components.SongRow
import com.gomusicdl.android.ui.components.SourcePill
import com.gomusicdl.android.ui.components.TagPill
import com.gomusicdl.android.ui.theme.positive
import com.gomusicdl.android.ui.theme.warning

private enum class DownloadsSectionTab {
    LOCAL_AUDIO,
    DOWNLOAD_TASKS,
}

private enum class DownloadFilter(val label: String) {
    ALL("全部"), ACTIVE("进行中"), WAITING("等待网络"), DONE("已完成"), RETRY("失败或取消");

    fun matches(status: DownloadStatus): Boolean = when (this) {
        ALL -> true
        ACTIVE -> status.requiresForegroundService
        WAITING -> status == DownloadStatus.WAITING_NETWORK
        DONE -> status.isPlayable
        RETRY -> status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    tasks: List<DownloadTask>,
    ui: MainUiState,
    playback: PlaybackUiState,
    favorites: List<Song>,
    vm: AppViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val hasActiveDownloads = tasks.any { it.status.isActive }
    var activeSection by rememberSaveable {
        mutableStateOf(if (hasActiveDownloads) DownloadsSectionTab.DOWNLOAD_TASKS else DownloadsSectionTab.LOCAL_AUDIO)
    }
    var filter by rememberSaveable { mutableStateOf(DownloadFilter.ALL) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    val focus = LocalFocusManager.current
    var localQuery by rememberSaveable { mutableStateOf("") }
    val localSearch = remember(ui.localSongs) { LocalAudioSearch(ui.localSongs) }
    val filteredSongs = remember(localSearch, localQuery) { localSearch.filter(localQuery) }
    var localBatchMode by remember { mutableStateOf(false) }
    var selectedLocalKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectedSongs = remember(filteredSongs, selectedLocalKeys) {
        selectedLocalAudio(filteredSongs, selectedLocalKeys)
    }
    var pendingDeleteLocalSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    val favoriteKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }

    // Refresh local audio automatically when a new download completes.
    val completedTaskCount = remember(tasks) { tasks.count { it.status.isPlayable } }
    var lastCompletedTaskCount by remember { mutableIntStateOf(completedTaskCount) }
    LaunchedEffect(completedTaskCount) {
        if (completedTaskCount > lastCompletedTaskCount) {
            vm.scanLocalMusic()
        }
        lastCompletedTaskCount = completedTaskCount
    }

    LaunchedEffect(filteredSongs) {
        if (selectedSongs.size != selectedLocalKeys.size) {
            selectedLocalKeys = selectedSongs.mapTo(HashSet()) { it.uniqueKey }
        }
        if (filteredSongs.isEmpty()) localBatchMode = false
    }

    BackHandler(enabled = activeSection == DownloadsSectionTab.LOCAL_AUDIO && (localBatchMode || localQuery.isNotEmpty())) {
        if (localBatchMode) {
            localBatchMode = false
            selectedLocalKeys = emptySet()
        } else {
            localQuery = ""
            focus.clearFocus()
        }
    }

    val counts = DownloadFilter.entries.associateWith { type -> tasks.count { type.matches(it.status) } }
    val waiting = counts.getValue(DownloadFilter.WAITING)
    val retries = counts.getValue(DownloadFilter.RETRY) + waiting
    val visible = if (filter == DownloadFilter.ALL) tasks else tasks.filter { filter.matches(it.status) }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清理已结束的任务？") },
            text = { Text("清理所有已完成、失败和取消的记录及其临时文件。已下载的音乐、进行中和等待网络的任务会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    filter = DownloadFilter.ALL
                    vm.downloadManager.clearFinished()
                }) { Text("清理记录", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }

    if (pendingDeleteLocalSongs.isNotEmpty()) {
        val targets = pendingDeleteLocalSongs
        AlertDialog(
            onDismissRequest = { pendingDeleteLocalSongs = emptyList() },
            title = {
                Text(if (targets.size == 1) "删除本地音频？" else "删除 ${targets.size} 个本地音频？")
            },
            text = { Text(LocalAudioDeleter.buildDeleteConfirmMessage(targets)) },
            confirmButton = {
                TextButton(
                    enabled = !ui.isDeletingLocal,
                    onClick = {
                        pendingDeleteLocalSongs = emptyList()
                        vm.deleteLocalAudioFiles(targets)
                        if (localBatchMode) {
                            selectedLocalKeys = selectedLocalKeys - targets.map { it.uniqueKey }.toSet()
                            if (selectedLocalKeys.isEmpty()) localBatchMode = false
                        }
                    },
                ) { Text("永久删除", color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteLocalSongs = emptyList() }) { Text("取消") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "download-title") {
            PaceHeader("下载管理", Modifier.padding(horizontal = 16.dp))
        }

        item(key = "download-section-tabs") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                BrowseTabs(
                    options = DownloadsSectionTab.entries,
                    selected = activeSection,
                    label = { tab ->
                        when (tab) {
                            DownloadsSectionTab.LOCAL_AUDIO -> "本地音频 ${ui.localSongs.size}"
                            DownloadsSectionTab.DOWNLOAD_TASKS -> "下载任务 ${tasks.size}"
                        }
                    },
                    onSelect = { tab ->
                        focus.clearFocus()
                        activeSection = tab
                        if (tab != DownloadsSectionTab.LOCAL_AUDIO && localBatchMode) {
                            localBatchMode = false
                            selectedLocalKeys = emptySet()
                        }
                    },
                )
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
            }
        }

        when (activeSection) {
            DownloadsSectionTab.LOCAL_AUDIO -> {
                if (ui.localSongs.isNotEmpty() || localQuery.isNotEmpty()) {
                    item(key = "local-audio-search") {
                        OutlinedTextField(
                            value = localQuery,
                            onValueChange = { localQuery = it },
                            placeholder = { Text("歌名、歌手、专辑或文件名", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Search, "搜索本地音频") },
                            trailingIcon = if (localQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { localQuery = "" }) {
                                        Icon(Icons.Default.Clear, "清空本地搜索")
                                    }
                                }
                            } else null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                            singleLine = true,
                            shape = MaterialTheme.shapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = colors.surface,
                                unfocusedContainerColor = colors.surface,
                                unfocusedBorderColor = colors.outlineVariant,
                                unfocusedLeadingIconColor = colors.primary,
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                    }
                }
                item(key = "local-audio-header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) {
                        Icon(Icons.Default.Folder, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (localQuery.isBlank()) "本地音频  ${ui.localSongs.size}"
                            else "匹配 ${filteredSongs.size} / ${ui.localSongs.size}",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        if (ui.isScanningLocal || ui.isDeletingLocal) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else if (localBatchMode) {
                            TextButton(
                                onClick = {
                                    localBatchMode = false
                                    selectedLocalKeys = emptySet()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("完成", fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            if (filteredSongs.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        focus.clearFocus()
                                        localBatchMode = true
                                        selectedLocalKeys = emptySet()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Default.Checklist, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("批量")
                                }
                            }
                            TextButton(
                                onClick = vm::scanLocalMusic,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("重新扫描")
                            }
                        }
                    }

                    if (localBatchMode && filteredSongs.isNotEmpty()) {
                        val allSelected = selectedSongs.size == filteredSongs.size
                        val canDelete = selectedSongs.isNotEmpty() && !ui.isDeletingLocal && !ui.isScanningLocal
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = colors.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "已选 ${selectedSongs.size} / ${filteredSongs.size} 首",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    selectedLocalKeys = if (allSelected) emptySet()
                                    else filteredSongs.mapTo(HashSet()) { it.uniqueKey }
                                }) {
                                    Text(if (allSelected) "取消全选" else "全选")
                                }
                                TextButton(
                                    enabled = canDelete,
                                    onClick = { pendingDeleteLocalSongs = selectedSongs },
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        null,
                                        tint = if (canDelete) colors.error else colors.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        if (selectedSongs.isEmpty()) "删除" else "删除(${selectedSongs.size})",
                                        color = if (canDelete) colors.error else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                if (ui.localSongs.isEmpty() && ui.isScanningLocal) {
                    item(key = "scanning-local-audio") {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                    }
                } else if (ui.localSongs.isEmpty()) {
                    item(key = "empty-local-audio") {
                        MusicBrowseEmpty(
                            title = "未找到本地音频",
                            message = "允许读取音频权限或下载歌曲后，点「重新扫描」即可在这里播放、整理或删除本地音频文件。",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = vm::scanLocalMusic,
                                    enabled = !ui.isScanningLocal,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("重新扫描")
                                }
                                Button(
                                    onClick = vm::openSearch,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("搜索在线音乐") }
                            }
                        }
                    }
                } else {
                    if (filteredSongs.isEmpty()) {
                        item(key = "empty-local-search") {
                            MusicBrowseEmpty(
                                title = "没有匹配的本地音频",
                                message = "试试其他歌名、歌手、专辑或文件名。多个关键词用空格隔开。",
                                modifier = Modifier.padding(horizontal = 16.dp),
                            ) {
                                TextButton(onClick = { localQuery = ""; focus.clearFocus() }) { Text("清空搜索") }
                            }
                        }
                    }
                    items(filteredSongs, key = { it.uniqueKey }) { song ->
                        SongRow(
                            song = song,
                            isPlayingCurrent = playback.currentSong?.uniqueKey == song.uniqueKey,
                            isFavorite = song.uniqueKey in favoriteKeys,
                            batchMode = localBatchMode,
                            selected = song.uniqueKey in selectedLocalKeys,
                            onToggleSelect = {
                                selectedLocalKeys = if (song.uniqueKey in selectedLocalKeys) {
                                    selectedLocalKeys - song.uniqueKey
                                } else {
                                    selectedLocalKeys + song.uniqueKey
                                }
                            },
                            onClick = {
                                focus.clearFocus()
                                vm.playerController.playSong(song, filteredSongs)
                            },
                            onDownload = {},
                            onPlayNext = { vm.playerController.addToQueueNext(song) },
                            onToggleFavorite = { vm.repository.toggleFavorite(song) },
                            onAddToCollection = { vm.openAddToCollection(song) },
                            onSwitchSource = { vm.openSwitchSource(song) },
                            onDeleteLocalFile = { pendingDeleteLocalSongs = listOf(song) },
                        )
                    }
                }
            }

            DownloadsSectionTab.DOWNLOAD_TASKS -> {
                if (tasks.isEmpty()) {
                    item(key = "empty-downloads") {
                        MusicBrowseEmpty(
                            title = "还没有下载任务",
                            message = "在搜索或歌单里点下载，提前备好离线音乐。支持后台下载、断点续传和内嵌封面与歌词。",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) {
                            Button(
                                onClick = vm::openSearch,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("去搜索") }
                        }
                    }
                } else {
                    item(key = "download-filters") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(DownloadFilter.entries) { type ->
                                BrowseChoiceChip(
                                    label = "${type.label} ${counts.getValue(type)}",
                                    selected = filter == type,
                                    onClick = { filter = type },
                                )
                            }
                        }
                    }
                    if (waiting > 0) {
                        item(key = "waiting-network") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            ) {
                                Icon(Icons.Default.WifiOff, null, tint = colors.warning, modifier = Modifier.size(20.dp))
                                Text("$waiting 个任务等待网络恢复后继续", color = colors.warning, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (retries > 0 || tasks.any { !it.status.isActive }) {
                        item(key = "download-tools") {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            ) {
                                if (retries > 0) {
                                    FilledTonalButton(onClick = { vm.downloadManager.retryAllFailed() }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("全部重试 $retries")
                                    }
                                }
                                if (tasks.any { !it.status.isActive }) {
                                    TextButton(onClick = { confirmClear = true }) {
                                        Icon(Icons.Default.DeleteSweep, null, Modifier.size(20.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("清理记录")
                                    }
                                }
                            }
                        }
                    }
                    if (visible.isEmpty()) {
                        item(key = "empty-filter") {
                            MusicBrowseEmpty(
                                "暂无「${filter.label}」任务",
                                "",
                                modifier = Modifier.padding(horizontal = 16.dp),
                            ) {
                                TextButton(onClick = { filter = DownloadFilter.ALL }) { Text("显示全部任务") }
                            }
                        }
                    }
                    items(visible, key = { it.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            vm = vm,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val status = task.status
    val canRetry = DownloadFilter.RETRY.matches(status) || status == DownloadStatus.WAITING_NETWORK
    val statusColor = when {
        status == DownloadStatus.FAILED -> colors.error
        status == DownloadStatus.WAITING_NETWORK || status == DownloadStatus.COMPLETED_WITH_WARNING -> colors.warning
        status.isPlayable -> colors.positive
        status.isActive -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverArt(url = task.song.cover, modifier = Modifier.size(52.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.song.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(task.song.artist, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (status.isPlayable) {
                    FilledIconButton(
                        enabled = task.savedUri.isNotBlank(),
                        onClick = {
                            val localSong = task.asLocalSong()
                            vm.playerController.playSong(localSong, listOf(localSong))
                        },
                    ) { Icon(Icons.Default.PlayArrow, if (task.isPreview) "播放试听片段 ${task.song.name}" else "播放本地文件 ${task.song.name}") }
                } else if (canRetry) {
                    IconButton(onClick = { vm.downloadManager.retry(task.id) }) {
                        Icon(Icons.Default.Refresh, "重试 ${task.song.name}", tint = colors.primary)
                    }
                }
                if (status.isActive) {
                    IconButton(onClick = { vm.downloadManager.cancel(task.id) }) {
                        Icon(Icons.Default.Cancel, "取消下载 ${task.song.name}", tint = colors.onSurfaceVariant)
                    }
                } else {
                    IconButton(onClick = { vm.downloadManager.removeTask(task.id) }) {
                        Icon(Icons.Default.DeleteOutline, "移除记录 ${task.song.name}", tint = colors.onSurfaceVariant)
                    }
                }
            }
            if (status.isActive) {
                LinearProgressIndicator(
                    progress = { task.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = statusColor,
                    trackColor = colors.surfaceContainerHighest,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val switched = task.resolvedSource.isNotBlank() && task.resolvedSource != task.song.source
                if (switched) {
                    val fromLabel = task.song.sourceEnum().shortName
                    val toLabel = com.gomusicdl.android.model.MusicSource.fromId(task.resolvedSource)?.shortName
                        ?: task.resolvedSource
                    TagPill("$fromLabel → $toLabel", colors.primary)
                } else {
                    SourcePill(task.song.source)
                }
                if (task.isPreview) TagPill("试听片段", colors.warning)
                val qualityBadge = formatDownloadQualityBadge(task.ext, task.resolvedBitrate)
                if (qualityBadge.isNotBlank()) {
                    val isLossless = task.ext.lowercase() in setOf("flac", "wav") || task.resolvedBitrate >= 700
                    val isHigh = task.resolvedBitrate >= 280
                    val badgeColor = when {
                        isLossless -> colors.positive
                        isHigh -> colors.primary
                        else -> colors.secondary
                    }
                    TagPill(qualityBadge, badgeColor)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when {
                        status == DownloadStatus.FAILED || status == DownloadStatus.COMPLETED_WITH_WARNING ->
                            Icon(Icons.Default.ErrorOutline, null, tint = statusColor, modifier = Modifier.size(16.dp))
                        status.isPlayable -> Icon(Icons.Default.CheckCircle, null, tint = statusColor, modifier = Modifier.size(16.dp))
                    }
                    Text(status.label, color = statusColor, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (task.message.isNotBlank() && task.message != status.label) {
                Text(task.message, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (task.warning.isNotBlank()) {
                Text("提示：${task.warning}", style = MaterialTheme.typography.bodySmall, color = colors.warning)
            }
        }
    }
}

internal fun formatDownloadQualityBadge(ext: String, bitrateKbps: Int): String {
    val cleanExt = ext.trim().uppercase()
    if (cleanExt.isEmpty() && bitrateKbps <= 0) return ""
    val isLossless = cleanExt in setOf("FLAC", "WAV", "ALAC", "APE") || bitrateKbps >= 700
    val isHigh = bitrateKbps >= 280
    val brText = if (bitrateKbps > 0) "${bitrateKbps}k" else ""
    return when {
        isLossless && brText.isNotEmpty() -> "无损 ${cleanExt.ifEmpty { "FLAC" }} · $brText"
        isLossless -> "无损 ${cleanExt.ifEmpty { "FLAC" }}"
        isHigh && brText.isNotEmpty() -> "高品 ${cleanExt.ifEmpty { "MP3" }} · $brText"
        cleanExt.isNotEmpty() && brText.isNotEmpty() -> "$cleanExt · $brText"
        cleanExt.isNotEmpty() -> cleanExt
        else -> brText
    }
}
