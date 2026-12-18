package com.gomusicdl.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gomusicdl.android.data.AppUpdater
import com.gomusicdl.android.ui.AppUpdateUiState
import java.io.File
import java.util.Locale

private val UpdateGreenLight = Color(0xFF39A96B)
private val UpdateGreenTextLight = Color(0xFF1F7A4D)
private val UpdateGreenDark = Color(0xFF34B371)
private val UpdateGreenTextDark = Color(0xFF6EE7A8)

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
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val accentGreen = if (isDark) UpdateGreenDark else UpdateGreenLight
    val accentGreenText = if (isDark) UpdateGreenTextDark else UpdateGreenTextLight
    val softCloseBg = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        Color(0xFFEEF4FA)
    }
    val softCloseFg = if (isDark) {
        MaterialTheme.colorScheme.onSurface
    } else {
        Color(0xFF1F3A52)
    }

    val currentTag = AppUpdater.displayVersionTag(state.currentVersion)
    val release = state.latestRelease
    val hasDownloadedApk = remember(state.downloadedApkPath) {
        state.downloadedApkPath.isNotBlank() && File(state.downloadedApkPath).let { it.exists() && it.length() > 1024L }
    }
    val formattedNotes = remember(release?.releaseNotes) {
        AppUpdater.formatReleaseNotes(release?.releaseNotes.orEmpty())
    }

    Dialog(
        onDismissRequest = {
            if (!state.isDownloading) onDismiss()
        },
        properties = DialogProperties(
            dismissOnBackPress = !state.isDownloading,
            dismissOnClickOutside = !state.isDownloading,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header: "关于 Go Music v1.6.3"
                Text(
                    text = "关于 $appName $currentTag",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                // Version comparison line
                when {
                    state.isChecking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 4.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.2.dp,
                                color = accentGreen,
                            )
                            Text(
                                text = "当前版本 $currentTag，正在检查 GitHub 最新版本...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    state.checkError.isNotBlank() -> {
                        Text(
                            text = "当前版本 $currentTag",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = state.checkError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    release != null -> {
                        Text(
                            text = "当前版本 $currentTag，GitHub 最新版本 ${release.displayTag}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.hasUpdate) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "发现新版本 ${release.displayTag}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentGreenText,
                                )
                                val sizeText = AppUpdater.formatBytes(release.apkSizeBytes)
                                if (sizeText.isNotBlank()) {
                                    TagPill(sizeText, accentGreen)
                                }
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = accentGreenText,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "当前已是最新版本",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = accentGreenText,
                                )
                            }
                        }
                    }
                }

                // Release notes preview when a newer version is found
                if (state.hasUpdate && formattedNotes.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 170.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "更新内容",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = formattedNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }

                // Download progress / ready / error block
                if (state.isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (state.downloadTotalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { state.downloadProgress },
                                modifier = Modifier.fillMaxWidth(),
                                color = accentGreen,
                            )
                            val pct = (state.downloadProgress * 100f).toInt().coerceIn(0, 100)
                            Text(
                                text = "正在下载安装包：${AppUpdater.formatBytes(state.downloadBytes)} / ${AppUpdater.formatBytes(state.downloadTotalBytes)} ($pct%)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = accentGreen,
                            )
                            val downloaded = AppUpdater.formatBytes(state.downloadBytes)
                            Text(
                                text = if (downloaded.isNotBlank()) "正在下载安装包：$downloaded..." else "正在连接 GitHub 下载安装包...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else if (state.downloadError.isNotBlank()) {
                    Text(
                        text = state.downloadError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (state.hasUpdate && hasDownloadedApk) {
                    Text(
                        text = if (state.awaitingInstallPermission) {
                            "安装包已下载完成，请在系统设置开启「允许安装未知应用」后点击安装。"
                        } else {
                            "安装包已校验就绪，点击「立即安装」可直接覆盖升级（保留本地歌单与设置）。"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = accentGreenText,
                    )
                }

                Spacer(Modifier.height(4.dp))

                // Pill buttons matching go-music-dl visual design + Android direct install
                val pillShape = RoundedCornerShape(999.dp)
                val showDirectInstall = state.hasUpdate && release?.hasDirectApk == true

                if (state.isDownloading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = onCancelDownload,
                            shape = pillShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = softCloseBg,
                                contentColor = softCloseFg,
                            ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                        ) {
                            Text("取消下载", fontWeight = FontWeight.Medium)
                        }
                        OutlinedButton(
                            onClick = onOpenReleasePage,
                            shape = pillShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("打开发布页")
                        }
                    }
                } else if (showDirectInstall) {
                    // Primary row: 关闭 + 立即更新/立即安装
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = onDismiss,
                            shape = pillShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = softCloseBg,
                                contentColor = softCloseFg,
                            ),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 11.dp),
                        ) {
                            Text("关闭", fontWeight = FontWeight.Medium)
                        }
                        Button(
                            onClick = if (hasDownloadedApk) onInstallDownloaded else onStartDownload,
                            shape = pillShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentGreen,
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 11.dp),
                        ) {
                            Icon(
                                imageVector = if (hasDownloadedApk) Icons.Default.InstallMobile else Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when {
                                    hasDownloadedApk -> "立即安装"
                                    state.downloadError.isNotBlank() -> "重试下载"
                                    else -> "立即更新"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    // Secondary row: 打开发布页 + 忽略此版本
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onOpenReleasePage) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("打开发布页", fontSize = 13.sp)
                        }
                        TextButton(onClick = onIgnoreVersion) {
                            Text(
                                "忽略此版本",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    // Exact screenshot pill pair: [关闭]  [↗ 打开发布页] (or [重试] on error)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = onDismiss,
                            shape = pillShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = softCloseBg,
                                contentColor = softCloseFg,
                            ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 11.dp),
                        ) {
                            Text("关闭", fontWeight = FontWeight.Medium)
                        }
                        if (state.checkError.isNotBlank()) {
                            FilledTonalButton(
                                onClick = onRetryCheck,
                                shape = pillShape,
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
                            ) {
                                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("重试")
                            }
                        }
                        Button(
                            onClick = onOpenReleasePage,
                            shape = pillShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentGreen,
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("打开发布页", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (state.hasUpdate) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            TextButton(onClick = onIgnoreVersion) {
                                Text(
                                    "忽略此版本",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DiagnosticLogViewerDialog(
    reportText: String,
    onDismiss: () -> Unit,
    onCopyAll: () -> Unit,
    onShareFile: () -> Unit,
    onClearLogs: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 14.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "运行诊断与崩溃日志（已自动脱敏）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 380.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = reportText.ifBlank { "(暂无诊断记录)" },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onClearLogs,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("清空", fontSize = 12.sp)
                    }
                    FilledTonalButton(
                        onClick = onCopyAll,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("复制全部", fontSize = 12.sp)
                    }
                    Button(
                        onClick = onShareFile,
                        modifier = Modifier.weight(1.1f),
                    ) {
                        Text("导出分享", fontSize = 12.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            }
        }
    }
}
