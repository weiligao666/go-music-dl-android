package com.gomusicdl.android.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.components.BrowseChoiceChip
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.MusicBrowseEmpty
import com.gomusicdl.android.ui.components.PaceHeader
import com.gomusicdl.android.ui.components.SourcePill
import com.gomusicdl.android.ui.components.TagPill
import com.gomusicdl.android.ui.theme.positive
import com.gomusicdl.android.ui.theme.warning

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
fun DownloadsScreen(tasks: List<DownloadTask>, vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    var filter by rememberSaveable { mutableStateOf(DownloadFilter.ALL) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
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
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "download-title") { PaceHeader("下载管理") }
        if (tasks.isEmpty()) {
            item(key = "empty-downloads") {
                MusicBrowseEmpty(
                    title = "还没有下载任务",
                    message = "在搜索或歌单里点下载，提前备好离线音乐。支持后台下载、断点续传和内嵌封面与歌词。",
                ) {
                    Button(
                        onClick = vm::openSearch,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("去搜索") }
                }
            }
            return@LazyColumn
        }
        item(key = "download-filters") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.WifiOff, null, tint = colors.warning, modifier = Modifier.size(20.dp))
                    Text("$waiting 个任务等待网络恢复后继续", color = colors.warning, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (retries > 0 || tasks.any { !it.status.isActive }) {
            item(key = "download-tools") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                MusicBrowseEmpty("暂无「${filter.label}」任务", "") {
                    TextButton(onClick = { filter = DownloadFilter.ALL }) { Text("显示全部任务") }
                }
            }
        }
        items(visible, key = { it.id }) { task -> DownloadTaskCard(task, vm) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadTaskCard(task: DownloadTask, vm: AppViewModel) {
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
    Surface(shape = MaterialTheme.shapes.large, color = colors.surface) {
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
                            val localSong = task.song.copy(isLocal = true, localUri = task.savedUri, ext = task.ext)
                            vm.playerController.playSong(localSong, listOf(localSong))
                        },
                    ) { Icon(Icons.Default.PlayArrow, "播放本地文件 ${task.song.name}") }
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
