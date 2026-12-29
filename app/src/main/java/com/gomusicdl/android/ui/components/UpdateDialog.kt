package com.gomusicdl.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gomusicdl.android.data.AppUpdater
import com.gomusicdl.android.data.UpdateStage
import com.gomusicdl.android.ui.AppUpdateUiState
import com.gomusicdl.android.ui.theme.positive
import com.gomusicdl.android.ui.theme.warning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppUpdateDialog(
    appName: String,
    state: AppUpdateUiState,
    onDismiss: () -> Unit,
    onRetryCheck: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onIgnoreVersion: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val release = state.latestRelease
    val showDirectInstall = state.hasUpdate && release?.hasDirectApk == true
    val hasDownloadedApk = state.downloadedApkPath.isNotBlank()
    val formattedNotes = remember(release?.releaseNotes) {
        AppUpdater.formatReleaseNotes(release?.releaseNotes.orEmpty())
    }

    InfoDialog(
        title = "关于 $appName",
        onDismiss = onDismiss,
        dismissible = !state.isDownloading && !state.isVerifyingInstall,
    ) {
        VersionSummary(state)
        when {
            state.isDownloading -> DownloadStatus(state)
            state.isVerifyingInstall -> {
                Text("正在校验安装包…", style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            state.downloadError.isNotBlank() -> Text(state.downloadError, color = colors.error, style = MaterialTheme.typography.bodyMedium)
            state.hasUpdate && hasDownloadedApk -> {
                Text(
                    text = if (state.awaitingInstallPermission) {
                        "安装包已就绪。请在系统设置中开启「允许安装未知应用」，返回后继续安装。"
                    } else {
                        "安装包已就绪。覆盖安装会保留本地歌单与设置。"
                    },
                    color = if (state.awaitingInstallPermission) colors.warning else colors.positive,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        val primary = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        when {
            state.isDownloading -> OutlinedButton(onClick = onCancelDownload, modifier = primary) {
                Text("取消更新")
            }
            state.isVerifyingInstall -> Unit
            showDirectInstall -> Button(
                onClick = if (hasDownloadedApk) onInstallDownloaded else onStartDownload,
                enabled = !state.isChecking,
                modifier = primary,
            ) {
                Icon(
                    imageVector = if (hasDownloadedApk) Icons.Default.InstallMobile else Icons.Default.Download,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        hasDownloadedApk -> "立即安装"
                        state.downloadError.isNotBlank() -> "重试下载"
                        else -> "立即更新"
                    },
                )
            }
            state.checkError.isNotBlank() -> Button(onClick = onRetryCheck, modifier = primary) {
                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("重试检查")
            }
            else -> Button(onClick = onOpenReleasePage, modifier = primary) { ReleasePageLabel() }
        }
        val releasePageIsPrimary = !state.isDownloading && !showDirectInstall && state.checkError.isBlank()
        if (!releasePageIsPrimary || state.hasUpdate) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            ) {
                if (!releasePageIsPrimary) {
                    TextButton(onClick = onOpenReleasePage) { ReleasePageLabel() }
                }
                if (!state.isBusy && state.hasUpdate) {
                    TextButton(onClick = onIgnoreVersion) { Text("忽略此版本", color = colors.onSurfaceVariant) }
                }
            }
        }
        if (state.hasUpdate && formattedNotes.isNotBlank()) {
            HorizontalDivider()
            Text("更新内容", style = MaterialTheme.typography.titleMedium)
            Text(formattedNotes, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReleasePageLabel() {
    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text("打开发布页")
}

@Composable
private fun VersionSummary(state: AppUpdateUiState) {
    val colors = MaterialTheme.colorScheme
    val release = state.latestRelease
    val currentTag = AppUpdater.displayVersionTag(state.currentVersion)
    Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("当前版本 $currentTag", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            when {
                state.isChecking -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("正在检查 GitHub 最新版本…", style = MaterialTheme.typography.bodyMedium)
                }
                state.checkError.isNotBlank() -> Text(state.checkError, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                release != null && state.hasUpdate -> {
                    Text("发现新版本 ${release.displayTag}", style = MaterialTheme.typography.titleLarge, color = colors.primary)
                    val size = AppUpdater.formatBytes(release.apkSizeBytes)
                    val usingDelta = state.downloadStage == UpdateStage.PATCH || state.downloadStage == UpdateStage.APPLYING
                    val delta = release.delta?.takeIf {
                        release.hasDirectApk && state.downloadedApkPath.isBlank() && (!state.isDownloading || usingDelta)
                    }
                    Text(
                        when {
                            delta != null -> {
                                val patchSize = AppUpdater.formatBytes(delta.sizeBytes).ifBlank { "大小未知" }
                                "增量包 $patchSize · 完整包 ${size.ifBlank { "大小未知" }}"
                            }
                            size.isNotBlank() -> "GitHub 发布 · 完整包 $size"
                            else -> "GitHub 发布"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    if (delta != null && !state.isDownloading) {
                        Text(
                            "优先下载增量包。若增量更新失败，将自动下载完整包。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                release != null -> {
                    Text("GitHub 最新版本 ${release.displayTag}", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.CheckCircle, null, tint = colors.positive, modifier = Modifier.size(20.dp))
                        Text("当前已是最新版本", style = MaterialTheme.typography.titleSmall, color = colors.positive)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadStatus(state: AppUpdateUiState) {
    val downloaded = AppUpdater.formatBytes(state.downloadBytes)
    val status = when (state.downloadStage) {
        UpdateStage.PATCH -> "正在下载增量包"
        UpdateStage.APPLYING -> "正在合成并校验安装包"
        UpdateStage.FALLBACK -> "增量更新失败，已改为下载完整包"
        UpdateStage.FULL -> "正在下载完整包"
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.downloadStage == UpdateStage.APPLYING) {
            Text("$status…", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else if (state.downloadTotalBytes > 0L) {
            val progress = state.downloadProgress.coerceIn(0f, 1f)
            val total = AppUpdater.formatBytes(state.downloadTotalBytes)
            Text("$status · ${(progress * 100f).toInt()}%", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text(
                "${downloaded.ifBlank { "0 KB" }} / $total",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                if (downloaded.isBlank()) "$status…" else "$status · 已下载 $downloaded",
                style = MaterialTheme.typography.titleSmall,
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosticLogViewerDialog(
    reportText: String,
    onDismiss: () -> Unit,
    onCopyAll: () -> Unit,
    onShareFile: () -> Unit,
    onClearLogs: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val lines = remember(reportText) { reportText.ifBlank { "暂无诊断记录" }.lines() }
    InfoDialog(title = "诊断日志", onDismiss = onDismiss) {
        Text("运行与崩溃记录已自动脱敏。", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(onClick = onShareFile, modifier = Modifier.heightIn(min = 48.dp)) { Text("导出分享") }
            FilledTonalButton(onClick = onCopyAll, modifier = Modifier.heightIn(min = 48.dp)) { Text("复制全部") }
            TextButton(onClick = onClearLogs) { Text("清空", color = colors.error) }
        }
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            LazyColumn(modifier = Modifier.heightIn(max = 380.dp), contentPadding = PaddingValues(12.dp)) {
                items(lines) { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoDialog(
    title: String,
    onDismiss: () -> Unit,
    dismissible: Boolean = true,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = dismissible,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PaceHeader(title) {
                    if (dismissible) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                    }
                }
                content()
            }
        }
    }
}
