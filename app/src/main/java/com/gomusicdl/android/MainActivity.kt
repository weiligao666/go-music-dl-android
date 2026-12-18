package com.gomusicdl.android

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.player.DesktopLyricsPermissionActivity
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.WebLoginActivity
import com.gomusicdl.android.ui.components.AddToCollectionDialog
import com.gomusicdl.android.ui.components.AppUpdateDialog
import com.gomusicdl.android.ui.components.BackupRestorePreviewDialog
import com.gomusicdl.android.ui.components.EqualizerBottomSheet
import com.gomusicdl.android.ui.components.LaunchSplash
import com.gomusicdl.android.ui.components.MiniPlayerBar
import com.gomusicdl.android.ui.components.QrLoginDialog
import com.gomusicdl.android.ui.components.SwitchSourceBottomSheet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.gomusicdl.android.ui.screens.DetailPageOverlay
import com.gomusicdl.android.ui.screens.DiscoverScreen
import com.gomusicdl.android.ui.screens.DownloadsScreen
import com.gomusicdl.android.ui.screens.LibraryScreen
import com.gomusicdl.android.ui.screens.NowPlayingFullScreen
import com.gomusicdl.android.ui.screens.PlayQueueBottomSheet
import com.gomusicdl.android.ui.screens.SearchScreen
import com.gomusicdl.android.ui.screens.SettingsScreen
import com.gomusicdl.android.ui.theme.GoMusicSystemBars
import com.gomusicdl.android.ui.theme.GoMusicTheme

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.scanLocalMusic()
    }

    private val customSplashPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            vm.importCustomSplash(uri)
        }
    }

    private var pendingBackupIncludeSensitive: Boolean = false

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            vm.exportBackupToUri(uri, pendingBackupIncludeSensitive)
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importBackupFromUri(uri)
        }
    }

    private val exportM3u8Launcher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        if (uri != null) {
            vm.exportDetailPlaylistToM3u8Uri(uri)
        }
    }

    private val importM3u8Launcher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importM3u8FromUri(uri)
        }
    }

    private val webLoginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val sourceId = data.getStringExtra(WebLoginActivity.EXTRA_SOURCE_ID).orEmpty()
            val cookie = data.getStringExtra(WebLoginActivity.EXTRA_COOKIE).orEmpty()
            if (sourceId.isNotBlank() && cookie.isNotBlank()) {
                vm.onWebLoginSuccess(sourceId, cookie)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestRuntimePermissions()
        handleIncomingIntent(intent)

        setContent {
            val settings by vm.repository.settings.collectAsState()
            var splashVisible by rememberSaveable { mutableStateOf(true) }
            var splashSeq by rememberSaveable { mutableIntStateOf(0) }
            LaunchedEffect(settings.effectiveAppName, settings.appIconPreset) {
                AppAppearanceManager.applyTaskDescription(
                    this@MainActivity,
                    settings.effectiveAppName,
                    settings.appIconPreset,
                )
            }
            GoMusicTheme(themeMode = settings.themeMode) {
                GoMusicSystemBars(window, splashVisible)
                Box(Modifier.fillMaxSize()) {
                    GoMusicRoot(
                        vm = vm,
                        onPickCustomSplash = { customSplashPickerLauncher.launch("image/*") },
                        onPreviewSplash = {
                            splashSeq++
                            splashVisible = true
                        },
                        onWebLogin = { source ->
                            webLoginLauncher.launch(WebLoginActivity.intent(this@MainActivity, source))
                        },
                        onExportBackupJson = { includeSensitive ->
                            pendingBackupIncludeSensitive = includeSensitive
                            val ts = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())
                            exportBackupLauncher.launch("GoMusic-backup-$ts.json")
                        },
                        onImportBackupJson = {
                            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        onExportM3u8 = { title ->
                            val safe = HttpClientFactory.sanitizeFilename(title.ifBlank { "playlist" }).take(60)
                            exportM3u8Launcher.launch("$safe.m3u8")
                        },
                        onImportM3u8 = {
                            importM3u8Launcher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*"))
                        },
                    )
                    if (splashVisible) {
                        androidx.compose.runtime.key(splashSeq) {
                            LaunchSplash(
                                onFinished = { splashVisible = false },
                                coverMode = settings.splashCoverMode,
                                customSplashPath = settings.customSplashPath,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val settings = vm.repository.settings.value
        AppAppearanceManager.applyTaskDescription(this, settings.effectiveAppName, settings.appIconPreset)
        vm.onAppResumed()
    }

    override fun onStop() {
        super.onStop()
        AppAppearanceManager.syncLauncherIcon(this, vm.repository.settings.value.appIconPreset)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(DesktopLyricsPermissionActivity.EXTRA_FROM_MEDIA_CARD, false) == true &&
            DesktopLyricsPermissionActivity.cardPermissionRequested
        ) {
            DesktopLyricsPermissionActivity.cardPermissionRequested = false
            startActivity(DesktopLyricsPermissionActivity.intent(this, enableOnGrant = true))
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                vm.handleIncomingShareText(shared)
            }
        }
    }

    private fun requestRuntimePermissions() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                    add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
        }
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms.toTypedArray())
        }
    }
}

