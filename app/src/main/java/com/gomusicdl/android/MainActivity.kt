package com.gomusicdl.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.player.DesktopLyricsPermissionActivity
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.WebLoginActivity
import com.gomusicdl.android.ui.adaptive.rememberAdaptiveWindowLayout
import com.gomusicdl.android.ui.navigation.AppBackStackResolver
import com.gomusicdl.android.ui.navigation.BackNavigationAction
import com.gomusicdl.android.ui.navigation.MainTabRoute
import com.gomusicdl.android.ui.components.AddToCollectionDialog
import com.gomusicdl.android.ui.components.AppUpdateDialog
import com.gomusicdl.android.ui.components.BackupRestorePreviewDialog
import com.gomusicdl.android.ui.components.DiagnosticLogViewerDialog
import com.gomusicdl.android.ui.components.EqualizerBottomSheet
import com.gomusicdl.android.ui.components.LaunchSplash
import com.gomusicdl.android.ui.components.MiniPlayerBar
import com.gomusicdl.android.ui.components.OverlayPermissionBottomCard
import com.gomusicdl.android.ui.components.PaceMark
import com.gomusicdl.android.ui.components.DownloadQualityDialog
import com.gomusicdl.android.ui.components.QrLoginDialog
import com.gomusicdl.android.ui.components.StartupPermissionPlanner
import com.gomusicdl.android.ui.components.StartupPermissionStatus
import com.gomusicdl.android.ui.components.StartupPermissionStep
import com.gomusicdl.android.ui.components.SurroundAudioBottomSheet
import com.gomusicdl.android.ui.components.SwitchSourceBottomSheet
import com.gomusicdl.android.ui.components.SongDetailsSheet
import com.gomusicdl.android.ui.components.SongShareSheet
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

    private val vm: AppViewModel by viewModels { AppViewModel.Factory }

    private var runningPermissionGuide: Boolean = false
    private var awaitingOverlayGuideReturn: Boolean = false
    private var showOverlayPermissionCard by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.scanLocalMusic()
        vm.onAppResumed()
        if (runningPermissionGuide) {
            advanceFirstLaunchPermissions(after = StartupPermissionStep.RUNTIME_PERMISSIONS)
        }
    }

    private val batteryPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        vm.onAppResumed()
        if (runningPermissionGuide) {
            advanceFirstLaunchPermissions(after = StartupPermissionStep.BATTERY_OPTIMIZATION)
        }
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

    private val deleteLocalAudioLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        vm.onLocalDeleteConsentResult(result.resultCode == RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runningPermissionGuide = savedInstanceState?.getBoolean(STATE_RUNNING_PERMISSION_GUIDE, false) == true
        awaitingOverlayGuideReturn = savedInstanceState?.getBoolean(STATE_AWAITING_OVERLAY_RETURN, false) == true
        handleIncomingIntent(intent)

        setContent {
            val settings by vm.repository.settings.collectAsState()
            val pendingLocalDelete by vm.pendingLocalDeleteRequest.collectAsState()
            var splashVisible by rememberSaveable { mutableStateOf(true) }
            var splashSeq by rememberSaveable { mutableIntStateOf(0) }
            var launchSequenceHandled by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(pendingLocalDelete) {
                val req = pendingLocalDelete ?: return@LaunchedEffect
                runCatching {
                    deleteLocalAudioLauncher.launch(IntentSenderRequest.Builder(req.intentSender).build())
                }.onFailure {
                    vm.onLocalDeleteConsentResult(false)
                }
            }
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
                                onFinished = {
                                    splashVisible = false
                                    if (!launchSequenceHandled) {
                                        launchSequenceHandled = true
                                        vm.onLaunchSplashFinished()
                                        startFirstLaunchPermissionGuideIfNeeded()
                                    }
                                },
                                coverMode = settings.splashCoverMode,
                                customSplashPath = settings.customSplashPath,
                                appName = settings.effectiveAppName,
                            )
                        }
                    }
                    if (showOverlayPermissionCard) {
                        OverlayPermissionBottomCard(
                            appName = settings.effectiveAppName,
                            onDismiss = {
                                showOverlayPermissionCard = false
                                finishFirstLaunchPermissionGuide()
                            },
                            onConfirm = {
                                showOverlayPermissionCard = false
                                openOverlayPermissionSettingsDirect()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_RUNNING_PERMISSION_GUIDE, runningPermissionGuide)
        outState.putBoolean(STATE_AWAITING_OVERLAY_RETURN, awaitingOverlayGuideReturn)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        val settings = vm.repository.settings.value
        AppAppearanceManager.applyTaskDescription(this, settings.effectiveAppName, settings.appIconPreset)
        vm.onAppResumed()
        if (awaitingOverlayGuideReturn) {
            awaitingOverlayGuideReturn = false
            finishFirstLaunchPermissionGuide()
            if (Settings.canDrawOverlays(this)) {
                vm.setDesktopLyricsEnabled(true)
            }
        }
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

    private fun currentPermissionStatus(): StartupPermissionStatus {
        val missingRuntime = StartupPermissionPlanner.missingRuntimePermissions(Build.VERSION.SDK_INT) { perm ->
            ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
        }
        val ignoringBattery = getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(packageName) == true
        val overlayAllowed = Settings.canDrawOverlays(this)
        return StartupPermissionStatus(
            missingRuntimePermissions = missingRuntime,
            ignoringBatteryOptimizations = ignoringBattery,
            overlayAllowed = overlayAllowed,
        )
    }

    private fun startFirstLaunchPermissionGuideIfNeeded() {
        if (vm.repository.isInitialPermissionGuideCompleted() || runningPermissionGuide) return
        runningPermissionGuide = true
        advanceFirstLaunchPermissions(after = null)
    }

    private fun finishFirstLaunchPermissionGuide() {
        runningPermissionGuide = false
        vm.repository.markInitialPermissionGuideCompleted()
    }

    @SuppressLint("BatteryLife")
    private fun advanceFirstLaunchPermissions(after: StartupPermissionStep?) {
        val status = currentPermissionStatus()
        when (StartupPermissionPlanner.nextStep(after, status)) {
            StartupPermissionStep.RUNTIME_PERMISSIONS -> {
                permissionLauncher.launch(status.missingRuntimePermissions.toTypedArray())
            }
            StartupPermissionStep.BATTERY_OPTIMIZATION -> {
                val direct = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", packageName, null),
                )
                runCatching { batteryPermissionLauncher.launch(direct) }
                    .onFailure {
                        advanceFirstLaunchPermissions(after = StartupPermissionStep.BATTERY_OPTIMIZATION)
                    }
            }
            StartupPermissionStep.OVERLAY_PERMISSION -> {
                showOverlayPermissionCard = true
            }
            StartupPermissionStep.COMPLETED -> {
                finishFirstLaunchPermissionGuide()
            }
        }
    }

    private fun openOverlayPermissionSettingsDirect() {
        val pkgUri = Uri.fromParts("package", packageName, null)
        val destinations = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri),
        )
        for (destination in destinations) {
            if (runCatching {
                    awaitingOverlayGuideReturn = true
                    startActivity(destination)
                }.isSuccess
            ) {
                return
            }
        }
        awaitingOverlayGuideReturn = false
        finishFirstLaunchPermissionGuide()
    }

    companion object {
        private const val STATE_RUNNING_PERMISSION_GUIDE = "running_permission_guide"
        private const val STATE_AWAITING_OVERLAY_RETURN = "awaiting_overlay_return"
    }
}

