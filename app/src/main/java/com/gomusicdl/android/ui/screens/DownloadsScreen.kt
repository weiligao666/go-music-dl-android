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
fun DownloadsScreen(
    tasks: List<DownloadTask>,
    vm: AppViewModel,
) {
    val activeCount = tasks.count { it.status.requiresForegroundService }
    val waitingCount = tasks.count { it.status == DownloadStatus.WAITING_NETWORK }
    val failedCount = tasks.count { it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED }
    val doneCount = tasks.count { it.status.isPlayable }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("下载管理", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = if (tasks.isEmpty()) "支持后台流式下载、弱网自动断点续传、内嵌封面与歌词"
                    else buildString {
                        append("进行中 $activeCount")
                        if (waitingCount > 0) append(" · 等待网络 $waitingCount")
                        append(" · 已完成 $doneCount · 失败/取消 $failedCount")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (failedCount > 0 || waitingCount > 0) {
                TextButton(onClick = { vm.downloadManager.retryAllFailed() }) {
                    Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(if (failedCount > 0) "重试失败" else "立即重试", fontSize = 12.sp)
                }
            }
            if (tasks.any { !it.status.isActive }) {
                TextButton(onClick = { vm.downloadManager.clearFinished() }) {
                    Icon(Icons.Default.DeleteSweep, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("清理记录", fontSize = 12.sp)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp)

        if (tasks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无下载任务，在搜索或歌单页点击下载即可添加", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return
        }

        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(tasks, key = { it.id }) { task ->
                DownloadTaskCard(task = task, vm = vm)
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(task: DownloadTask, vm: AppViewModel) {
    val active = task.status.isActive
    Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverArt(url = task.song.cover, modifier = Modifier.size(44.dp), cornerRadius = 8)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(task.song.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SourcePill(task.song.source)
                        if (task.ext.isNotBlank()) TagPill(task.ext.uppercase(), MaterialTheme.colorScheme.secondary)
                        Text(task.song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                when {
                    task.status.isPlayable -> {
                        IconButton(onClick = {
                            if (task.savedUri.isNotBlank()) {
                                val localSong = task.song.copy(isLocal = true, localUri = task.savedUri, ext = task.ext)
                                vm.playerController.playSong(localSong, listOf(localSong))
                            }
                        }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "播放本地文件", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { vm.downloadManager.removeTask(task.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "移除记录", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                    task.status == DownloadStatus.WAITING_NETWORK -> {
                        IconButton(onClick = { vm.downloadManager.retry(task.id) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "立即重试")
                        }
                        IconButton(onClick = { vm.downloadManager.cancel(task.id) }) {
                            Icon(Icons.Default.Cancel, contentDescription = "取消")
                        }
                    }
                    task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELLED -> {
                        IconButton(onClick = { vm.downloadManager.retry(task.id) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "重试")
                        }
                        IconButton(onClick = { vm.downloadManager.removeTask(task.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "移除记录", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                    else -> {
                        IconButton(onClick = { vm.downloadManager.cancel(task.id) }) {
                            Icon(Icons.Default.Cancel, contentDescription = "取消")
                        }
                    }
                }
            }

            if (active) {
                LinearProgressIndicator(
                    progress = { task.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                val icon = when {
                    task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.SKIPPED -> Icons.Default.CheckCircle
                    task.status == DownloadStatus.FAILED -> Icons.Default.ErrorOutline
                    else -> null
                }
                if (icon != null) {
                    Icon(
                        icon,
                        null,
                        tint = if (task.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else Color(0xFF16A34A),
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = "${task.status.label} · ${task.message}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (task.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            if (task.warning.isNotBlank()) {
                Text("提示：${task.warning}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFD97706))
            }
        }
    }
}