private enum class MainTab(val label: String, val icon: ImageVector) {
    SEARCH("搜索", Icons.Default.Search),
    DISCOVER("发现", Icons.Default.Explore),
    DOWNLOADS("下载", Icons.Default.Download),
    LIBRARY("音乐库", Icons.Default.LibraryMusic),
    SETTINGS("设置", Icons.Default.Settings),
}

@Composable
private fun GoMusicRoot(
    vm: AppViewModel,
    onPickCustomSplash: () -> Unit,
    onPreviewSplash: () -> Unit,
    onWebLogin: (MusicSource) -> Unit,
    onExportBackupJson: (Boolean) -> Unit,
    onImportBackupJson: () -> Unit,
    onExportM3u8: (String) -> Unit,
    onImportM3u8: () -> Unit,
) {
    val ui by vm.ui.collectAsState()
    val context = LocalContext.current
    val settings by vm.repository.settings.collectAsState()
    val cookies by vm.repository.cookies.collectAsState()
    val searchHistory by vm.repository.searchHistory.collectAsState()
    val favorites by vm.repository.favorites.collectAsState()
    val recentPlayed by vm.repository.recentPlayed.collectAsState()
    val collections by vm.repository.collections.collectAsState()
    val listeningStats by vm.repository.listeningStats.collectAsState()
    val lastWebDavBackupMs by vm.repository.lastWebDavBackupMs.collectAsState()
    val downloadTasks by vm.downloadManager.tasks.collectAsState()
    val playback by vm.playerController.state.collectAsState()

    var currentTabIdx by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(ui.toastMessage) {
        if (ui.toastMessage.isNotBlank()) {
            snackbarHostState.showSnackbar(ui.toastMessage)
            vm.clearToast()
        }
    }

    LaunchedEffect(playback.errorMessage, ui.showNowPlaying) {
        if (playback.errorMessage.isNotBlank() && !ui.showNowPlaying) {
            snackbarHostState.showSnackbar(playback.errorMessage)
        }
    }

    BackHandler(enabled = ui.showEqualizerSheet || ui.showNowPlaying || ui.detailPage != null) {
        when {
            ui.showEqualizerSheet -> vm.setShowEqualizerSheet(false)
            ui.showNowPlaying -> vm.setShowNowPlaying(false)
            ui.detailPage?.batchMode == true -> vm.toggleDetailBatchMode(false)
            ui.detailPage?.isReordering == true -> vm.setDetailReordering(false)
            ui.detailPage?.searchVisible == true -> vm.setDetailSearchVisible(false)
            ui.detailPage != null -> vm.closeDetailPage()
        }
    }

    val activeDownloadCount = downloadTasks.count { it.status.isActive }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column {
                    MiniPlayerBar(
                        state = playback,
                        onOpenFullPlayer = { vm.setShowNowPlaying(true) },
                        onTogglePlay = vm.playerController::togglePlayPause,
                        onNext = vm.playerController::playNext,
                        onOpenQueue = { vm.setShowQueueSheet(true) },
                    )
                    NavigationBar {
                        MainTab.entries.forEachIndexed { idx, tab ->
                            NavigationBarItem(
                                selected = currentTabIdx == idx,
                                onClick = {
                                    if (ui.detailPage != null) {
                                        vm.closeDetailPage()
                                    }
                                    currentTabIdx = idx
                                    if (tab == MainTab.SETTINGS) vm.refreshCacheSize()
                                },
                                icon = {
                                    if (tab == MainTab.DOWNLOADS && activeDownloadCount > 0) {
                                        BadgedBox(badge = { Badge { Text(activeDownloadCount.toString()) } }) {
                                            Icon(tab.icon, contentDescription = tab.label)
                                        }
                                    } else if (tab == MainTab.SETTINGS && ui.updateState.hasUpdate) {
                                        BadgedBox(badge = { Badge() }) {
                                            Icon(tab.icon, contentDescription = tab.label)
                                        }
                                    } else {
                                        Icon(tab.icon, contentDescription = tab.label)
                                    }
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (MainTab.entries[currentTabIdx]) {
                    MainTab.SEARCH -> SearchScreen(
                        ui = ui,
                        settings = settings,
                        playback = playback,
                        searchHistory = searchHistory,
                        favorites = favorites,
                        vm = vm,
                    )
                    MainTab.DISCOVER -> DiscoverScreen(
                        ui = ui,
                        cookies = cookies,
                        onWebLogin = onWebLogin,
                        vm = vm,
                        brandName = settings.effectiveAppName,
                    )
                    MainTab.DOWNLOADS -> DownloadsScreen(tasks = downloadTasks, vm = vm)
                    MainTab.LIBRARY -> LibraryScreen(
                        ui = ui,
                        playback = playback,
                        favorites = favorites,
                        recentPlayed = recentPlayed,
                        collections = collections,
                        listeningStats = listeningStats,
                        cookies = cookies,
                        onWebLogin = onWebLogin,
                        onImportM3u8 = onImportM3u8,
                        vm = vm,
                    )
                    MainTab.SETTINGS -> SettingsScreen(
                        settings = settings,
                        cookies = cookies,
                        audioCacheBytes = ui.audioCacheBytes,
                        lastWebDavBackupMs = lastWebDavBackupMs,
                        isBackupBusy = ui.isBackupBusy,
                        overlayAllowed = ui.overlayAllowed,
                        notificationsAllowed = ui.notificationsAllowed,
                        ignoringBatteryOptimizations = ui.ignoringBatteryOptimizations,
                        activeLauncherIcon = ui.activeLauncherIcon,
                        updateState = ui.updateState,
                        onOpenLyricsPermission = { enableOnGrant ->
                            context.startActivity(DesktopLyricsPermissionActivity.intent(context, enableOnGrant))
                        },
                        onOpenBatterySettings = {
                            val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            val batteryList = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(batteryList) }
                                .onFailure { runCatching { context.startActivity(appDetails) } }
                        },
                        onSetDesktopLyrics = { enabled ->
                            if (enabled && !Settings.canDrawOverlays(context)) {
                                context.startActivity(DesktopLyricsPermissionActivity.intent(context, enableOnGrant = true))
                            } else {
                                vm.setDesktopLyricsEnabled(enabled)
                            }
                        },
                        onPickCustomSplash = onPickCustomSplash,
                        onPreviewSplash = onPreviewSplash,
                        onWebLogin = onWebLogin,
                        onExportBackupJson = onExportBackupJson,
                        onImportBackupJson = onImportBackupJson,
                        onImportM3u8 = onImportM3u8,
                        vm = vm,
                    )
                }

                // Playlist/Album/Toplist detail overlay inside main content (keeps mini player + nav accessible)
                ui.detailPage?.let { detail ->
                    DetailPageOverlay(
                        detail = detail,
                        playback = playback,
                        favorites = favorites,
                        onExportM3u8 = { onExportM3u8(detail.title) },
                        vm = vm,
                    )
                }
            }
        }

        // Full-Screen Now Playing overlay
        if (ui.showNowPlaying && playback.currentSong != null) {
            NowPlayingFullScreen(
                state = playback,
                settings = settings,
                isFavorite = vm.repository.isFavorite(playback.currentSong),
                vm = vm,
                onClose = { vm.setShowNowPlaying(false) },
            )
        }

        // Modals
        if (ui.showQueueSheet) {
            PlayQueueBottomSheet(
                state = playback,
                vm = vm,
                onDismiss = { vm.setShowQueueSheet(false) },
            )
        }

        if (ui.showEqualizerSheet) {
            EqualizerBottomSheet(
                settings = settings,
                vm = vm,
                onDismiss = { vm.setShowEqualizerSheet(false) },
            )
        }

        if (ui.songsForCollectionDialog.isNotEmpty()) {
            AddToCollectionDialog(
                songs = ui.songsForCollectionDialog,
                collections = collections,
                onDismiss = vm::closeAddToCollection,
                onAddToExisting = vm::addDialogSongsToCollection,
                onCreateAndAdd = vm::createCollectionWithDialogSongs,
            )
        }

        ui.pendingBackupRestore?.let { payload ->
            BackupRestorePreviewDialog(
                payload = payload,
                sourceLabel = ui.pendingBackupSourceLabel,
                onConfirm = vm::confirmApplyBackupRestore,
                onDismiss = vm::dismissPendingBackupRestore,
            )
        }

        ui.songForSwitchSource?.let { song ->
            SwitchSourceBottomSheet(
                targetSong = song,
                alternatives = ui.alternativeSources,
                isLoading = ui.isLoadingAlternatives,
                onSelect = { alt ->
                    if (playback.currentSong?.uniqueKey == song.uniqueKey) {
                        vm.playerController.replaceCurrentSongWithSource(alt)
                    } else {
                        vm.playerController.playSong(alt)
                    }
                    vm.showToast("已切换至 ${alt.sourceEnum().displayName}")
                },
                onDismiss = vm::closeSwitchSource,
            )
        }

        ui.qrLogin?.let { qrState ->
            QrLoginDialog(
                state = qrState,
                onRefresh = { vm.startQrLogin(qrState.source) },
                onDismiss = vm::closeQrLogin,
                onSaveAndOpenApp = qrState.bitmap?.let { bmp ->
                    { vm.saveQrAndOpenApp(qrState.source, bmp) }
                },
            )
        }

        if (ui.updateState.dialogVisible) {
            AppUpdateDialog(
                appName = settings.effectiveAppName,
                state = ui.updateState,
                onDismiss = vm::dismissUpdateDialog,
                onRetryCheck = { vm.checkForUpdates(userInitiated = true) },
                onStartDownload = vm::startUpdateDownload,
                onCancelDownload = vm::cancelUpdateDownload,
                onInstallDownloaded = vm::installDownloadedUpdate,
                onOpenReleasePage = vm::openReleasePage,
                onIgnoreVersion = vm::ignoreLatestUpdateVersion,
            )
        }

    }
}
