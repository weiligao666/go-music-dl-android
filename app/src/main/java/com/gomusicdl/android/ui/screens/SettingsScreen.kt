package com.gomusicdl.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gomusicdl.android.R
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.data.DiagnosticSummary
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AppSettings.Companion.cacheLimitLabel
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.model.ThemeMode
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.LyricsOverlayState
import com.gomusicdl.android.ui.AppUpdateUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.components.BrowseChoiceChip
import com.gomusicdl.android.ui.components.JamendoFavoritesDialog
import com.gomusicdl.android.ui.components.PaceHeader
import com.gomusicdl.android.ui.theme.positive
import com.gomusicdl.android.ui.theme.sourceBadgeColor
import com.gomusicdl.android.ui.theme.warning
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

// The directory and the lazy list use the same ordering and stable keys.
private enum class SettingsSection(val label: String, val icon: ImageVector, val title: String = label) {
    DIRECTORY("目录", Icons.Default.GridView),
    PERMISSIONS("后台权限", Icons.Default.Shield, "权限与后台播放"),
    SOUND("播放音效", Icons.Default.GraphicEq, "环绕声与均衡器"),
    QUALITY("音质下载", Icons.Default.Headphones, "音质、离线与下载"),
    ACCOUNTS("平台账号", Icons.Default.AccountCircle),
    DESKTOP("桌面歌词", Icons.Default.Subtitles),
    THEME("主题歌词", Icons.Default.Palette, "主题与应用内歌词"),
    APPEARANCE("图标开屏", Icons.Default.PhotoLibrary, "名称、图标与开屏"),
    WEBDAV("WebDAV", Icons.Default.CloudUpload, "WebDAV 云端同步"),
    BACKUP("备份迁移", Icons.Default.Sync, "备份、迁移与导入"),
    CACHE("音频缓存", Icons.Default.Folder),
    DIAGNOSTICS("运行日志", Icons.Default.History, "运行诊断与崩溃日志"),
    ABOUT("版本更新", Icons.Default.SystemUpdate, "关于与更新"),
}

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
    var showJamendoFavorites by remember { mutableStateOf(false) }
    var cookieInput by remember { mutableStateOf("") }
    var includeSensitiveInBackup by remember { mutableStateOf(false) }
    val exportLibrary = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportBackupToUri(uri, includeSensitive = false, libraryOnly = true)
    }
    var appNameInput by rememberSaveable(settings.customAppName) { mutableStateOf(settings.customAppName) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val jump: (SettingsSection) -> Unit = { section ->
        focusManager.clearFocus()
        scope.launch { listState.scrollToItem(SettingsSection.entries.indexOf(section)) }
    }

    if (showJamendoFavorites) {
        JamendoFavoritesDialog(vm, onDismiss = { showJamendoFavorites = false })
    }

    cookieEditSource?.let { src ->
        AlertDialog(
            onDismissRequest = { cookieEditSource = null },
            title = { Text("${src.displayName} Cookie 设置") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

    SettingsList(listState, onDirectory = { jump(SettingsSection.DIRECTORY) }) {
        items(SettingsSection.entries, key = { it.name }) { section ->
            when (section) {
                SettingsSection.DIRECTORY -> SettingsDirectory(onJump = jump)
                SettingsSection.PERMISSIONS -> SettingsCard(section) {
                    PermissionStatus("桌面歌词悬浮窗", if (overlayAllowed) "已允许" else "未允许", overlayAllowed)
                    PermissionStatus("通知（可选）", if (notificationsAllowed) "已允许" else "未允许", notificationsAllowed, optional = true)
                    PermissionStatus("后台省电策略", if (ignoringBatteryOptimizations) "无限制" else "受限制", ignoringBatteryOptimizations)
                    Text(
                        "允许悬浮窗后，可在媒体卡片点「词」控制桌面歌词。锁屏后若出现断播或歌词消失，建议把省电策略设为「无限制」，尤其是小米或澎湃 OS。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsActions {
                        if (!overlayAllowed) {
                            Button(onClick = { onOpenLyricsPermission(true) }, modifier = Modifier.weight(1f)) { Text("允许悬浮窗") }
                        } else {
                            OutlinedButton(onClick = { onOpenLyricsPermission(false) }, modifier = Modifier.weight(1f)) { Text("权限与帮助") }
                        }
                        if (!ignoringBatteryOptimizations) {
                            FilledTonalButton(onClick = onOpenBatterySettings, modifier = Modifier.weight(1f)) { Text("关闭省电限制") }
                        } else {
                            OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.weight(1f)) { Text("省电设置") }
                        }
                    }
                }

                SettingsSection.APPEARANCE -> SettingsCard(section) {
                    val hasCustomSplash = remember(settings.customSplashPath) {
                        settings.customSplashPath.isNotBlank() && File(settings.customSplashPath).let { it.exists() && it.length() > 0L }
                    }
                    val pendingIconSwitch = settings.appIconPreset != activeLauncherIcon
                    val previewAppName = AppAppearanceManager.resolveEffectiveAppName(appNameInput)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = appNameInput,
                            onValueChange = { next ->
                                appNameInput = next.take(AppAppearanceManager.MAX_APP_NAME_LENGTH)
                            },
                            label = { Text("应用名称") },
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
                        SettingsActions {
                            FilledTonalButton(
                                onClick = {
                                    val applied = vm.setCustomAppName(appNameInput)
                                    appNameInput = if (applied == AppSettings.DEFAULT_APP_NAME) "" else applied
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("应用改名")
                            }
                            OutlinedButton(
                                onClick = {
                                    appNameInput = ""
                                    vm.resetCustomAppName()
                                },
                                enabled = settings.customAppName.isNotBlank() || appNameInput.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("恢复默认")
                            }
                        }
                        Button(
                            onClick = { vm.createCustomDesktopShortcut(appNameInput) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("添加「$previewAppName」桌面图标")
                        }
                        Text(
                            text = "名称用于应用内、多任务卡片和新建的桌面快捷方式。留空恢复 ${AppSettings.DEFAULT_APP_NAME}，安装包名称保持默认。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp)

                    Text("一键套系（图标 + 启动动图）", style = MaterialTheme.typography.labelLarge)
                    SettingsActions {
                        AppearancePresetBundleCard(
                            title = "电蓝声波",
                            subtitle = "默认套系",
                            previewRes = R.drawable.ic_preview_wave,
                            selected = settings.appIconPreset == AppIconPreset.WAVE &&
                                settings.splashCoverMode == SplashCoverMode.WAVE,
                            onClick = { vm.selectAppearanceBundle(AppIconPreset.WAVE) },
                            modifier = Modifier.weight(1f),
                        )
                        AppearancePresetBundleCard(
                            title = "猫耳少女",
                            subtitle = "经典二次元",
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

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("桌面图标（单独切换）", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppIconPreset.entries.forEach { preset ->
                                val selected = settings.appIconPreset == preset
                                val previewRes = when (preset) {
                                    AppIconPreset.WAVE -> R.drawable.ic_preview_wave
                                    AppIconPreset.GIRL -> R.drawable.ic_preview_girl
                                    AppIconPreset.BOY -> R.drawable.ic_preview_boy
                                    AppIconPreset.CLASSIC -> R.drawable.ic_preview_classic
                                }
                                Surface(
                                    selected = selected,
                                    onClick = { vm.selectAppIcon(preset) },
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
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Image(
                                            painter = painterResource(id = previewRes),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(11.dp)),
                                        )
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            textAlign = TextAlign.Center,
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

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("启动封面", style = MaterialTheme.typography.labelLarge)
                        SettingsChoices(SplashCoverMode.entries, settings.splashCoverMode, { it.label }) { mode ->
                            if (mode == SplashCoverMode.CUSTOM && !hasCustomSplash) {
                                onPickCustomSplash()
                            } else {
                                vm.selectSplashCover(mode)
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
                                    IconButton(onClick = vm::clearCustomSplash) {
                                        Icon(Icons.Default.Clear, "清除相册封面", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }

                        SettingsActions {
                            OutlinedButton(
                                onClick = onPickCustomSplash,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (hasCustomSplash) "更换封面" else "相册选图")
                            }
                            FilledTonalButton(
                                onClick = onPreviewSplash,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("预览开屏")
                            }
                        }
                    }
                }

                SettingsSection.ACCOUNTS -> SettingsCard(section) {
                    val sources = MusicSource.onlineSources.filter { it != MusicSource.PODCAST }
                    val count = sources.count { !cookies[it.id].isNullOrBlank() }
                    Text("已保存 $count / ${sources.size} 个平台的凭证", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "点「登录」打开平台官方页面。播放音质与下载权限由平台分别决定。若会员歌曲仍为试听，可尝试重新登录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    sources.forEach { src ->
                        val loggedIn = !cookies[src.id].isNullOrBlank()
                        var menuExpanded by remember(src.id) { mutableStateOf(false) }
                        HorizontalDivider()
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.align(Alignment.CenterVertically).padding(end = 8.dp)) {
                                Text(src.displayName, style = MaterialTheme.typography.titleSmall, color = sourceBadgeColor(src.id))
                                Text(
                                    text = if (loggedIn) "已保存凭证" else "未登录",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (loggedIn) MaterialTheme.colorScheme.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                                if (loggedIn) {
                                    OutlinedButton(onClick = { onWebLogin(src) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("重登") }
                                } else {
                                    FilledTonalButton(onClick = { onWebLogin(src) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.Login, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("登录")
                                    }
                                }
                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "${src.displayName}更多登录方式")
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                    ) {
                                        if (src.supportsQrLogin) {
                                            DropdownMenuItem(
                                                text = { Text("扫码登录") },
                                                leadingIcon = { Icon(Icons.Default.QrCode2, null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.startQrLogin(src)
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("手动设置 Cookie") },
                                            leadingIcon = { Icon(Icons.Default.Key, null) },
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
                                                    Icon(Icons.AutoMirrored.Filled.Logout, null, tint = MaterialTheme.colorScheme.error)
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
                        if (src == MusicSource.JAMENDO) {
                            OutlinedButton(
                                onClick = { showJamendoFavorites = true },
                                enabled = !isBackupBusy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Sync, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Jamendo 收藏同步（高级）")
                            }
                        }
                    }
                }

                SettingsSection.SOUND -> SettingsCard(section) {
                    Text(
                        text = when {
                            settings.surroundEnabled && settings.eqEnabled ->
                                "${settings.surroundPreset.label} ${settings.normalizedSurroundStrength}% · EQ ${settings.eqPreset.label}"
                            settings.surroundEnabled ->
                                "${settings.surroundPreset.label} · 强度 ${settings.normalizedSurroundStrength}%"
                            settings.eqEnabled ->
                                "EQ ${settings.eqPreset.label} · 重低音 ${settings.bassBoostStrength / 10}%"
                            else -> "环绕声与均衡器均已关闭"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsActions {
                        Button(onClick = { vm.setShowSurroundSheet(true) }, modifier = Modifier.weight(1f)) {
                            Text("5.1 声场")
                        }
                        FilledTonalButton(onClick = { vm.setShowEqualizerSheet(true) }, modifier = Modifier.weight(1f)) {
                            Text("均衡器")
                        }
                    }
                    SettingSwitchRow(
                        title = "沉浸环绕声",
                        subtitle = "最高 5.1 声道，增强中置人声、前后环绕与低音。支持在线和本地歌曲。",
                        checked = settings.surroundEnabled,
                        onCheckedChange = vm::setSurroundEnabled,
                    )
                    SettingSwitchRow(
                        title = "多段均衡器 (EQ)",
                        subtitle = "使用流行、人声、重低音等预设，或自定义 5 段曲线。",
                        checked = settings.eqEnabled,
                        onCheckedChange = vm::setEqEnabled,
                    )
                    SettingSwitchRow(
                        title = "跨平台音量均衡",
                        subtitle = "减小切歌时的音量差异，并限制峰值。",
                        checked = settings.volumeLevelingEnabled,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(volumeLevelingEnabled = c) } },
                    )
                    SettingSwitchRow(
                        title = "平滑淡入淡出",
                        subtitle = "暂停、恢复或切歌时平滑过渡，定时结束前 10 秒渐弱。",
                        checked = settings.smoothFadeEnabled,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(smoothFadeEnabled = c) } },
                    )
                    SettingSwitchRow(
                        title = "启动后自动播放",
                        subtitle = "开屏动画结束后自动继续播放音乐。",
                        checked = settings.autoPlayOnLaunch,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(autoPlayOnLaunch = c) } },
                    )
                    Text("曲间过渡时长", style = MaterialTheme.typography.labelLarge)
                    SettingsChoices(
                        AppSettings.CROSSFADE_OPTIONS_SEC,
                        settings.crossfadeDurationSec,
                        { if (it == 0) "关闭" else "$it 秒" },
                    ) { sec -> vm.updateSettings { it.copy(crossfadeDurationSec = sec) } }
                }

                SettingsSection.QUALITY -> SettingsCard(section) {
                    SettingSwitchRow(
                        title = "优先播放本地下载",
                        subtitle = "播放在线歌单时，优先使用已下载的歌曲。",
                        checked = settings.preferLocalDownloadedPlayback,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(preferLocalDownloadedPlayback = c) } },
                    )
                    SettingSwitchRow(
                        title = "按网络设置播放音质",
                        subtitle = "为 Wi-Fi 和移动网络分别选择音质。",
                        checked = settings.separateNetworkQuality,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(separateNetworkQuality = c) } },
                    )
                    if (settings.separateNetworkQuality) {
                        Text("Wi-Fi 播放音质", style = MaterialTheme.typography.labelLarge)
                        SettingsChoices(AudioQuality.userSelectable, settings.wifiPlayQuality, { it.label }) { q ->
                            vm.updateSettings { it.copy(wifiPlayQuality = q) }
                        }
                        Text("移动网络播放音质", style = MaterialTheme.typography.labelLarge)
                        SettingsChoices(AudioQuality.userSelectable, settings.cellularPlayQuality, { it.label }) { q ->
                            vm.updateSettings { it.copy(cellularPlayQuality = q) }
                        }
                    }
                    Text(if (settings.separateNetworkQuality) "默认下载音质" else "默认播放与下载音质", style = MaterialTheme.typography.labelLarge)
                    SettingsChoices(AudioQuality.userSelectable, settings.defaultQuality, { it.label }) { q ->
                        vm.updateSettings { it.copy(defaultQuality = q) }
                    }
                    HorizontalDivider()
                    Text("下载设置", style = MaterialTheme.typography.titleSmall)
                    SettingSwitchRow(
                        title = "仅在 Wi-Fi 下允许下载",
                        subtitle = "处于移动网络时阻止发起音频下载，避免无损大文件误耗流量",
                        checked = settings.wifiOnlyDownload,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(wifiOnlyDownload = c) } },
                    )
                    OutlinedTextField(
                        value = settings.filenameTemplate,
                        onValueChange = { v -> vm.updateSettings { it.copy(filenameTemplate = v) } },
                        label = { Text("下载文件命名模板") },
                        supportingText = { Text("可用变量：{artist} {name} {album} {source}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("保存目录", style = MaterialTheme.typography.labelLarge)
                    SettingsChoices(DownloadDirMode.entries, settings.downloadDirMode, { it.label }) { mode ->
                        vm.updateSettings { it.copy(downloadDirMode = mode) }
                    }

                    SettingSwitchRow(
                        title = "内嵌高清专辑封面与歌曲标签",
                        subtitle = "原生写入 MP3 (ID3v2) / FLAC (Vorbis+封面) / M4A 标签与内嵌歌词",
                        checked = settings.embedMetadata,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(embedMetadata = c) } },
                    )
                    SettingSwitchRow(
                        title = "允许下载试听片段",
                        subtitle = "关闭时若全网均无完整版，将自动拦截 30 秒试听片段避免混入本地曲库。",
                        checked = settings.allowPreviewDownload,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(allowPreviewDownload = c) } },
                    )
                    SettingSwitchRow(
                        title = "同名音频已存在时自动跳过",
                        subtitle = "批量下载歌单时避免重复下载本地已有文件",
                        checked = settings.skipExistingFiles,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(skipExistingFiles = c) } },
                    )
                    SettingSwitchRow(
                        title = "自动跨平台换源",
                        subtitle = "音源不可用、仅有试听或持续缓冲时，尝试匹配其他平台的同一录音。手动选源后保持你的选择。",
                        checked = settings.autoSwitchSource,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(autoSwitchSource = c) } },
                    )
                    SettingSwitchRow(
                        title = "下载时同步导出 .lrc 歌词文件",
                        subtitle = "自动获取逐字/双语歌词并导出标准 LRC 文件",
                        checked = settings.exportLyricsLrc,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(exportLyricsLrc = c) } },
                    )
                    Text("同时下载任务数：${settings.maxConcurrentDownloads}", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.maxConcurrentDownloads.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(maxConcurrentDownloads = v.toInt().coerceIn(1, 5)) } },
                        valueRange = 1f..5f,
                        steps = 3,
                    )
                    HorizontalDivider()
                    Text("搜索过滤", style = MaterialTheme.typography.titleSmall)
                    SettingSwitchRow(
                        title = "过滤短于 45 秒的音频",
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
                            label = { Text("过滤关键词") },
                            supportingText = { Text("用逗号分隔多个关键词") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                SettingsSection.DESKTOP -> SettingsCard(section) {
                    SettingSwitchRow(
                        title = "开启手机桌面悬浮歌词",
                        subtitle = when {
                            !settings.desktopLyricsEnabled -> "媒体卡片点「词」按 显示→锁定→解锁→关闭 循环"
                            overlay == LyricsOverlayState.ATTACHED -> "已开启，软件内自动隐藏，切出桌面或其他应用时显示"
                            overlay == LyricsOverlayState.STARTING -> "正在准备桌面歌词…"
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
                        SettingsChoices(
                            LyricSecondaryMode.entries,
                            settings.desktopLyricsSecondaryMode,
                            { mode ->
                                when (mode) {
                                    LyricSecondaryMode.OFF -> "仅下一句"
                                    LyricSecondaryMode.TRANSLATION -> "优先翻译"
                                    LyricSecondaryMode.ROMAJI -> "优先罗马音"
                                    LyricSecondaryMode.BOTH -> "译文 + 罗马音"
                                }
                            },
                        ) { mode ->
                            vm.updateSettings {
                                it.copy(
                                    desktopLyricsShowTranslation = true,
                                    desktopLyricsSecondaryMode = mode,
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
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopLyricsService.PRESET_COLORS.forEach { (name, colorHex) ->
                            val selected = settings.desktopLyricsColor == colorHex
                            val swatch = Color(colorHex)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .selectable(selected, role = Role.RadioButton) {
                                        vm.updateSettings { it.copy(desktopLyricsColor = colorHex) }
                                    }
                                    .padding(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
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
                                    text = name,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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

                SettingsSection.THEME -> SettingsCard(section) {
                    SettingsChoices(ThemeMode.entries, settings.themeMode, { it.label }) { mode ->
                        vm.updateSettings { it.copy(themeMode = mode) }
                    }
                    Text("歌词高亮（应用内和桌面）", style = MaterialTheme.typography.bodyMedium)
                    SettingsChoices(LyricHighlightMode.entries, settings.lyricHighlightMode, { it.label }) { mode ->
                        vm.updateSettings { it.copy(lyricHighlightMode = mode) }
                    }
                    Text(
                        "自动和逐字优先使用原生时间，缺失时在线匹配同版本歌词。仍缺少时间的句子会标为「模拟逐字」。逐句模式只高亮整句。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("应用内歌词副行", style = MaterialTheme.typography.bodyMedium)
                    SettingsChoices(LyricSecondaryMode.entries, settings.lyricSecondaryMode, { it.label }) { mode ->
                        vm.updateSettings { it.copy(lyricSecondaryMode = mode) }
                    }
                    Text("应用内歌词字号：${settings.lyricFontSizeSp} sp", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.lyricFontSizeSp.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(lyricFontSizeSp = v.toInt()) } },
                        valueRange = 14f..26f,
                    )
                }

                SettingsSection.WEBDAV -> SettingsCard(section) {
                    var showPassword by remember { mutableStateOf(false) }
                    SettingSwitchRow(
                        title = "下载完成后自动同步至 WebDAV",
                        subtitle = "兼容坚果云 / Alist / Nextcloud / NAS",
                        checked = settings.webDav.enabled,
                        onCheckedChange = { c -> vm.updateSettings { it.copy(webDav = it.webDav.copy(enabled = c)) } },
                    )
                    OutlinedTextField(
                        value = settings.webDav.url,
                        onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(url = v)) } },
                        label = { Text("WebDAV 地址") },
                        placeholder = { Text("https://dav.example.com/dav") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = settings.webDav.username,
                        onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(username = v)) } },
                        label = { Text("用户名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = settings.webDav.password,
                        onValueChange = { v -> vm.updateSettings { it.copy(webDav = it.webDav.copy(password = v)) } },
                        label = { Text("密码") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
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

                SettingsSection.BACKUP -> SettingsCard(section) {
                    val lastBackupText = remember(lastWebDavBackupMs) {
                        if (lastWebDavBackupMs <= 0L) "尚未通过 WebDAV 备份过数据"
                        else "上次 WebDAV 备份：" + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(lastWebDavBackupMs))
                    }
                    Text(
                        "在另一台设备导入 JSON 可合并喜欢、最近播放、自建和绑定歌单。仅导出音乐库会保留曲目信息和本地文件路径，不含音频文件、登录凭证和应用设置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            try {
                                exportLibrary.launch("gomusic-library.json")
                            } catch (_: android.content.ActivityNotFoundException) {
                                vm.showToast("设备上没有可用的文件选择器")
                            }
                        },
                        enabled = !isBackupBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("仅导出音乐库 JSON") }
                    Text(
                        "完整备份还包含时长与校准、搜索历史、歌词偏移与换词、音效与设置。WebDAV 备份会替换上次上传的文件，跨设备合并请先恢复再备份。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitchRow(
                        title = "备份时包含账号 Cookie 与 WebDAV 密码",
                        subtitle = "默认关闭以防备份文件外泄登录态；仅私人换机迁移时建议临时开启",
                        checked = includeSensitiveInBackup,
                        onCheckedChange = { includeSensitiveInBackup = it },
                    )
                    SettingsActions {
                        FilledTonalButton(
                            onClick = { onExportBackupJson(includeSensitiveInBackup) },
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileUpload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完整备份 JSON")
                        }
                        OutlinedButton(
                            onClick = onImportBackupJson,
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileDownload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导入 JSON")
                        }
                    }
                    SettingsActions {
                        Button(
                            onClick = { vm.backupToWebDav(includeSensitiveInBackup) },
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.CloudUpload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("云端备份")
                        }
                        OutlinedButton(
                            onClick = vm::fetchBackupFromWebDav,
                            enabled = !isBackupBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("云端恢复")
                        }
                    }
                    if (isBackupBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        text = if (isBackupBusy) "正在同步备份数据…" else lastBackupText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isBackupBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                    OutlinedButton(
                        onClick = onImportM3u8,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入 .m3u8 到自建歌单")
                    }
                }

                SettingsSection.CACHE -> SettingsCard(section) {
                    val usedMb = audioCacheBytes / (1024.0 * 1024.0)
                    val usedLabel = if (usedMb >= 1024) {
                        String.format(Locale.ROOT, "%.2f GB", usedMb / 1024)
                    } else {
                        String.format(Locale.ROOT, "%.1f MB", usedMb)
                    }
                    val limit = settings.audioCacheMaxMb
                    Text("已用 $usedLabel / 上限 ${cacheLimitLabel(limit)}", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(
                        progress = { (usedMb / limit.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "播放时按需缓存，不会预占全部空间。重听或拖回已缓存的片段可节省流量。上限是磁盘容量，不是提前缓冲时长。达到上限会清理最久未使用的片段，不影响已下载的歌曲。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsChoices(AppSettings.CACHE_LIMIT_OPTIONS_MB, limit, ::cacheLimitLabel) { mb ->
                        vm.setAudioCacheMaxMb(mb)
                    }
                    OutlinedButton(onClick = vm::clearAudioCache) { Text("清理音频缓存") }
                }

                SettingsSection.DIAGNOSTICS -> SettingsCard(section) {
                    val sizeLabel = remember(diagnosticSummary.totalBytes) {
                        when {
                            diagnosticSummary.totalBytes <= 0L -> "0 KB"
                            diagnosticSummary.totalBytes < 1024L -> "${diagnosticSummary.totalBytes} B"
                            else -> String.format(Locale.ROOT, "%.1f KB", diagnosticSummary.totalBytes / 1024.0)
                        }
                    }
                    Text(
                        text = if (diagnosticSummary.hasCrashLog) "含崩溃记录" else "暂无崩溃记录",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (diagnosticSummary.hasCrashLog) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.positive,
                    )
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
                    SettingsActions {
                        FilledTonalButton(
                            onClick = vm::openDiagnosticViewer,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("查看日志")
                        }
                        Button(
                            onClick = vm::shareDiagnosticReport,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileUpload, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导出分享")
                        }
                    }
                    TextButton(onClick = vm::clearDiagnosticLogs) {
                        Text("清空日志", color = MaterialTheme.colorScheme.error)
                    }
                }

                SettingsSection.ABOUT -> SettingsCard(section) {
                    val latestRelease = updateState.latestRelease
                    val updateGreen = MaterialTheme.colorScheme.positive
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${settings.effectiveAppName} v${com.gomusicdl.android.BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        when {
                            updateState.isChecking -> {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                            updateState.hasUpdate && latestRelease != null -> {
                                Text("新版本 ${latestRelease.displayTag}", color = updateGreen, style = MaterialTheme.typography.labelLarge)
                            }
                            latestRelease != null -> {
                                Text("已是最新", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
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
                    SettingsActions {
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
                            )
                        }
                        OutlinedButton(
                            onClick = vm::openReleasePage,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("打开发布页")
                        }
                    }
                    if (settings.effectiveAppName != AppSettings.DEFAULT_APP_NAME) {
                        Text("安装包默认名：${AppSettings.DEFAULT_APP_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("参考 go-music-dl 与 music-lib 架构打造的原生 Android 手机版多平台音乐搜索、试听与下载软件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Kotlin · Jetpack Compose · Media3 · ${MusicSource.onlineSources.size} 个在线音乐平台", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SettingsList(
    state: LazyListState,
    onDirectory: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().imePadding()) {
        PaceHeader("设置", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            if (state.canScrollBackward) {
                TextButton(onClick = onDirectory) {
                    Icon(Icons.Default.GridView, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("目录")
                }
            }
        }
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun SettingsDirectory(onJump: (SettingsSection) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth / LocalDensity.current.fontScale
        val columns = when {
            available >= 500.dp -> 6
            available >= 312.dp -> 4
            available >= 234.dp -> 3
            available >= 138.dp -> 2
            else -> 1
        }
        val groups = SettingsSection.entries.filterNot { it == SettingsSection.DIRECTORY }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { group ->
                        Surface(
                            onClick = { onJump(group) },
                            modifier = Modifier.weight(1f),
                            color = colors.surface,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                            ) {
                                Icon(group.icon, null, tint = colors.primary, modifier = Modifier.size(22.dp))
                                Text(group.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(section: SettingsSection, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surface, contentColor = colors.onSurface),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    section.icon,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(36.dp).background(colors.primaryContainer, MaterialTheme.shapes.small).padding(7.dp),
                )
                Text(section.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            content()
        }
    }
}

@Composable
private fun PermissionStatus(label: String, status: String, granted: Boolean, optional: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        granted -> colors.positive
        optional -> colors.onSurfaceVariant
        else -> colors.warning
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (granted) Icons.Default.CheckCircle else Icons.Default.ErrorOutline, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(status, color = tint, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsActions(content: @Composable FlowRowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            maxItemsInEachRow = if (maxWidth >= 292.dp * LocalDensity.current.fontScale) 2 else 1,
            content = content,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> SettingsChoices(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            BrowseChoiceChip(label = label(option), selected = selected == option, onClick = { onSelect(option) })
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
        selected = selected,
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
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = if (selected) "已选中" else subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) colors.primary else colors.onSurfaceVariant,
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
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}