private fun tabIconFor(route: MainTabRoute): ImageVector = when (route) {
    MainTabRoute.SEARCH -> Icons.Rounded.Search
    MainTabRoute.DISCOVER -> Icons.Rounded.Explore
    MainTabRoute.DOWNLOADS -> Icons.Rounded.Download
    MainTabRoute.LIBRARY -> Icons.Rounded.LibraryMusic
    MainTabRoute.SETTINGS -> Icons.Rounded.Settings
}

@Composable
private fun TabBadgedIcon(
    route: MainTabRoute,
    activeDownloadCount: Int,
    hasUpdate: Boolean,
) {
    val icon = tabIconFor(route)
    if (route == MainTabRoute.DOWNLOADS && activeDownloadCount > 0) {
        BadgedBox(badge = { Badge { Text(activeDownloadCount.toString()) } }) {
            Icon(icon, contentDescription = "$activeDownloadCount 项下载任务")
        }
    } else if (route == MainTabRoute.SETTINGS && hasUpdate) {
        BadgedBox(badge = { Badge() }) {
            Icon(icon, contentDescription = "有可用更新")
        }
    } else {
        Icon(icon, contentDescription = null) // Navigation items already announce their text label.
    }
}

@SuppressLint("BatteryLife")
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
    val adaptive = rememberAdaptiveWindowLayout()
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

    val backAction = AppBackStackResolver.resolveBackAction(
        diagnosticViewerVisible = ui.diagnosticViewerVisible,
        showSurroundSheet = ui.showSurroundSheet,
        showEqualizerSheet = ui.showEqualizerSheet,
        showQueueSheet = ui.showQueueSheet,
        showNowPlaying = ui.showNowPlaying,
        hasDetailPage = ui.detailPage != null,
        detailBatchMode = ui.detailPage?.batchMode == true,
        detailIsReordering = ui.detailPage?.isReordering == true,
        detailSearchVisible = ui.detailPage?.searchVisible == true,
        showSearchPage = ui.showSearchPage,
        activeTab = ui.activeTab,
        homeTab = MainTabRoute.DISCOVER,
    )
    BackHandler(enabled = backAction != BackNavigationAction.NONE) {
        vm.handleBackNavigation()
    }

    val activeDownloadCount = downloadTasks.count { it.status.isActive }
    val colors = MaterialTheme.colorScheme
    // Minimize and reopen the player without resetting the workout controls.
    // This is a transient UI preference, not a new persisted setting.
    var workout by rememberSaveable { mutableStateOf(false) }

    val renderActiveTabScreen: @Composable () -> Unit = {
        if (ui.showSearchPage) {
            SearchScreen(
                ui = ui,
                settings = settings,
                playback = playback,
                searchHistory = searchHistory,
                favorites = favorites,
                vm = vm,
                onBack = vm::closeSearch,
            )
        } else when (ui.activeTab) {
            MainTabRoute.SEARCH,
            MainTabRoute.DISCOVER -> DiscoverScreen(
                ui = ui,
                cookies = cookies,
                onWebLogin = onWebLogin,
                vm = vm,
                brandName = settings.effectiveAppName,
                onOpenSearch = { vm.openSearch(returnToPlayer = false) },
            )
            MainTabRoute.DOWNLOADS -> DownloadsScreen(
                tasks = downloadTasks,
                ui = ui,
                playback = playback,
                favorites = favorites,
                vm = vm,
            )
            MainTabRoute.LIBRARY -> LibraryScreen(
                ui = ui,
                favorites = favorites,
                recentPlayed = recentPlayed,
                collections = collections,
                listeningStats = listeningStats,
                cookies = cookies,
                onWebLogin = onWebLogin,
                onImportM3u8 = onImportM3u8,
                vm = vm,
            )
            MainTabRoute.SETTINGS -> SettingsScreen(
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
                diagnosticSummary = ui.diagnosticSummary,
                onOpenLyricsPermission = { enableOnGrant ->
                    context.startActivity(DesktopLyricsPermissionActivity.intent(context, enableOnGrant))
                },
                onOpenBatterySettings = {
                    val pkgUri = Uri.fromParts("package", context.packageName, null)
                    val directRequest = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val batteryList = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (!ui.ignoringBatteryOptimizations) {
                        runCatching { context.startActivity(directRequest) }
                            .onFailure {
                                runCatching { context.startActivity(batteryList) }
                                    .onFailure { runCatching { context.startActivity(appDetails) } }
                            }
                    } else {
                        runCatching { context.startActivity(batteryList) }
                            .onFailure { runCatching { context.startActivity(appDetails) } }
                    }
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
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (adaptive.useNavigationRail) {
            // Foldable / Landscape / Tablet Adaptive Layout (NavigationRail + Optional Side-by-Side Master-Detail)
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    NavigationRail(containerColor = colors.surface) {
                        if (adaptive.heightDp >= 600) PaceMark(Modifier.padding(vertical = 18.dp))
                        Column(
                            modifier = Modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            MainTabRoute.bottomBarTabs.forEach { route ->
                                NavigationRailItem(
                                    selected = !ui.showSearchPage && ui.activeTab == route,
                                    onClick = { vm.selectTab(route, closeDetail = !adaptive.useMasterDetailSplitPane) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = colors.onPrimary,
                                        selectedTextColor = colors.primary,
                                        indicatorColor = colors.primary,
                                    ),
                                    icon = { TabBadgedIcon(route, activeDownloadCount, ui.updateState.hasUpdate) },
                                    label = { Text(route.label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }
                    VerticalDivider(thickness = 0.5.dp)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            val activeDetail = ui.detailPage
                            if (adaptive.useMasterDetailSplitPane && activeDetail != null) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                    ) {
                                        renderActiveTabScreen()
                                    }
                                    VerticalDivider(thickness = 0.5.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1.08f)
                                            .fillMaxHeight(),
                                    ) {
                                        DetailPageOverlay(
                                            detail = activeDetail,
                                            playback = playback,
                                            favorites = favorites,
                                            onExportM3u8 = { onExportM3u8(activeDetail.title) },
                                            vm = vm,
                                        )
                                    }
                                }
                            } else {
                                renderActiveTabScreen()
                                activeDetail?.let { detail ->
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
                        MiniPlayerBar(
                            state = playback,
                            onOpenFullPlayer = { vm.setShowNowPlaying(true) },
                            onTogglePlay = vm.playerController::togglePlayPause,
                            onNext = vm.playerController::playNext,
                            onOpenQueue = { vm.setShowQueueSheet(true) },
                        )
                    }
                }
            }
        } else {
            // Compact Phone Portrait Layout (Bottom NavigationBar + Stacked Overlay)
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
                        NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                            val bottomTabs = MainTabRoute.bottomBarTabs
                            val shortLabels = adaptive.widthDp / bottomTabs.size < 16 + 36 * LocalDensity.current.fontScale
                            bottomTabs.forEach { route ->
                                NavigationBarItem(
                                    selected = !ui.showSearchPage && ui.activeTab == route,
                                    onClick = { vm.selectTab(route, closeDetail = true) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colors.onPrimary,
                                        selectedTextColor = colors.primary,
                                        indicatorColor = colors.primary,
                                    ),
                                    icon = {
                                        TabBadgedIcon(
                                            route = route,
                                            activeDownloadCount = activeDownloadCount,
                                            hasUpdate = ui.updateState.hasUpdate,
                                        )
                                    },
                                    label = {
                                        if (shortLabels && route == MainTabRoute.LIBRARY) {
                                            Text("曲库", style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.clearAndSetSemantics { contentDescription = route.label })
                                        } else Text(route.label, style = MaterialTheme.typography.labelSmall)
                                    },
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
                    renderActiveTabScreen()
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
        }

        // Full-Screen Now Playing overlay (also serves as the default launch home screen)
        if (ui.showNowPlaying) {
            NowPlayingFullScreen(
                state = playback,
                settings = settings,
                isFavorite = playback.currentSong?.let(vm.repository::isFavorite) == true,
                workout = workout,
                onToggleWorkout = { workout = !workout },
                vm = vm,
                onClose = { vm.setShowNowPlaying(false) },
                favorites = favorites,
                recentPlayed = recentPlayed,
                onOpenSearch = { vm.openSearch(returnToPlayer = true) },
                onGoDiscover = { vm.selectTab(MainTabRoute.DISCOVER) },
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

        if (ui.showSurroundSheet) {
            SurroundAudioBottomSheet(
                settings = settings,
                vm = vm,
                onDismiss = { vm.setShowSurroundSheet(false) },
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

        ui.songDetails?.let { SongDetailsSheet(it, playback, vm) }
        ui.pendingDownload?.let { DownloadQualityDialog(it, vm) }
        ui.songToShare?.let { SongShareSheet(it, vm::closeSongShare) }
        ui.songForSwitchSource?.let { song ->
            SwitchSourceBottomSheet(
                targetSong = song,
                alternatives = ui.alternativeSources,
                isLoading = ui.isLoadingAlternatives,
                onSelect = { alt ->
                    vm.playerController.playSelectedSource(song, alt)
                },
                showRestore = playback.currentSong?.uniqueKey == song.uniqueKey && playback.selectedSourceSong != null,
                preferDownloads = settings.preferLocalDownloadedPlayback,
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

        if (ui.diagnosticViewerVisible) {
            DiagnosticLogViewerDialog(
                reportText = ui.diagnosticPreviewText,
                onDismiss = vm::dismissDiagnosticViewer,
                onCopyAll = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (cm != null && ui.diagnosticPreviewText.isNotBlank()) {
                        cm.setPrimaryClip(ClipData.newPlainText("GoMusicDiagnosticLog", ui.diagnosticPreviewText))
                        vm.showToast("已复制脱敏诊断日志到剪贴板")
                    }
                },
                onShareFile = vm::shareDiagnosticReport,
                onClearLogs = vm::clearDiagnosticLogs,
            )
        }

    }
}
