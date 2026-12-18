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
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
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
import androidx.compose.material.icons.automirrored.filled.QueueMusic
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


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    cookies: Map<String, String>,
    audioCacheBytes: Long,
    lastWebDavBackupMs: Long,
    isBackupBusy: Boolean,
    overlayAllowed: Boolean,
    notificationsAllowed: Boolean,
    ignoringBatteryOptimizations: Boolean,
    activeLauncherIcon: AppIconPreset,
    updateState: AppUpdateUiState,
    diagnosticSummary: DiagnosticSummary,
    onOpenLyricsPermission: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSetDesktopLyrics: (Boolean) -> Unit,
    onPickCustomSplash: () -> Unit,
    onPreviewSplash: () -> Unit,
    onWebLogin: (MusicSource) -> Unit,
    onExportBackupJson: (Boolean) -> Unit,
    onImportBackupJson: () -> Unit,
    onImportM3u8: () -> Unit,
    vm: AppViewModel,
) {
    val overlay by DesktopLyricsService.overlayState.collectAsStateWithLifecycle()
    var cookieEditSource by remember { mutableStateOf<MusicSource?>(null) }
    var cookieInput by remember { mutableStateOf("") }
    var includeSensitiveInBackup by remember { mutableStateOf(false) }

    cookieEditSource?.let { src ->
        AlertDialog(
            onDismissRequest = { cookieEditSource = null },
            title = { Text("${src.displayName} Cookie 设置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (src.cookieHint.isNotBlank()) {
                        Text(src.cookieHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedTextField(
                        value = cookieInput,
                        onValueChange = { cookieInput = it },
                        label = { Text("粘贴完整 Cookie") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.saveCookie(src.id, cookieInput)
                    cookieEditSource = null
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (!cookies[src.id].isNullOrBlank()) {
                        TextButton(onClick = {
                            vm.saveCookie(src.id, "")
                            cookieEditSource = null
                        }) { Text("清除", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { cookieEditSource = null }) { Text("取消") }
                }
            },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Text("账号与设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("桌面歌词与后台保活权限", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("悬浮窗：${if (overlayAllowed) "已允许" else "未允许"} · 通知：${if (notificationsAllowed) "已允许" else "未允许（可选）"}",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("省电策略：${if (ignoringBatteryOptimizations) "已设无限制" else "受系统省电限制（建议改为无限制）"}",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("只需开启悬浮窗就能在媒体卡片用「词」控歌词；小米／澎湃 OS 建议把省电策略设为「无限制」，减少锁屏断播与歌词被回收。",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!overlayAllowed) {
                            Button(onClick = { onOpenLyricsPermission(true) }) { Text("设置悬浮窗权限") }
                        } else {
                            OutlinedButton(onClick = { onOpenLyricsPermission(false) }) { Text("权限与帮助") }
                        }
                        if (!ignoringBatteryOptimizations) {
                            Button(onClick = onOpenBatterySettings) { Text("关闭省电限制") }
                        } else {
                            OutlinedButton(onClick = onOpenBatterySettings) { Text("省电设置") }
                        }
                    }
                }
            }
        }

        // 0.5 App Display Name, Icon & Launch Splash Cover Customization
        item {
            val hasCustomSplash = remember(settings.customSplashPath) {
                settings.customSplashPath.isNotBlank() && File(settings.customSplashPath).let { it.exists() && it.length() > 0L }
            }
            val pendingIconSwitch = settings.appIconPreset != activeLauncherIcon
            var appNameInput by remember(settings.customAppName) { mutableStateOf(settings.customAppName) }
            val previewAppName = AppAppearanceManager.resolveEffectiveAppName(appNameInput)

            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("名称、图标与启动封面", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "自定义软件显示名与桌面快捷方式，支持内置套系与启动封面搭配",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Custom App Display Name & Pinned Custom-Named Desktop Icon
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("软件显示名称（任意输入）", style = MaterialTheme.typography.labelLarge)
                        OutlinedTextField(
                            value = appNameInput,
                            onValueChange = { next ->
                                appNameInput = next.take(AppAppearanceManager.MAX_APP_NAME_LENGTH)
                            },
                            label = { Text("自定义名称（留空默认 Go Music）") },
                            placeholder = { Text(AppSettings.DEFAULT_APP_NAME) },
                            singleLine = true,
                            trailingIcon = {
                                if (appNameInput.isNotEmpty()) {
                                    IconButton(onClick = { appNameInput = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = "清空输入")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val applied = vm.setCustomAppName(appNameInput)
                                    appNameInput = if (applied == AppSettings.DEFAULT_APP_NAME) "" else applied
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("应用改名", fontSize = 13.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    appNameInput = ""
                                    vm.resetCustomAppName()
                                },
                                enabled = settings.customAppName.isNotBlank() || appNameInput.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("恢复默认", fontSize = 13.sp)
                            }
                        }
                        Button(
                            onClick = { vm.createCustomDesktopShortcut(appNameInput) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("一键生成「$previewAppName」桌面图标", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            text = "应用后立即更新软件内名称与后台多任务卡片标题；点上方按钮可在桌面添加当前图标 + 自定义名称的新启动图标。安装包默认名保持 Go Music。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp)

                    // One-tap preset bundles (Icon + Animated Splash together)
                    Text("一键套系（图标 + 启动动图）", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AppearancePresetBundleCard(
                            title = "猫耳少女",
                            subtitle = "默认套系",
                            previewRes = R.drawable.ic_preview_girl,
                            selected = settings.appIconPreset == AppIconPreset.GIRL &&
                                settings.splashCoverMode == SplashCoverMode.GIRL,
                            onClick = { vm.selectAppearanceBundle(AppIconPreset.GIRL) },
                            modifier = Modifier.weight(1f),
                        )
                        AppearancePresetBundleCard(
                            title = "猫耳少年",
                            subtitle = "异瞳少年",
                            previewRes = R.drawable.ic_preview_boy,
                            selected = settings.appIconPreset == AppIconPreset.BOY &&
                                settings.splashCoverMode == SplashCoverMode.BOY,
                            onClick = { vm.selectAppearanceBundle(AppIconPreset.BOY) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp)

                    // Independent Desktop Icon selector
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("桌面图标（单独切换）", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppIconPreset.entries.forEach { preset ->
                                val selected = settings.appIconPreset == preset
                                val previewRes = when (preset) {
                                    AppIconPreset.GIRL -> R.drawable.ic_preview_girl
                                    AppIconPreset.BOY -> R.drawable.ic_preview_boy
                                    AppIconPreset.CLASSIC -> R.drawable.ic_preview_classic
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = BorderStroke(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { vm.selectAppIcon(preset) },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Image(
                                            painter = painterResource(id = previewRes),
                                            contentDescription = preset.label,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(11.dp)),
                                        )
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = if (pendingIconSwitch) {
                                "已选「${settings.appIconPreset.label}」，返回桌面后自动切换图标（系统桌面约 2～5 秒刷新）"
                            } else {
                                "当前桌面图标：${activeLauncherIcon.label}（Android 桌面图标仅支持内置预设）"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (pendingIconSwitch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Independent Launch Splash Cover selector (presets + custom gallery)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("启动封面（单独切换 / 相册自选）", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SplashCoverMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.splashCoverMode == mode,
                                    onClick = {
                                        if (mode == SplashCoverMode.CUSTOM && !hasCustomSplash) {
                                            onPickCustomSplash()
                                        } else {
                                            vm.selectSplashCover(mode)
                                        }
                                    },
                                    label = { Text(mode.label) },
                                )
                            }
                        }

                        if (hasCustomSplash) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AsyncImage(
                                        model = File(settings.customSplashPath),
                                        contentDescription = "自定义启动封面预览",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(width = 40.dp, height = 62.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (settings.splashCoverMode == SplashCoverMode.CUSTOM) "当前使用相册自选封面" else "已保存相册封面（未启用）",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "支持静态图片与动态 WebP / GIF",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(onClick = vm::clearCustomSplash) {
                                        Text("清除", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onPickCustomSplash,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (hasCustomSplash) "更换相册封面" else "相册选封面", fontSize = 13.sp)
                            }
                            FilledTonalButton(
                                onClick = onPreviewSplash,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("预览开屏", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // 1. Account & WebView Login Center
        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("多平台账号登录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "点击「登录」在应用内打开官方页面（支持手机验证码 / 密码 / QQ 微信快捷授权），成功后自动保存登录态；不登录也可用基础曲库。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MusicSource.onlineSources.forEach { src ->
                        val loggedIn = !cookies[src.id].isNullOrBlank()
                        var menuExpanded by remember(src.id) { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SourcePill(src.id)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(src.displayName, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(
                                    text = if (loggedIn) "已登录（点击右侧可重登或退出）" else "未登录（免登录可用基础曲库）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (loggedIn) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            if (loggedIn) {
                                OutlinedButton(
                                    onClick = { onWebLogin(src) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("重登", fontSize = 12.sp)
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = { onWebLogin(src) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Login, null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("登录", fontSize = 12.sp)
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "${src.displayName}更多登录方式", modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                ) {
                                    if (src.supportsQrLogin) {
                                        DropdownMenuItem(
                                            text = { Text("扫码登录") },
                                            leadingIcon = { Icon(Icons.Default.QrCode2, null, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                menuExpanded = false
                                                vm.startQrLogin(src)
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("手动设置 Cookie") },
                                        leadingIcon = { Icon(Icons.Default.Key, null, modifier = Modifier.size(18.dp)) },
                                        onClick = {
                                            menuExpanded = false
                                            cookieInput = cookies[src.id].orEmpty()
                                            cookieEditSource = src
                                        },
                                    )
                                    if (loggedIn) {
                                        DropdownMenuItem(
                                            text = { Text("退出登录", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.Logout,
                                                    null,
                                                    modifier = Modifier.size(18.dp),
                                                    tint = MaterialTheme.colorScheme.error,
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                vm.saveCookie(src.id, "")
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1.5 Surround Audio 5.1, Equalizer, Volume Leveling & Smooth Fade
        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("沉浸环绕声与均衡器音效", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = when {
                                    settings.surroundEnabled && settings.eqEnabled ->
                                        "5.1 环绕 (${settings.surroundPreset.label} ${settings.normalizedSurroundStrength}%) · EQ ${settings.eqPreset.label}"
                                    settings.surroundEnabled ->
                                        "沉浸环绕声已开启 · ${settings.surroundPreset.label}（强度 ${settings.normalizedSurroundStrength}%）"
                                    settings.eqEnabled ->
                                        "EQ 已开启 · ${settings.eqPreset.label}（重低音 ${settings.bassBoostStrength / 10}%）"
                                    else -> "免 VIP 本地实时 5.1 沉浸环绕声、多段均衡器、音量均衡与淡入淡出"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { vm.setShowSurroundSheet(true) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("5.1 声场", fontSize = 12.sp)
                            }
                            FilledTonalButton(
                                onClick = { vm.setShowEqualizerSheet(true) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("均衡器", fontSize = 12.sp)
                            }
                        }
                    }
                    SettingSwitchRow(
                        title = "沉浸环绕声 Surround Audio（最高 5.1 声道）",
                        subtitle = "12 平台与本地歌曲通用，实时中置人声锁定 + 前后环绕声场与 .1 低音增强",
                        checked = settings.surroundEnabled,
                        onCheckedChange = vm::setSurroundEnabled,
                    )
                    SettingSwitchRow(
                        title = "启用多段均衡器 (EQ)",
                        subtitle = "支持流行/人声/重低音/摇滚/ACG/古典/爵士及 5 段自定义曲线",
                        checked = settings.eqEnabled,
                        onCheckedChange = vm::setEqEnabled,
                    )
                    SettingSwitchRow(
                        title = "跨平台音量均衡（防忽大忽小）",
                        subtitle = "动态柔化老歌/新歌与跨平台响度落差，峰值限幅防爆音",
                        checked = settings.volumeLevelingEnabled,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(volumeLevelingEnabled = c) } },
                    )
                    SettingSwitchRow(
                        title = "暂停 / 恢复 / 切歌平滑淡入淡出",
                        subtitle = "消除硬切突兀感，定时结束前 10 秒同步渐弱",
                        checked = settings.smoothFadeEnabled,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(smoothFadeEnabled = c) } },
                    )
                    Text("曲间平滑淡出 / 淡入过渡", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppSettings.CROSSFADE_OPTIONS_SEC.forEach { sec ->
                            FilterChip(
                                selected = settings.crossfadeDurationSec == sec,
                                onClick = { vm.updateSettings { it.copy(crossfadeDurationSec = sec) } },
                                label = { Text(if (sec == 0) "关闭" else "${sec}秒", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // 2. Audio Quality, Offline & Download
        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("音质、离线与下载设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    SettingSwitchRow(
                        title = "已下载歌曲自动优先本地离线播放",
                        subtitle = "播放在线歌单时优先命中本机已下载音频，地铁/弱网真离线零流量秒播",
                        checked = settings.preferLocalDownloadedPlayback,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(preferLocalDownloadedPlayback = c) } },
                    )
                    SettingSwitchRow(
                        title = "Wi-Fi / 移动网络播放音质分离",
                        subtitle = "Wi-Fi 下畅享母带无损，移动流量下自动省流量播放",
                        checked = settings.separateNetworkQuality,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(separateNetworkQuality = c) } },
                    )
                    if (settings.separateNetworkQuality) {
                        Text("Wi-Fi 下试听音质", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AudioQuality.userSelectable.forEach { q ->
                                FilterChip(
                                    selected = settings.wifiPlayQuality == q,
                                    onClick = { vm.updateSettings { it.copy(wifiPlayQuality = q) } },
                                    label = { Text(q.label.take(6), fontSize = 11.sp) },
                                )
                            }
                        }
                        Text("移动网络（流量）下试听音质", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AudioQuality.userSelectable.forEach { q ->
                                FilterChip(
                                    selected = settings.cellularPlayQuality == q,
                                    onClick = { vm.updateSettings { it.copy(cellularPlayQuality = q) } },
                                    label = { Text(q.label.take(6), fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                    SettingSwitchRow(
                        title = "仅在 Wi-Fi 下允许下载",
                        subtitle = "处于移动网络时阻止发起音频下载，避免无损大文件误耗流量",
                        checked = settings.wifiOnlyDownload,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(wifiOnlyDownload = c) } },
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                    Text("默认下载与未分离时的音质偏好", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val firstRow = listOf(AudioQuality.AUTO, AudioQuality.MASTER, AudioQuality.HIRES, AudioQuality.LOSSLESS)
                        firstRow.forEach { q ->
                            FilterChip(
                                selected = settings.defaultQuality == q,
                                onClick = { vm.updateSettings { it.copy(defaultQuality = q) } },
                                label = { Text(q.label.take(4), fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val secondRow = listOf(AudioQuality.HIGH, AudioQuality.HIGHER, AudioQuality.STANDARD, AudioQuality.LOW)
                        secondRow.forEach { q ->
                            FilterChip(
                                selected = settings.defaultQuality == q,
                                onClick = { vm.updateSettings { it.copy(defaultQuality = q) } },
                                label = { Text(q.label.take(4), fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    OutlinedTextField(
                        value = settings.filenameTemplate,
                        onValueChange = { v -> vm.updateSettings { it.copy(filenameTemplate = v) } },
                        label = { Text("下载文件命名模板") },
                        supportingText = { Text("可用变量：{artist} {name} {album} {source}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("保存目录", style = MaterialTheme.typography.labelLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DownloadDirMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.downloadDirMode == mode,
                                onClick = { vm.updateSettings { it.copy(downloadDirMode = mode) } },
                                label = { Text(mode.label, fontSize = 12.sp) },
                            )
                        }
                    }

                    SettingSwitchRow(
                        title = "内嵌高清专辑封面与歌曲标签",
                        subtitle = "原生写入 MP3 (ID3v2) / FLAC (Vorbis+封面) / M4A 标签与内嵌歌词",
                        checked = settings.embedMetadata,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(embedMetadata = c) } },
                    )
                    SettingSwitchRow(
                        title = "同名音频已存在时自动跳过",
                        subtitle = "批量下载歌单时避免重复下载本地已有文件",
                        checked = settings.skipExistingFiles,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(skipExistingFiles = c) } },
                    )
                    SettingSwitchRow(
                        title = "自动跨平台换源",
                        subtitle = "当当前平台无版权或仅限试听时，自动从其他可用平台匹配完整音频",
                        checked = settings.autoSwitchSource,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(autoSwitchSource = c) } },
                    )
                    SettingSwitchRow(
                        title = "下载时同步导出 .lrc 歌词文件",
                        subtitle = "自动获取逐字/双语歌词并导出标准 LRC 文件",
                        checked = settings.exportLyricsLrc,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(exportLyricsLrc = c) } },
                    )
                    SettingSwitchRow(
                        title = "过滤短音频 (<45秒)",
                        subtitle = "搜索结果中隐藏铃声或试听片段",
                        checked = settings.filterShortTracks,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(filterShortTracks = c) } },
                    )
                    SettingSwitchRow(
                        title = "过滤特定版本关键词",
                        subtitle = "屏蔽 Live / Remix / DJ / 伴奏等非原版结果",
                        checked = settings.filterVersionKeywords,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(filterVersionKeywords = c) } },
                    )
                    if (settings.filterVersionKeywords) {
                        OutlinedTextField(
                            value = settings.versionFilterKeywords,
                            onValueChange = { v -> vm.updateSettings { it.copy(versionFilterKeywords = v) } },
                            label = { Text("过滤关键词（逗号分隔）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Text("同时下载任务数：${settings.maxConcurrentDownloads}", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.maxConcurrentDownloads.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(maxConcurrentDownloads = v.toInt().coerceIn(1, 5)) } },
                        valueRange = 1f..5f,
                        steps = 3,
                    )
                }
            }
        }

        // 3. Appearance & Desktop Floating Lyrics
        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("桌面歌词样式",  style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    SettingSwitchRow(
                        title = "开启手机桌面悬浮歌词",
                        subtitle = when {
                            !settings.desktopLyricsEnabled -> "媒体卡片点「词」按 显示→锁定→解锁→关闭 循环"
                            overlay == LyricsOverlayState.ATTACHED -> "悬浮窗已挂载，轻点可展开控制栏"
                            overlay == LyricsOverlayState.STARTING -> "正在显示桌面歌词…"
                            else -> "悬浮窗未挂载，可重试显示或关闭开关"
                        },
                        checked = settings.desktopLyricsEnabled,
                        onCheckedChange = onSetDesktopLyrics,
                    )
                    if (settings.desktopLyricsEnabled) {
                        if (overlay == LyricsOverlayState.FAILED || overlay == LyricsOverlayState.DETACHED) {
                            OutlinedButton(onClick = { onSetDesktopLyrics(true) }) { Text("重试显示桌面歌词") }
                        }
                        SettingSwitchRow(
                            title = "锁定桌面歌词位置",
                            subtitle = "开启后触摸穿透；下拉通知栏点媒体卡片「词」先解锁，再点一次关闭歌词",
                            checked = settings.desktopLyricsLocked,
                            onCheckedChange = { c -> vm.updateSettings { it.copy(desktopLyricsLocked = c) } },
                        )
                    }
                    SettingSwitchRow(
                        title = "开启双行桌面歌词",
                        subtitle = "第二行显示翻译、罗马音，或在无译文时自动预览下一句歌词",
                        checked = settings.desktopLyricsShowTranslation,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(desktopLyricsShowTranslation = c) } },
                    )
                    if (settings.desktopLyricsShowTranslation) {
                        Text("第二行优先显示内容（无译文/罗马音时自动显示下一句）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            LyricSecondaryMode.entries.forEach { mode ->
                                val chipLabel = when (mode) {
                                    LyricSecondaryMode.OFF -> "仅下一句"
                                    LyricSecondaryMode.TRANSLATION -> "优先翻译"
                                    LyricSecondaryMode.ROMAJI -> "优先罗马音"
                                    LyricSecondaryMode.BOTH -> "译文 + 罗马音"
                                }
                                FilterChip(
                                    selected = settings.desktopLyricsSecondaryMode == mode,
                                    onClick = {
                                        vm.updateSettings {
                                            it.copy(
                                                desktopLyricsShowTranslation = true,
                                                desktopLyricsSecondaryMode = mode,
                                            )
                                        }
                                    },
                                    label = { Text(chipLabel, fontSize = 12.sp) },
                                )
                            }
                        }
                    }
                    Text("桌面歌词字号：${settings.desktopLyricsFontSizeSp} sp", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.desktopLyricsFontSizeSp.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(desktopLyricsFontSizeSp = v.toInt().coerceIn(14, 32)) } },
                        valueRange = 14f..32f,
                    )
                    Text("桌面歌词高亮配色", style = MaterialTheme.typography.bodyMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DesktopLyricsService.PRESET_COLORS.forEach { (name, colorHex) ->
                            val selected = settings.desktopLyricsColor == colorHex
                            val swatch = Color(colorHex)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    vm.updateSettings { it.copy(desktopLyricsColor = colorHex) }
                                },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(
                                            width = if (selected) 3.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            shape = CircleShape,
                                        ),
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = name.take(2),
                                    fontSize = 10.sp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        vm.updateSettings { it.copy(desktopLyricsYOffset = 180, desktopLyricsLocked = false) }
                        vm.showToast("已重置桌面歌词位置并解锁")
                    }) {
                        Text("重置桌面歌词位置")
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("外观与应用内歌词", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { vm.updateSettings { it.copy(themeMode = mode) } },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                    Text("应用内歌词副行显示（译文 / 罗马音）", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LyricSecondaryMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.lyricSecondaryMode == mode,
                                onClick = { vm.updateSettings { it.copy(lyricSecondaryMode = mode) } },
                                label = { Text(mode.label, fontSize = 12.sp) },
                            )
                        }
                    }
                    Text("应用内歌词字号：${settings.lyricFontSizeSp} sp", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.lyricFontSizeSp.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(lyricFontSizeSp = v.toInt()) } },
                        valueRange = 14f..26f,
                    )
                }
            }
        }

        // 4. WebDAV Sync
        item {
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CloudUpload, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("WebDAV 云端同步", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    SettingSwitchRow(
                        title = "下载完成后自动同步至 WebDAV",
                        subtitle = "兼容坚果云 / Alist / Nextcloud / NAS",
                        checked = settings.webDav.enabled,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(webDav = it.webDav.copy(enabled = c)) } },
                    )
                    OutlinedTextField(
                        value = settings.webDav.url,
                        onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(url = v)) } },
                        label = { Text("WebDAV 地址 (如 https://dav.example.com/dav)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = settings.webDav.username,
                            onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(username = v)) } },
                            label = { Text("用户名") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = settings.webDav.password,
                            onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(password = v)) } },
                            label = { Text("密码") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = settings.webDav.remoteDir,
                        onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(remoteDir = v)) } },
                        label = { Text("远端目录") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = vm::testWebDav) {
                        Text("测试 WebDAV 连接")
                    }
                }
            }
        }

        // 4.2 Full Data Backup, WebDAV Cloud Restore & M3U8 Import
        item {
            val lastBackupText = remember(lastWebDavBackupMs) {
                if (lastWebDavBackupMs <= 0L) "尚未通过 WebDAV 备份过数据"
                else "上次 WebDAV 备份：" + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(lastWebDavBackupMs))
            }
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("数据备份、换机迁移与歌单导入", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "完整保存：我喜欢、自建歌单、绑定平台歌单、四平台听歌时长与校准、歌词时间偏移/换词记录、音效与设置；恢复时支持「合并保留」或「覆盖恢复」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitchRow(
                        title = "备份时包含账号 Cookie 与 WebDAV 密码",
                        subtitle = "默认关闭以防备份文件外泄登录态；仅私人换机迁移时建议临时开启",
                        checked = includeSensitiveInBackup,
                        onCheckedChange = { includeSensitiveInBackup = it },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { onExportBackupJson(includeSensitiveInBackup) },
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileUpload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导出 JSON", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onImportBackupJson,
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileDownload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导入 JSON", fontSize = 12.sp)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { vm.backupToWebDav(includeSensitiveInBackup) },
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.CloudUpload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("云端备份", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = vm::fetchBackupFromWebDav,
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("云端恢复", fontSize = 12.sp)
                        }
                    }
                    Text(
                        text = if (isBackupBusy) "正在同步备份数据，请稍候..." else lastBackupText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBackupBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                    OutlinedButton(
                        onClick = onImportM3u8,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入通用 .m3u8 歌单到自建歌单", fontSize = 12.sp)
                    }
                }
            }
        }

        // 4.5 Audio Cache (Play-and-Save) with Dynamic Limit
        item {
            val cacheMb = String.format(Locale.ROOT, "%.1f MB", audioCacheBytes / (1024.0 * 1024.0))
            val limitLabel = if (settings.audioCacheMaxMb >= 1024) {
                "${settings.audioCacheMaxMb / 1024} GB"
            } else {
                "${settings.audioCacheMaxMb} MB"
            }
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("边听边存磁盘缓存", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = "已缓存 $cacheMb / 上限 $limitLabel（完整听过的曲目下载将秒存免流量）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = vm::clearAudioCache) {
                            Text("清理")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppSettings.CACHE_LIMIT_OPTIONS_MB.forEach { mb ->
                            val chipLabel = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"
                            FilterChip(
                                selected = settings.audioCacheMaxMb == mb,
                                onClick = { vm.setAudioCacheMaxMb(mb) },
                                label = { Text(chipLabel, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // 4.8 Diagnostic Blackbox & Crash Log Export
        item {
            val sizeLabel = remember(diagnosticSummary.totalBytes) {
                when {
                    diagnosticSummary.totalBytes <= 0L -> "0 KB"
                    diagnosticSummary.totalBytes < 1024L -> "${diagnosticSummary.totalBytes} B"
                    else -> String.format(Locale.ROOT, "%.1f KB", diagnosticSummary.totalBytes / 1024.0)
                }
            }
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "运行诊断与崩溃日志",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (diagnosticSummary.hasCrashLog) {
                            TagPill("含崩溃记录", MaterialTheme.colorScheme.error)
                        } else {
                            TagPill("运行正常", Color(0xFF2E9E63))
                        }
                    }
                    Text(
                        text = buildString {
                            append("当前记录 ${diagnosticSummary.entryCount} 条（磁盘占用 $sizeLabel，上限 384 KB 自动滚动覆盖）")
                            if (diagnosticSummary.hasCrashLog && diagnosticSummary.lastCrashTimeText.isNotBlank()) {
                                append(" · 上次异常：${diagnosticSummary.lastCrashTimeText}")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (diagnosticSummary.hasCrashLog) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        text = "自动记录播放状态流转、音频焦点抢占、桌面悬浮窗挂载与更新校验事件，导出时自动脱敏账号 Cookie、密码与签名参数。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = vm::openDiagnosticViewer,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("查看日志", fontSize = 12.sp)
                        }
                        Button(
                            onClick = vm::shareDiagnosticReport,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileUpload, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导出分享", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = vm::clearDiagnosticLogs,
                        ) {
                            Text("清空", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 5. About & GitHub Auto-Update
        item {
            val latestRelease = updateState.latestRelease
            val updateGreen = Color(0xFF2E9E63)
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "关于 ${settings.effectiveAppName} v${com.gomusicdl.android.BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            updateState.isChecking -> {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                            updateState.hasUpdate && latestRelease != null -> {
                                TagPill("新版本 ${latestRelease.displayTag}", updateGreen)
                            }
                            latestRelease != null -> {
                                TagPill("已是最新", MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (latestRelease != null) {
                        Text(
                            text = if (updateState.hasUpdate) {
                                "当前版本 v${com.gomusicdl.android.BuildConfig.VERSION_NAME}，GitHub 最新版本 ${latestRelease.displayTag}（可应用内一键下载升级）"
                            } else {
                                "当前版本 v${com.gomusicdl.android.BuildConfig.VERSION_NAME}，GitHub 最新版本 ${latestRelease.displayTag}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (updateState.hasUpdate) updateGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SettingSwitchRow(
                        title = "启动时自动检查更新",
                        subtitle = "打开软件时自动查询 GitHub 最新 Release，发现新版本即弹窗提醒",
                        checked = settings.autoCheckUpdates,
                        onCheckedChange = { c ->
                            vm.updateSettings { it.copy(autoCheckUpdates = c) }
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                if (updateState.hasUpdate) {
                                    vm.openUpdateDialog()
                                } else {
                                    vm.checkForUpdates(userInitiated = true)
                                }
                            },
                            enabled = !updateState.isChecking,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.SystemUpdate, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = when {
                                    updateState.isChecking -> "检查中..."
                                    updateState.hasUpdate -> "查看更新"
                                    else -> "检查更新"
                                },
                                fontSize = 13.sp,
                            )
                        }
                        OutlinedButton(
                            onClick = vm::openReleasePage,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("打开发布页", fontSize = 13.sp)
                        }
                    }
                    if (settings.effectiveAppName != AppSettings.DEFAULT_APP_NAME) {
                        Text("安装包默认名：${AppSettings.DEFAULT_APP_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("参考 go-music-dl 与 music-lib 架构打造的原生 Android 手机版多平台音乐搜索、试听与下载软件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("引擎：Kotlin + Jetpack Compose + Media3 边听边存 + 网易云同款桌面悬浮逐字歌词 + 原生封面标签 + 12 平台曲库直连", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AppearancePresetBundleCard(
    title: String,
    subtitle: String,
    @androidx.annotation.DrawableRes previewRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primaryContainer.copy(alpha = 0.65f) else colors.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Image(
                painter = painterResource(previewRes),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selected) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = "已选中",
                            tint = colors.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
