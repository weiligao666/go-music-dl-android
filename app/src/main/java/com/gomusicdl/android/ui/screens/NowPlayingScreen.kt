package com.gomusicdl.android.ui.screens

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.WaveformMode
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.player.PlayerController
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.LyricsToolsBottomSheet
import com.gomusicdl.android.ui.components.PaceMark
import com.gomusicdl.android.ui.components.PlaybackWaveformView
import com.gomusicdl.android.ui.components.WaveformStyleButton
import com.gomusicdl.android.ui.components.SourcePill
import com.gomusicdl.android.ui.components.SurroundHighlightCard
import com.gomusicdl.android.ui.components.TagPill
import com.gomusicdl.android.ui.theme.CoverColors
import com.gomusicdl.android.ui.theme.CoverPaletteExtractor
import com.gomusicdl.android.ui.theme.Pace
import com.gomusicdl.android.ui.theme.positive
import java.text.BreakIterator
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowPlayingFullScreen(
    state: PlaybackUiState,
    settings: AppSettings,
    isFavorite: Boolean,
    workout: Boolean,
    onToggleWorkout: () -> Unit,
    vm: AppViewModel,
    onClose: () -> Unit,
    favorites: List<Song> = emptyList(),
    recentPlayed: List<Song> = emptyList(),
    onOpenSearch: (() -> Unit)? = null,
    onGoDiscover: (() -> Unit)? = null,
) {
    val song = state.currentSong
    if (song == null) {
        EmptyPlayerHomeScreen(
            brandName = settings.effectiveAppName,
            favorites = favorites,
            recentPlayed = recentPlayed,
            onClose = onClose,
            onPlayFavorites = {
                if (favorites.isNotEmpty()) vm.playerController.playSong(favorites.first(), favorites)
            },
            onPlayRecent = {
                if (recentPlayed.isNotEmpty()) vm.playerController.playSong(recentPlayed.first(), recentPlayed)
            },
            onOpenSearch = onOpenSearch ?: { vm.openSearch(returnToPlayer = true) },
            onGoDiscover = onGoDiscover ?: onClose,
        )
        return
    }
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    val compactTitleThreshold = if (onOpenSearch != null) 392 else 344
    val compactTitle = LocalConfiguration.current.screenWidthDp < compactTitleThreshold * LocalDensity.current.fontScale
    var showLyricsView by rememberSaveable { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showLyricToolsSheet by remember { mutableStateOf(false) }

    // Enable 60ms smooth ticker while full player is open so karaoke lyrics sweep smoothly
    DisposableEffect(Unit) {
        vm.playerController.setHighFrequencyTicker(true)
        onDispose { vm.playerController.setHighFrequencyTicker(false) }
    }

    // Extract dynamic dominant colors from album cover
    val fallbackPrimary = MaterialTheme.colorScheme.primaryContainer
    val fallbackSecondary = MaterialTheme.colorScheme.secondaryContainer
    var extractedColors by remember(song.cover) { mutableStateOf<CoverColors?>(null) }
    LaunchedEffect(song.cover) {
        extractedColors = if (song.cover.isNotBlank()) {
            CoverPaletteExtractor.extractFromUrl(context, song.cover)
        } else null
    }
    val animatedPrimary by animateColorAsState(
        targetValue = extractedColors?.primary ?: fallbackPrimary,
        animationSpec = tween(durationMillis = 650),
        label = "cover_primary",
    )
    val animatedSecondary by animateColorAsState(
        targetValue = extractedColors?.secondary ?: fallbackSecondary,
        animationSpec = tween(durationMillis = 650),
        label = "cover_secondary",
    )

    if (showLyricToolsSheet) {
        LyricsToolsBottomSheet(
            state = state,
            settings = settings,
            candidates = ui.lyricSearchCandidates,
            isSearching = ui.isSearchingLyrics,
            vm = vm,
            onDismiss = { showLyricToolsSheet = false },
        )
    }

    if (showSpeedDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text("播放倍速") },
            text = {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                        FilterChip(
                            selected = state.playbackSpeed == spd,
                            onClick = { vm.playerController.setPlaybackSpeed(spd); showSpeedDialog = false },
                            label = { Text("$spd×") },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSpeedDialog = false }) { Text("关闭") } },
        )
    }

    if (showTimerDialog) {
        var customMinInput by remember { mutableStateOf("") }
        val remainMin = if (state.sleepTimerEndMs > System.currentTimeMillis()) {
            ((state.sleepTimerEndMs - System.currentTimeMillis() + 59_999L) / 60_000L).toInt()
        } else 0
        AlertDialog(
            onDismissRequest = { showTimerDialog = false },
            title = { Text("睡眠定时器") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.sleepAfterCurrentTrack) {
                        Text(
                            "当前状态：播完当前歌曲后自动暂停",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else if (remainMin > 0) {
                        Text(
                            "当前剩余：约 $remainMin 分钟（最后 10 秒音量渐弱）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        Text(
                            "定时结束前 10 秒将自动平滑降低音量后暂停",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            vm.playerController.setSleepAfterCurrentTrack(!state.sleepAfterCurrentTrack)
                            showTimerDialog = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.sleepAfterCurrentTrack) "✓ 播完当前这首歌后暂停（点此取消）" else "播完当前这首歌后暂停")
                    }
                    HorizontalDivider(thickness = 0.5.dp)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        maxItemsInEachRow = 3,
                    ) {
                        listOf(15, 30, 45, 60, 90).forEach { min ->
                            OutlinedButton(
                                onClick = { vm.playerController.setSleepTimerMinutes(min); showTimerDialog = false },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) { Text("${min}分", style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customMinInput,
                            onValueChange = { s -> customMinInput = s.filter { it.isDigit() }.take(3) },
                            label = { Text("自定义分钟 (1~360)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = (customMinInput.toIntOrNull() ?: 0) in 1..360,
                            onClick = {
                                val mins = customMinInput.toIntOrNull() ?: return@Button
                                vm.playerController.setSleepTimerMinutes(mins)
                                showTimerDialog = false
                            },
                        ) { Text("设定") }
                    }
                }
            },
            dismissButton = {
                if (state.isSleepTimerActive) {
                    TextButton(onClick = {
                        vm.playerController.setSleepTimerMinutes(0)
                        showTimerDialog = false
                    }) { Text("取消定时", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = { showTimerDialog = false }) { Text("返回") } },
        )
    }

    if (showQualityDialog) {
        val stream = state.resolvedStream
        val inferredActual = stream?.let { AudioQuality.inferFromStream(it.ext, it.bitrate, it.isPreview) }
        val selectedTarget = state.activeQuality ?: settings.defaultQuality
        val actualDesc = when {
            stream == null -> "暂未解析音质"
            stream.isPreview -> "试听片段 · ${stream.ext.uppercase()}${if (stream.bitrate > 0) " ${stream.bitrate}k" else ""}"
            else -> buildString {
                if (state.isPlayingOfflineLocal) append("本地离线 · ")
                append(stream.ext.uppercase().ifBlank { "AUDIO" })
                if (stream.bitrate > 0) append(" ${stream.bitrate}k")
                if (inferredActual != null) append("（${inferredActual.label}）")
            }
        }
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("当前歌曲音质与环绕声") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SurroundHighlightCard(
                        enabled = settings.surroundEnabled,
                        preset = settings.surroundPreset,
                        strengthPercent = settings.normalizedSurroundStrength,
                        onToggle = vm::setSurroundEnabled,
                        onOpenDetail = {
                            showQualityDialog = false
                            vm.setShowSurroundSheet(true)
                        },
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "当前播放：$actualDesc",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "当前偏好：${selectedTarget.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (selectedTarget == AudioQuality.AUTO && !state.isResolving &&
                                inferredActual in setOf(AudioQuality.LOW, AudioQuality.STANDARD, AudioQuality.HIGHER) &&
                                state.currentSong?.isLocal == false && state.currentSong?.source != MusicSource.PODCAST.id
                            ) {
                                val hint = when {
                                    state.isPlayingOfflineLocal -> "正在播放已下载的文件。再点「自动最高音质」可尝试在线音源。"
                                    state.selectedSourceSong != null -> "当前已手选音源。可在换源菜单中尝试其他平台。"
                                    !settings.autoSwitchSource -> "自动跨平台换源已关闭，当前只在原平台选音质。"
                                    else -> "本次未选到更高音质。再点「自动最高音质」可重新查找。"
                                }
                                Text(hint, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    AudioQuality.userSelectable.forEach { q ->
                        val isTarget = selectedTarget == q
                        val isActual = inferredActual == q
                        Surface(
                            onClick = { vm.playerController.switchCurrentQuality(q); showQualityDialog = false },
                            shape = MaterialTheme.shapes.medium,
                            color = when {
                                isTarget -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                isActual -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                                else -> Color.Transparent
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = q.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isTarget || isActual) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isTarget) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isActual && !isTarget) {
                                    TagPill("实际播放", MaterialTheme.colorScheme.secondary)
                                }
                                if (isTarget) {
                                    TagPill(if (isActual) "当前播放" else "已选", MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "已选中",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showQualityDialog = false }) { Text("关闭") } },
        )
    }

    val colors = MaterialTheme.colorScheme
    val bgBrush = remember(animatedPrimary, animatedSecondary, colors.background) {
        Brush.verticalGradient(
            0f to colors.background,
            .39f to animatedPrimary.copy(alpha = .29f),
            .59f to animatedSecondary.copy(alpha = .19f),
            .8f to colors.background,
        )
    }
    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Box(contentAlignment = Alignment.TopCenter) {
            // Keep the cover tint behind the art, never behind the transport or lyric text.
            if (song.cover.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AsyncImage(
                    model = song.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(56.dp)
                        .alpha(.19f),
                )
            }
            Box(Modifier.matchParentSize().background(bgBrush))
            Column(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .widthIn(max = 1120.dp)
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "返回发现页", modifier = Modifier.size(30.dp))
                    }
                    Column(
                        Modifier.weight(1f)
                            .clickable(role = Role.Button, onClickLabel = "查看单曲详情") { vm.openSongDetails(song) }
                            .padding(end = 6.dp),
                    ) {
                        Text(
                            song.name, style = if (workout) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            song.artist.ifBlank { "未知歌手" }, style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val workoutLabel = if (workout) "退出运动" else "运动"
                    FilledTonalButton(
                        onClick = onToggleWorkout,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (workout) Pace.Ink else colors.primaryContainer,
                            contentColor = if (workout) Pace.Volt else colors.onPrimaryContainer,
                        ),
                        modifier = (if (compactTitle) Modifier.size(48.dp) else Modifier.heightIn(min = 48.dp)).semantics {
                            stateDescription = if (workout) "运动大键已开启" else "标准按键"
                        },
                        contentPadding = if (compactTitle) PaddingValues(0.dp) else PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.DirectionsRun,
                            contentDescription = if (compactTitle) workoutLabel else null,
                            modifier = Modifier.size(if (compactTitle) 24.dp else 20.dp),
                        )
                        if (!compactTitle) {
                            Spacer(Modifier.width(4.dp))
                            Text(workoutLabel, maxLines = 1)
                        }
                    }
                    IconButton(onClick = { vm.openSwitchSource(song) }) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = "换源")
                    }
                    if (onOpenSearch != null) {
                        IconButton(onClick = onOpenSearch) {
                            Icon(Icons.Default.Search, contentDescription = "搜索音乐", modifier = Modifier.size(26.dp))
                        }
                    }
                }

                PlayerLayout(
                    stage = { modifier ->
                        PlayerStage(
                            state, settings, vm, showLyricsView, animatedPrimary, modifier,
                            onToggleView = { showLyricsView = !showLyricsView },
                            onTools = { showLyricToolsSheet = true },
                        )
                    },
                    controls = {
                        PlaybackDeck(
                            state, settings, vm, isFavorite, workout,
                            onQuality = { showQualityDialog = true },
                            onSpeed = { showSpeedDialog = true },
                            onTimer = { showTimerDialog = true },
                        )
                    },
                    queue = { modifier ->
                        TabletQueue(state.queue, state.currentIndex, vm.playerController, modifier) {
                            vm.setShowQueueSheet(true)
                        }
                    },
                )
            }
        }
    }
}

/** Keep transport below the artwork when height permits; split them in short windows. */
@Composable
private fun PlayerLayout(
    stage: @Composable (Modifier) -> Unit,
    controls: @Composable () -> Unit,
    queue: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (maxWidth >= 800.dp && maxHeight >= 560.dp) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.1f).fillMaxHeight()) {
                    stage(Modifier.weight(1f).fillMaxWidth())
                    controls()
                }
                queue(Modifier.weight(1f).padding(top = 8.dp))
            }
        } else if (maxWidth >= 536.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                stage(Modifier.weight(1f).fillMaxHeight())
                Column(
                    modifier = Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) { controls() }
            }
        } else {
            // In a very short split-screen window keep the lyrics viewport finite even
            // when the containing column scrolls. Never nest an unbounded LazyColumn.
            val compact = maxHeight < 420.dp
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxSize()
                    .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            ) {
                stage(Modifier.fillMaxWidth().then(if (compact) Modifier.height(232.dp) else Modifier.weight(1f)))
                controls()
            }
        }
    }
}

@Composable
private fun PlayerStage(
    state: PlaybackUiState,
    settings: AppSettings,
    vm: AppViewModel,
    lyricsVisible: Boolean,
    coverColor: Color,
    modifier: Modifier,
    onToggleView: () -> Unit,
    onTools: () -> Unit,
) {
    val song = state.currentSong ?: return
    val colors = MaterialTheme.colorScheme
    val isPodcast = song.source == MusicSource.PODCAST.id
    val isUntimedNotes = !state.lyrics.isEmpty && !state.lyrics.isTimed
    val untimedLabel = if (isPodcast) "节目导读" else "纯文本歌词"
    val hasTranslation = remember(state.lyrics) { state.lyrics.lines.any { it.translation.isNotBlank() } }
    val hasRomaji = remember(state.lyrics) { state.lyrics.lines.any { it.romaji.isNotBlank() } }
    val effectiveSecondaryMode = remember(settings.lyricSecondaryMode, hasTranslation, hasRomaji) {
        resolveEffectiveSecondaryMode(settings.lyricSecondaryMode, hasTranslation, hasRomaji)
    }
    val activeIdx = state.lyrics.activeLineIndex(state.effectiveLyricPositionMs)
    val displayIdx = activeIdx.coerceAtLeast(0)
    val displayLine = if (state.lyrics.isTimed) state.lyrics.lines.getOrNull(displayIdx) else null
    var expandedWaveform by rememberSaveable { mutableStateOf(false) }
    fun returnToCover() {
        expandedWaveform = false
        onToggleView()
    }
    val toolScroll = rememberScrollState()
    LaunchedEffect(lyricsVisible) {
        if (lyricsVisible) toolScroll.scrollTo(0)
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier.horizontalScroll(toolScroll),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = lyricsVisible,
                onClick = { if (lyricsVisible) returnToCover() else onToggleView() },
                label = {
                    Text(
                        when {
                            lyricsVisible -> "返回封面"
                            isUntimedNotes -> untimedLabel
                            isPodcast -> "同步字幕"
                            else -> "全屏歌词"
                        }
                    )
                },
                shape = CircleShape,
            )
            if (lyricsVisible && displayLine != null) {
                LyricHighlightMenu(settings.lyricHighlightMode, displayLine) { mode ->
                    vm.updateSettings { it.copy(lyricHighlightMode = mode) }
                }
            }
            WaveformStyleButton(settings) { style, mode, enabled ->
                if (!enabled) expandedWaveform = false
                vm.updateSettings { it.copy(waveformStyle = style, waveformMode = mode, waveformEnabled = enabled) }
            }
            if (hasTranslation || hasRomaji) {
                FilterChip(
                    selected = effectiveSecondaryMode != LyricSecondaryMode.OFF,
                    onClick = {
                        val mode = effectiveSecondaryMode.next(hasTranslation, hasRomaji)
                        vm.updateSettings { it.copy(lyricSecondaryMode = mode) }
                    },
                    label = { Text(effectiveSecondaryMode.shortLabel) },
                    shape = CircleShape,
                )
            }
            FilterChip(
                selected = state.lyricOffsetMs != 0L || state.hasCustomLyricOverride,
                onClick = onTools,
                leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(16.dp)) },
                label = { Text("调词") },
                shape = CircleShape,
            )
            val selected = state.selectedSourceSong
            val actual = state.actualSong
            if (selected != null) {
                TagPill("手选 ${selected.sourceEnum().shortName}", colors.primary)
                TextButton(
                    onClick = { vm.playerController.playSelectedSource(song, song) },
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text(if (song.isLocal) "恢复本地播放" else "恢复自动选源", maxLines = 1)
                }
            } else if (!state.isPlayingOfflineLocal && actual != null && actual.source != song.source) {
                TagPill("实播 ${actual.sourceEnum().shortName}", colors.primary)
            }
            SourcePill(song.source)
            if (state.isPlayingOfflineLocal && (!song.isLocal || selected != null)) TagPill("本地播放", colors.positive)
            if (isPodcast && displayLine != null) TagPill("同步字幕", colors.positive)
            if (isPodcast && isUntimedNotes) TagPill("导读", colors.onSurfaceVariant)
            if (!lyricsVisible && displayLine != null) TagPill(settings.lyricHighlightMode.statusLabel(displayLine), colors.secondary)
        }
        val notice = state.errorMessage.ifEmpty { state.statusNotice.ifEmpty { state.heartNotice } }
        if (notice.isNotEmpty()) {
            Text(
                notice, style = MaterialTheme.typography.labelSmall,
                color = if (state.errorMessage.isNotEmpty()) colors.error else colors.primary,
                maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
            )
        }
        if (lyricsVisible) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge, color = colors.surface.copy(alpha = .94f),
                modifier = Modifier.fillMaxSize().lyricTap(::returnToCover).padding(vertical = 4.dp),
            ) {
                if (state.lyrics.isEmpty) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    ) {
                        if (state.isLoadingLyrics) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp).lyricTap({}), strokeWidth = 2.5.dp)
                            Text(
                                if (isPodcast) "正在加载英文原文与中文翻译…" else "正在加载歌词…",
                                modifier = Modifier.lyricTap({}),
                                color = colors.onSurfaceVariant,
                            )
                        } else {
                            Text(if (isPodcast) "暂无本集英文字幕" else "暂未匹配到歌词", modifier = Modifier.lyricTap({}), color = colors.onSurfaceVariant)
                            if (!isPodcast) {
                                TextButton(onClick = { vm.playerController.reloadImportedLyrics(song.uniqueKey) }) {
                                    Text("重新加载歌词")
                                }
                                OutlinedButton(onClick = onTools) { Text("手动搜词匹配") }
                            }
                        }
                    }
                } else if (isUntimedNotes) {
                    UntimedShowNotesView(state, settings, effectiveSecondaryMode)
                } else {
                    SyncedLyrics(state, settings, effectiveSecondaryMode, activeIdx, vm.playerController)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().clickable(
                    role = Role.Button,
                    onClickLabel = if (isUntimedNotes) "查看$untimedLabel" else "查看同步歌词",
                    onClick = onToggleView,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val scale by animateFloatAsState(
                    targetValue = if (state.isPlaying) 1f else .94f,
                    animationSpec = spring(stiffness = Spring.StiffnessLow), label = "cover_scale",
                )
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val expanded = settings.waveformEnabled && expandedWaveform
                    val stripHeight = if (settings.waveformMode == WaveformMode.RIPPLE) {
                        (maxHeight * .42f).coerceIn(62.dp, 148.dp)
                    } else (maxHeight * .22f).coerceIn(40.dp, 82.dp)
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!expanded) {
                            Box(Modifier.weight(1f).fillMaxWidth(.85f).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                CoverArt(
                                    url = song.cover,
                                    modifier = Modifier.widthIn(max = 420.dp).aspectRatio(1f)
                                        .scale(scale)
                                        .shadow(
                                            elevation = if (state.isPlaying) 18.dp else 6.dp,
                                            shape = RoundedCornerShape(28.dp), ambientColor = coverColor, spotColor = coverColor,
                                        ),
                                    cornerRadius = 28,
                                )
                            }
                        }
                        if (settings.waveformEnabled) {
                            PlaybackWaveformView(
                                style = settings.waveformStyle,
                                mode = settings.waveformMode,
                                trackKey = (state.actualSong ?: song).uniqueKey,
                                playing = state.isPlaying,
                                positionMs = state.positionMs,
                                expanded = expanded,
                                onToggle = { expandedWaveform = !expanded },
                                modifier = Modifier.fillMaxWidth().then(
                                    if (expanded) Modifier.weight(1f) else Modifier.height(stripHeight)
                                ),
                            )
                        }
                    }
                }
                if (isUntimedNotes) {
                    Text(
                        text = if (state.isLoadingLyrics) {
                            "$untimedLabel · 正在补充中文译文，轻触封面查看"
                        } else {
                            "暂无时间轴 · 轻触封面查看$untimedLabel"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    val line = displayLine
                    if (line == null) {
                        Text(
                            text = when {
                                state.isLoadingLyrics && isPodcast -> "正在加载官方逐句字幕与中文翻译…"
                                state.isLoadingLyrics -> "正在加载同步歌词…"
                                expandedWaveform && settings.waveformEnabled -> "轻触音纹返回封面"
                                isPodcast -> "本集暂无逐句时间轴字幕"
                                else -> "轻触封面查看同步歌词"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        KaraokeLyricLine(
                            line, state.effectiveLyricPositionMs, true, settings.lyricFontSizeSp,
                            highlightMode = settings.lyricHighlightMode,
                            activeColor = colors.primary, inactiveColor = colors.onSurfaceVariant, maxLines = 2,
                        )
                        val secondary = when (effectiveSecondaryMode) {
                            LyricSecondaryMode.OFF -> false
                            LyricSecondaryMode.TRANSLATION -> line.translation.isNotBlank()
                            LyricSecondaryMode.ROMAJI -> line.romaji.isNotBlank()
                            LyricSecondaryMode.BOTH -> line.translation.isNotBlank() || line.romaji.isNotBlank()
                        }
                        if (secondary) {
                            SecondaryLyricLines(
                                line = line,
                                mode = effectiveSecondaryMode,
                                fontSizeSp = (settings.lyricFontSizeSp - 4).coerceAtLeast(13),
                                isActive = true,
                                compactMaxLines = 2,
                            )
                        } else if (state.isLoadingLyrics && effectiveSecondaryMode != LyricSecondaryMode.OFF) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "正在生成中文翻译…",
                                fontSize = (settings.lyricFontSizeSp - 4).coerceAtLeast(12).sp,
                                color = colors.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        } else {
                            state.lyrics.lines.getOrNull(displayIdx + 1)?.text?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    it, fontSize = (settings.lyricFontSizeSp - 4).coerceAtLeast(12).sp,
                                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun LyricHighlightMenu(mode: LyricHighlightMode, line: LyricLine, onSelect: (LyricHighlightMode) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = mode != LyricHighlightMode.AUTO,
            onClick = { expanded = true },
            label = { Text(mode.statusLabel(line)) },
            trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, "选择歌词高亮方式", Modifier.size(16.dp)) },
            shape = CircleShape,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LyricHighlightMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon = { if (option == mode) Icon(Icons.Default.Check, "已选中") },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun UntimedShowNotesView(
    state: PlaybackUiState,
    settings: AppSettings,
    effectiveSecondaryMode: LyricSecondaryMode,
) {
    val colors = MaterialTheme.colorScheme
    val showTrans = effectiveSecondaryMode == LyricSecondaryMode.TRANSLATION ||
        effectiveSecondaryMode == LyricSecondaryMode.BOTH
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "__notes_banner__") {
            Surface(
                color = colors.secondaryContainer.copy(alpha = 0.65f),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().lyricTap({}),
            ) {
                Text(
                    text = if (state.currentSong?.source == MusicSource.PODCAST.id) {
                        "节目导读 · 该播客源未提供逐句时间轴字幕，仅作静态阅读参考（推荐收听 TED Talks Daily 或「原生逐句字幕」分类体验毫秒级双语同步）"
                    } else if (state.resolvedStream?.isPreview == true) {
                        "试听片段 · 暂无对应时间轴，可上下滑动查看歌词"
                    } else {
                        "纯文本歌词 · 暂无时间轴，可上下滑动查看"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
        itemsIndexed(state.lyrics.lines) { _, line ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LyricText(
                    text = AnnotatedString(line.text),
                    textAlign = TextAlign.Start,
                    onTap = {},
                    fontSize = (settings.lyricFontSizeSp - 1).coerceAtLeast(14).sp,
                    lineHeight = ((settings.lyricFontSizeSp - 1).coerceAtLeast(14) * 1.45f).sp,
                    color = colors.onSurface,
                )
                val showReading = effectiveSecondaryMode == LyricSecondaryMode.ROMAJI ||
                    effectiveSecondaryMode == LyricSecondaryMode.BOTH
                if (showReading && line.romaji.isNotBlank()) {
                    LyricText(
                        text = AnnotatedString(line.romaji),
                        textAlign = TextAlign.Start,
                        onTap = {},
                        fontSize = (settings.lyricFontSizeSp - 3).coerceAtLeast(13).sp,
                        lineHeight = ((settings.lyricFontSizeSp - 3).coerceAtLeast(13) * 1.42f).sp,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (showTrans && line.translation.isNotBlank()) {
                    LyricText(
                        text = AnnotatedString(line.translation),
                        textAlign = TextAlign.Start,
                        onTap = {},
                        fontSize = (settings.lyricFontSizeSp - 3).coerceAtLeast(13).sp,
                        lineHeight = ((settings.lyricFontSizeSp - 3).coerceAtLeast(13) * 1.42f).sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

internal fun resolveEffectiveSecondaryMode(
    savedMode: LyricSecondaryMode,
    hasTranslation: Boolean,
    hasRomaji: Boolean,
): LyricSecondaryMode = when (savedMode) {
    LyricSecondaryMode.OFF -> LyricSecondaryMode.OFF
    LyricSecondaryMode.ROMAJI -> if (!hasRomaji && hasTranslation) LyricSecondaryMode.TRANSLATION else LyricSecondaryMode.ROMAJI
    LyricSecondaryMode.TRANSLATION -> if (!hasTranslation && hasRomaji) LyricSecondaryMode.ROMAJI else LyricSecondaryMode.TRANSLATION
    LyricSecondaryMode.BOTH -> LyricSecondaryMode.BOTH
}

@Composable
private fun SyncedLyrics(
    state: PlaybackUiState,
    settings: AppSettings,
    effectiveSecondaryMode: LyricSecondaryMode,
    activeIdx: Int,
    player: PlayerController,
) {
    val songKey = state.currentSong?.uniqueKey ?: return
    val lyricListState = rememberLazyListState()
    val isLyricListDragged by lyricListState.interactionSource.collectIsDraggedAsState()
    var lyricFollowState by remember { mutableStateOf(LyricScrollFollowState(lastSongKey = songKey)) }
    val viewportHeight by remember { derivedStateOf { lyricListState.layoutInfo.viewportSize.height } }
    LaunchedEffect(songKey) {
        lyricFollowState = lyricFollowState.onSongChanged(songKey)
    }
    LaunchedEffect(isLyricListDragged) {
        if (isLyricListDragged) lyricFollowState = lyricFollowState.onUserDragStarted()
    }
    // This composable is mounted only when lyrics are visible. Wait for measurement
    // before snapping into place, and stay in free browse until an explicit return.
    LaunchedEffect(activeIdx, viewportHeight, lyricFollowState) {
        if (viewportHeight > 0 && lyricFollowState.shouldAutoScroll(true, activeIdx, state.lyrics.lines.size)) {
            val (index, offset) = LyricScrollFollowState.computeScrollTarget(activeIdx, viewportHeight, headerItemCount = 1)
            lyricListState.animateScrollToItem(index, offset)
        }
    }
    val count = state.lyrics.lines.size
    val centeredLyricIdx by remember(count) {
        derivedStateOf {
            val info = lyricListState.layoutInfo
            LyricScrollFollowState.findCenterLyricIndex(
                visibleItems = info.visibleItemsInfo.map { VisibleLyricItem(it.index, it.offset, it.size) },
                viewportCenterY = (info.viewportStartOffset + info.viewportEndOffset) / 2,
                lineCount = count, headerItemCount = 1,
            )
        }
    }
    fun seekLine(line: LyricLine) {
        player.seekTo((line.startMs - state.lyricOffsetMs).coerceAtLeast(0L))
        lyricFollowState = lyricFollowState.onLineTappedToSeek()
    }
    val colors = MaterialTheme.colorScheme
    val height = with(LocalDensity.current) { viewportHeight.toDp() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = lyricListState,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Keep precisely one header item for LyricScrollFollowState's index mapping.
            item { Spacer(Modifier.height(height * .34f)) }
            itemsIndexed(state.lyrics.lines) { idx, line ->
                val active = idx == activeIdx
                val preview = lyricFollowState.isUserBrowsing && isLyricListDragged && idx == centeredLyricIdx
                val lineScale by animateFloatAsState(
                    targetValue = if (active) 1.025f else 1f,
                    animationSpec = tween(220), label = "lyric_scale",
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(when {
                            active -> colors.primaryContainer.copy(alpha = .65f)
                            preview -> colors.secondaryContainer
                            else -> Color.Transparent
                        })
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            onClick("从此句播放") {
                                seekLine(line)
                                true
                            }
                        }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .scale(lineScale),
                ) {
                    KaraokeLyricLine(
                        line = line,
                        positionMs = if (active) state.effectiveLyricPositionMs else 0L,
                        isActive = active,
                        fontSizeSp = if (active) settings.lyricFontSizeSp + 2 else settings.lyricFontSizeSp,
                        highlightMode = settings.lyricHighlightMode,
                        activeColor = colors.primary,
                        inactiveColor = colors.onSurfaceVariant,
                        onSeek = { seekLine(line) },
                    )
                    SecondaryLyricLines(
                        line = line,
                        mode = effectiveSecondaryMode,
                        fontSizeSp = (settings.lyricFontSizeSp - 4).coerceAtLeast(12),
                        isActive = active,
                        compactMaxLines = Int.MAX_VALUE,
                        onSeek = { seekLine(line) },
                    )
                }
            }
            // Only free browsing needs enough space to drag the last line to the seek marker.
            item { Spacer(Modifier.height(height * if (lyricFollowState.isUserBrowsing) .6f else .12f)) }
        }
        val previewLine = if (lyricFollowState.isUserBrowsing) centeredLyricIdx?.let(state.lyrics.lines::getOrNull) else null
        androidx.compose.animation.AnimatedVisibility(
            visible = isLyricListDragged && previewLine != null,
            enter = fadeIn(tween(150)), exit = fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
        ) {
            if (previewLine != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatMs((previewLine.startMs - state.lyricOffsetMs).coerceAtLeast(0L)),
                        style = MaterialTheme.typography.labelMedium, color = Pace.Volt,
                        modifier = Modifier.background(Pace.Ink, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    HorizontalDivider(Modifier.weight(1f), color = colors.primary.copy(alpha = .4f))
                    FilledIconButton(modifier = Modifier.size(48.dp), onClick = { seekLine(previewLine) }) {
                        Icon(Icons.Default.PlayArrow, "从此处播放")
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = lyricFollowState.isUserBrowsing,
            enter = fadeIn(tween(180)), exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
        ) {
            Button(
                onClick = { lyricFollowState = lyricFollowState.onReturnToCurrent() },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Default.MyLocation, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("回到当前歌词")
            }
        }
    }
}

private data class PlaybackAction(val label: String, val icon: ImageVector, val tint: Color, val run: () -> Unit)

@Composable
private fun PlaybackDeck(
    state: PlaybackUiState,
    settings: AppSettings,
    vm: AppViewModel,
    isFavorite: Boolean,
    workout: Boolean,
    onQuality: () -> Unit,
    onSpeed: () -> Unit,
    onTimer: () -> Unit,
) {
    val song = state.currentSong ?: return
    val player = vm.playerController
    val colors = MaterialTheme.colorScheme
    val normal = colors.onSurfaceVariant
    val localSource = (state.selectedSourceSong ?: song).isLocal
    val hasEffect = settings.surroundEnabled || settings.eqEnabled || settings.volumeLevelingEnabled
    val shareSong = state.actualSong ?: state.selectedSourceSong ?: song
    val actions = remember(song, shareSong, hasEffect, state.isSleepTimerActive, state.playbackSpeed, colors, onTimer, onSpeed) {
        buildList {
            add(PlaybackAction("分享音乐", Icons.Default.Share, normal) { vm.openSongShare(shareSong) })
            add(PlaybackAction("单曲详情", Icons.Default.Info, normal) { vm.openSongDetails(song) })
            if (!song.isLocal) add(PlaybackAction("下载歌曲", Icons.Default.Download, normal) { vm.downloadSong(song) })
            add(PlaybackAction("均衡器与音效", Icons.Default.GraphicEq, if (hasEffect) colors.primary else normal) {
                vm.setShowEqualizerSheet(true)
            })
            add(PlaybackAction(
                if (state.isSleepTimerActive) "睡眠定时器 · 已开启" else "睡眠定时器",
                Icons.Default.Timer, if (state.isSleepTimerActive) colors.primary else normal, onTimer,
            ))
            add(PlaybackAction("倍速 · ${state.playbackSpeed}×", Icons.Default.Speed, normal, onSpeed))
            add(PlaybackAction("收藏到歌单", Icons.AutoMirrored.Filled.PlaylistAdd, normal) { vm.openAddToCollection(song) })
        }
    }
    val quality = remember(localSource, state.resolvedStream) {
        if (localSource) "5.1 环绕" else state.resolvedStream?.let { stream ->
            when (AudioQuality.inferFromStream(stream.ext, stream.bitrate, stream.isPreview)) {
                AudioQuality.MASTER -> "母带"
                AudioQuality.HIRES -> "Hi-Res"
                AudioQuality.LOSSLESS -> "无损"
                AudioQuality.HIGH -> "320k"
                AudioQuality.HIGHER -> "192k"
                AudioQuality.STANDARD -> "128k"
                AudioQuality.LOW -> "64k"
                AudioQuality.PREVIEW -> "试听"
                else -> stream.ext.uppercase().ifBlank { "音质" }
            }
        } ?: "音质"
    }
    val queue = { vm.setShowQueueSheet(true) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Give every action its full touch area. On small screens or in workout mode,
        // move less frequent actions into a labeled menu, not beyond the screen edge.
        val separateMode = workout || maxWidth < 296.dp
        val roomy = maxWidth >= 340.dp
        val cells = ((maxWidth - 88.dp) / 48.dp).toInt() - 1
        val directCount = when {
            separateMode -> 0
            cells >= actions.size -> actions.size
            else -> (cells - 1).coerceAtLeast(0)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (separateMode) PlaybackModePicker(state, player)
                IconButton(onClick = {
                    val added = vm.repository.toggleFavorite(song)
                    vm.showToast(if (added) "已加入我喜欢" else "已取消喜欢")
                }) {
                    Icon(
                        if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        if (isFavorite) "取消喜欢" else "加入我喜欢",
                        tint = if (isFavorite) colors.tertiary else normal,
                    )
                }
                TextButton(
                    onClick = { if (localSource) vm.setShowSurroundSheet(true) else onQuality() },
                    modifier = Modifier.widthIn(max = 88.dp).heightIn(min = 48.dp).semantics {
                        contentDescription = if (localSource) "5.1 沉浸环绕声" else "音质与环绕声"
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(quality, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
                actions.take(directCount).forEach { action ->
                    IconButton(onClick = action.run) { Icon(action.icon, action.label, tint = action.tint) }
                }
                if (directCount < actions.size) {
                    Box {
                        var expanded by remember(song.uniqueKey) { mutableStateOf(false) }
                        IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreHoriz, "更多播放操作") }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            actions.drop(directCount).forEach { action ->
                                DropdownMenuItem(
                                    text = { Text(action.label) },
                                    leadingIcon = { Icon(action.icon, null, tint = action.tint) },
                                    onClick = { expanded = false; action.run() },
                                )
                            }
                        }
                    }
                }
                if (separateMode) {
                    IconButton(onClick = queue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "播放队列") }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
                    .background(Brush.linearGradient(listOf(Pace.Ink, lerp(Pace.Ink, Pace.Track, .48f))))
                    .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlaybackTimeline(state, player)
                val side = if (workout) 90.dp else if (roomy) 56.dp else 48.dp
                val center = if (workout) 116.dp else if (roomy) 84.dp else 76.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (workout) Arrangement.spacedBy(12.dp) else Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!separateMode) PlaybackModePicker(state, player, tint = Pace.Frost)
                    val sideModifier = if (workout) Modifier.weight(1f).height(side) else Modifier.size(side)
                    val centerModifier = if (workout) Modifier.weight(1.36f).height(center) else Modifier.size(center)
                    val sideColors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (workout) Pace.Track else Color.Transparent,
                        contentColor = Color.White,
                    )
                    FilledIconButton(
                        onClick = player::playPrevious, modifier = sideModifier,
                        shape = if (workout) MaterialTheme.shapes.large else CircleShape, colors = sideColors,
                    ) {
                        Icon(Icons.Default.SkipPrevious, "上一首", Modifier.size(if (workout) 44.dp else 36.dp))
                    }
                    FilledIconButton(
                        onClick = player::togglePlayPause,
                        modifier = centerModifier,
                        shape = if (workout) RoundedCornerShape(32.dp) else CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Pace.Volt, contentColor = Pace.Ink),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (state.isResolving || state.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(if (workout) 80.dp else 58.dp), color = Pace.Track, strokeWidth = 3.dp,
                                )
                            }
                            Icon(
                                imageVector = if (state.playRequested) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (state.playRequested) "暂停" else "播放",
                                modifier = Modifier.size(if (workout) 60.dp else 44.dp),
                            )
                        }
                    }
                    FilledIconButton(
                        onClick = player::playNext, modifier = sideModifier,
                        shape = if (workout) MaterialTheme.shapes.large else CircleShape, colors = sideColors,
                    ) {
                        Icon(Icons.Default.SkipNext, "下一首", Modifier.size(if (workout) 44.dp else 36.dp))
                    }
                    if (!separateMode) {
                        IconButton(onClick = queue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "播放队列", tint = Pace.Frost) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackTimeline(state: PlaybackUiState, player: PlayerController) {
    // Keep the preview independent of the 60 ms ticker; seek once on release.
    val duration = state.durationMs.coerceAtLeast(1L)
    var draggingPos by remember(state.currentSong?.uniqueKey) { mutableStateOf<Float?>(null) }
    val shown = draggingPos?.toLong() ?: state.positionMs
    val positionText = remember(shown / 1_000L) { formatMs(shown) }
    val durationText = remember(state.durationMs) { formatMs(state.durationMs) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(positionText, style = MaterialTheme.typography.labelMedium, color = Pace.Volt, maxLines = 1)
        Slider(
            value = shown.coerceIn(0L, duration).toFloat(),
            onValueChange = { draggingPos = it },
            onValueChangeFinished = {
                draggingPos?.let { player.seekTo(it.toLong()) }
                draggingPos = null
            },
            valueRange = 0f..duration.toFloat(),
            colors = SliderDefaults.colors(thumbColor = Pace.Volt, activeTrackColor = Pace.Ice, inactiveTrackColor = Pace.Frost.copy(alpha = .32f)),
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "播放进度"
                stateDescription = "$positionText / $durationText"
            },
        )
        Text(durationText, style = MaterialTheme.typography.labelMedium, color = Pace.Frost, maxLines = 1)
    }
}

// Text and buttons receive the Main pass first. Only an unclaimed tap can reach the background.
@Composable
private fun Modifier.lyricTap(onTap: () -> Unit, hit: ((Offset) -> Boolean)? = null): Modifier {
    val action by rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed || currentEvent.changes.size != 1) return@awaitEachGesture
            val start = down.position
            // Ignore expanded minimum touch targets outside the actual text or panel.
            if (start.x !in 0f..size.width.toFloat() || start.y !in 0f..size.height.toFloat() ||
                hit?.invoke(start) == false
            ) return@awaitEachGesture
            down.consume()
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull() ?: break
                if (change.isConsumed || change.id != down.id ||
                    (change.position - start).getDistance() > viewConfiguration.touchSlop ||
                    change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                ) break
                if (change.changedToUp()) {
                    change.consume()
                    action()
                    break
                }
                // A LazyColumn can claim the drag after its child receives the move.
                if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
            }
        }
    }
}

@Composable
private fun LyricText(
    text: AnnotatedString,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    onTap: (() -> Unit)?,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign = TextAlign.Center,
    maxLines: Int = Int.MAX_VALUE,
) {
    var bounds by remember { mutableStateOf<TextLayoutResult?>(null) }
    val target = if (onTap == null) Modifier else Modifier.lyricTap(onTap) { point ->
        val layout = bounds ?: return@lyricTap false
        val row = layout.getLineForVerticalPosition(point.y)
        // A short last row of a wrapped verse has its own left and right whitespace.
        point.x >= layout.getLineLeft(row) && point.x < layout.getLineRight(row) &&
            point.y >= layout.getLineTop(row) && point.y < layout.getLineBottom(row)
    }
    Text(
        text = text, modifier = target, fontSize = fontSize, lineHeight = lineHeight,
        color = color, fontWeight = fontWeight, textAlign = textAlign,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (onTap != null) bounds = it },
    )
}

/** Only sweep the active line when the selected mode and its own timestamps allow it. */
@Composable
private fun KaraokeLyricLine(
    line: LyricLine,
    positionMs: Long,
    isActive: Boolean,
    fontSizeSp: Int,
    highlightMode: LyricHighlightMode,
    activeColor: Color,
    inactiveColor: Color,
    maxLines: Int = Int.MAX_VALUE,
    onSeek: (() -> Unit)? = null,
) {
    if (!isActive || highlightMode.effectiveFor(line) == LyricHighlightMode.LINE) {
        LyricText(
            text = AnnotatedString(line.text),
            onTap = onSeek,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.38f).sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            color = if (isActive) activeColor else inactiveColor,
            textAlign = TextAlign.Center,
            maxLines = maxLines,
        )
        return
    }

    // A visible character can span multiple UTF-16 units. Cache the boundaries per active line.
    val clusters = remember(line.words) {
        val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
        line.words.map { word ->
            if (word.text.length <= 1) return@map listOf(word.text)
            iterator.setText(word.text)
            buildList {
                var start = iterator.first()
                while (start < word.text.length) {
                    val end = iterator.next()
                    add(word.text.substring(start, end))
                    start = end
                }
            }
        }
    }
    val annotated = buildAnnotatedString {
        for ((index, word) in line.words.withIndex()) {
            val dur = (word.endMs - word.startMs).coerceAtLeast(1L)
            val progress = ((positionMs - word.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val chars = clusters[index]
            if (chars.size <= 1 || progress <= 0f || progress >= 1f) {
                val c = lerp(inactiveColor, activeColor, progress)
                withStyle(
                    SpanStyle(
                        color = c,
                        fontWeight = if (progress > 0.15f) FontWeight.Bold else FontWeight.SemiBold,
                    )
                ) {
                    append(word.text)
                }
            } else {
                // Smoothly light up multi-character words character by character
                val totalChars = chars.size.toFloat()
                for (i in chars.indices) {
                    val charStart = i / totalChars
                    val charEnd = (i + 1) / totalChars
                    val charProg = ((progress - charStart) / (charEnd - charStart)).coerceIn(0f, 1f)
                    val c = lerp(inactiveColor, activeColor, charProg)
                    withStyle(
                        SpanStyle(
                            color = c,
                            fontWeight = if (charProg > 0.15f) FontWeight.Bold else FontWeight.SemiBold,
                        )
                    ) {
                        append(chars[i])
                    }
                }
            }
        }
    }

    LyricText(
        text = annotated,
        onTap = onSeek,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.38f).sp,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
    )
}

@Composable
private fun SecondaryLyricLines(
    line: LyricLine,
    mode: LyricSecondaryMode,
    fontSizeSp: Int,
    isActive: Boolean,
    compactMaxLines: Int = Int.MAX_VALUE,
    onSeek: (() -> Unit)? = null,
) {
    val showRoma = (mode == LyricSecondaryMode.ROMAJI || mode == LyricSecondaryMode.BOTH) && line.romaji.isNotBlank()
    val showTrans = (mode == LyricSecondaryMode.TRANSLATION || mode == LyricSecondaryMode.BOTH) && line.translation.isNotBlank()
    if (showRoma) {
        Spacer(Modifier.height(2.dp))
        LyricText(
            text = AnnotatedString(line.romaji),
            onTap = onSeek,
            fontSize = (fontSizeSp - 1).coerceAtLeast(12).sp,
            lineHeight = (fontSizeSp * 1.35f).sp,
            color = if (isActive) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = compactMaxLines,
        )
    }
    if (showTrans) {
        Spacer(Modifier.height(2.dp))
        LyricText(
            text = AnnotatedString(line.translation),
            onTap = onSeek,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.38f).sp,
            color = if (isActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = compactMaxLines,
        )
    }
}

private fun playModeIcon(mode: PlayMode) = when (mode) {
    PlayMode.ORDER -> Icons.Default.Repeat
    PlayMode.SINGLE -> Icons.Default.RepeatOne
    PlayMode.SHUFFLE -> Icons.Default.Shuffle
    PlayMode.HEART -> Icons.Default.Favorite
}

@Composable
private fun PlaybackModePicker(
    state: PlaybackUiState,
    player: PlayerController,
    textButton: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        if (textButton) {
            TextButton(onClick = { expanded = true }) { Text(state.playMode.label) }
        } else {
            IconButton(onClick = { expanded = true }) {
                Icon(
                    playModeIcon(state.playMode),
                    contentDescription = "播放模式：${state.playMode.label}",
                    tint = if (state.playMode == PlayMode.HEART && tint == Pace.Frost) Pace.Alert else tint,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PlayMode.entries.forEach { mode ->
                val selected = mode == state.playMode
                DropdownMenuItem(
                    enabled = mode != PlayMode.HEART || state.currentSong != null,
                    text = {
                        Column {
                            Text(
                                if (selected) "${mode.label} · 当前" else mode.label,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                            if (mode == PlayMode.HEART) {
                                Text("自动接播相似歌曲", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    },
                    leadingIcon = { Icon(playModeIcon(mode), contentDescription = null) },
                    onClick = { expanded = false; player.setPlayMode(mode) },
                )
            }
        }
    }
}

@Composable
private fun TabletQueue(
    songs: List<Song>,
    currentIndex: Int,
    player: PlayerController,
    modifier: Modifier,
    onManage: () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surface.copy(alpha = .94f),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "播放队列 · ${songs.size}", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = onManage) { Text("管理队列") }
            }
            // Destructive actions stay in the management sheet, away from the transport.
            QueueTracks(songs, currentIndex, player, Modifier.weight(1f, fill = false), inline = true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayQueueBottomSheet(
    state: PlaybackUiState,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var confirmClear by remember { mutableStateOf(false) }
    var isReordering by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val queueSortOptions = remember {
        PlaylistSortOrder.entries.filter { it != PlaylistSortOrder.DEFAULT }
    }

    LaunchedEffect(state.queue.size) {
        if (state.queue.size <= 1 && isReordering) {
            isReordering = false
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空播放队列？") },
            text = { Text("将停止播放并移除队列中的 ${state.queue.size} 首歌曲，保留收藏和本地文件。") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; vm.playerController.clearQueue(); onDismiss() }) {
                    Text("清空队列", color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss, containerColor = colors.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val showModeName = maxWidth >= 320.dp * LocalDensity.current.fontScale
                val showSortLabel = maxWidth >= 340.dp * LocalDensity.current.fontScale
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isReordering) "调整队列顺序" else "播放队列 · ${state.queue.size}",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (isReordering) {
                        TextButton(onClick = { isReordering = false }) {
                            Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完成", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Box {
                            if (showSortLabel) {
                                TextButton(
                                    onClick = { sortMenuExpanded = true },
                                    enabled = state.queue.size > 1,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("排序")
                                }
                            } else {
                                IconButton(
                                    onClick = { sortMenuExpanded = true },
                                    enabled = state.queue.size > 1,
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "排序播放队列", modifier = Modifier.size(20.dp))
                                }
                            }
                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("手动拖动调序", fontWeight = FontWeight.SemiBold) },
                                    leadingIcon = { Icon(Icons.Default.DragHandle, null, tint = colors.primary) },
                                    onClick = {
                                        sortMenuExpanded = false
                                        isReordering = true
                                    },
                                )
                                HorizontalDivider()
                                queueSortOptions.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(order.label) },
                                        onClick = {
                                            sortMenuExpanded = false
                                            vm.playerController.sortQueue(order)
                                            vm.showToast("播放队列已${order.label}（不影响原歌单）")
                                        },
                                    )
                                }
                            }
                        }
                        PlaybackModePicker(state, vm.playerController, textButton = showModeName)
                        TextButton(
                            onClick = { confirmClear = true },
                            enabled = state.queue.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("清空", color = if (state.queue.isEmpty()) colors.onSurfaceVariant else colors.error)
                        }
                    }
                }
            }
            if (isReordering) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colors.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) {
                    Text(
                        text = "仅调整本次播放队列次序，不影响原歌单顺序；拖动右侧手柄或点箭头调序。",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            } else if (state.playMode == PlayMode.HEART && state.heartNotice.isNotBlank()) {
                Text(
                    state.heartNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            QueueTracks(
                songs = state.queue,
                currentIndex = state.currentIndex,
                player = vm.playerController,
                modifier = Modifier.heightIn(max = 480.dp),
                inline = false,
                isReordering = isReordering,
            )
        }
    }
}

@Composable
private fun QueueTracks(
    songs: List<Song>,
    currentIndex: Int,
    player: PlayerController,
    modifier: Modifier,
    inline: Boolean,
    isReordering: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 1).coerceAtLeast(0))
    val rowKeys = remember(songs) { PlaylistSorter.stableRowKeys(songs) }
    val latestKeys by rememberUpdatedState(rowKeys)
    val latestSongCount by rememberUpdatedState(songs.size)
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var draggedIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isReordering) {
        if (!isReordering) {
            draggedKey = null
            draggedIndex = -1
            dragOffsetY = 0f
        }
    }

    if (inline) {
        LaunchedEffect(currentIndex) {
            if (currentIndex in songs.indices && listState.layoutInfo.visibleItemsInfo.none { it.index == currentIndex }) {
                listState.scrollToItem((currentIndex - 1).coerceAtLeast(0))
            }
        }
    }
    LazyColumn(state = listState, modifier = modifier) {
        if (songs.isEmpty()) item {
            Text("暂无待播歌曲", modifier = Modifier.padding(vertical = 20.dp), color = colors.onSurfaceVariant)
        }
        itemsIndexed(songs, key = { idx, _ -> rowKeys[idx] }) { idx, song ->
            val active = idx == currentIndex
            val rowKey = rowKeys[idx]
            if (isReordering) {
                val isDragging = draggedKey == rowKey
                QueueReorderRow(
                    song = song,
                    rankNumber = idx + 1,
                    isActive = active,
                    canMoveUp = idx > 0,
                    canMoveDown = idx < songs.lastIndex,
                    isDragging = isDragging,
                    dragOffsetY = if (isDragging) dragOffsetY else 0f,
                    onMoveToTop = { player.moveQueueItemToTop(idx) },
                    onMoveUp = { player.moveQueueItem(idx, idx - 1) },
                    onMoveDown = { player.moveQueueItem(idx, idx + 1) },
                    dragHandleModifier = Modifier.pointerInput(rowKey) {
                        detectDragGestures(
                            onDragStart = {
                                draggedKey = rowKey
                                draggedIndex = latestKeys.indexOf(rowKey)
                                dragOffsetY = 0f
                            },
                            onDragEnd = {
                                draggedKey = null
                                draggedIndex = -1
                                dragOffsetY = 0f
                            },
                            onDragCancel = {
                                draggedKey = null
                                draggedIndex = -1
                                dragOffsetY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffsetY += dragAmount.y
                                val fromIndex = draggedIndex
                                if (fromIndex !in 0 until latestSongCount) return@detectDragGestures
                                val layoutInfo = listState.layoutInfo
                                val currentInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey }
                                    ?: return@detectDragGestures
                                if (currentInfo.index != fromIndex) return@detectDragGestures
                                val draggedCenter = currentInfo.offset + currentInfo.size / 2f + dragOffsetY
                                val targetIndex = when {
                                    dragOffsetY > 0f && fromIndex < latestSongCount - 1 -> {
                                        val nextKey = latestKeys.getOrNull(fromIndex + 1)
                                        val nextInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == nextKey }
                                        if (nextInfo != null && draggedCenter > nextInfo.offset + nextInfo.size / 2f) {
                                            dragOffsetY -= (nextInfo.offset - currentInfo.offset)
                                            fromIndex + 1
                                        } else null
                                    }
                                    dragOffsetY < 0f && fromIndex > 0 -> {
                                        val prevKey = latestKeys.getOrNull(fromIndex - 1)
                                        val prevInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == prevKey }
                                        if (prevInfo != null && draggedCenter < prevInfo.offset + prevInfo.size / 2f) {
                                            dragOffsetY -= (prevInfo.offset - currentInfo.offset)
                                            fromIndex - 1
                                        } else null
                                    }
                                    else -> null
                                }
                                if (targetIndex != null && targetIndex != fromIndex) {
                                    player.moveQueueItem(fromIndex, targetIndex)
                                    draggedIndex = targetIndex
                                }
                            },
                        )
                    },
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(if (active) colors.primaryContainer else Color.Transparent)
                        .clickable(role = Role.Button, onClickLabel = "播放歌曲") { player.playAtIndex(idx) }
                        .semantics { if (active) stateDescription = "当前曲目" }
                        .heightIn(min = 56.dp)
                        .padding(start = 8.dp, top = 8.dp, end = if (inline) 8.dp else 0.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (active) {
                        PaceMark(Modifier.padding(horizontal = 6.dp))
                    } else {
                        CoverArt(song.cover, Modifier.size(40.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song.name,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) colors.primary else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SourcePill(song.source)
                            Text(song.artist, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (!inline) {
                        IconButton(onClick = { player.removeFromQueue(idx) }) {
                            Icon(Icons.Default.Close, contentDescription = "从队列移除 ${song.name}", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueReorderRow(
    song: Song,
    rankNumber: Int,
    isActive: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isDragging: Boolean,
    dragOffsetY: Float,
    onMoveToTop: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    dragHandleModifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 1f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                shadowElevation = if (isDragging) 10.dp.toPx() else 0f
            }
            .clip(MaterialTheme.shapes.medium)
            .background(
                when {
                    isDragging -> colors.surfaceContainerHigh
                    isActive -> colors.primaryContainer.copy(alpha = 0.65f)
                    else -> colors.surface
                }
            )
            .heightIn(min = 56.dp)
            .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isActive) {
            PaceMark(Modifier.width(28.dp).padding(end = 4.dp))
        } else {
            Text(
                text = rankNumber.toString(),
                modifier = Modifier.width(28.dp),
                fontWeight = FontWeight.Medium,
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.name,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                color = if (isActive) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist.ifBlank { "未知歌手" },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onMoveToTop, enabled = canMoveUp, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.VerticalAlignTop, contentDescription = "置顶", modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移", modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移", modifier = Modifier.size(20.dp))
        }
        Box(
            modifier = dragHandleModifier.size(44.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.DragHandle,
                contentDescription = "拖动排序",
                tint = if (isDragging) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.ROOT, "%02d:%02d", min, sec)
}

@Composable
private fun EmptyPlayerHomeScreen(
    brandName: String,
    favorites: List<Song>,
    recentPlayed: List<Song>,
    onClose: () -> Unit,
    onPlayFavorites: () -> Unit,
    onPlayRecent: () -> Unit,
    onOpenSearch: () -> Unit,
    onGoDiscover: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bgBrush = remember(colors.background, colors.primaryContainer) {
        Brush.verticalGradient(
            0f to colors.background,
            .42f to colors.primaryContainer.copy(alpha = .32f),
            1f to colors.background,
        )
    }
    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Box(modifier = Modifier.fillMaxSize().background(bgBrush), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "进入发现页", modifier = Modifier.size(30.dp))
                    }
                    Row(
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PaceMark()
                        Text(
                            text = brandName.trim().ifBlank { "Go Music" },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Default.Search, contentDescription = "搜索音乐", modifier = Modifier.size(26.dp))
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
                ) {
                    val primaryClick = when {
                        favorites.isNotEmpty() -> onPlayFavorites
                        recentPlayed.isNotEmpty() -> onPlayRecent
                        else -> onOpenSearch
                    }
                    Box(
                        modifier = Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(36.dp))
                            .background(Brush.linearGradient(listOf(Pace.Ink, lerp(Pace.Ink, Pace.Track, .62f))))
                            .clickable(role = Role.Button, onClickLabel = "开始播放", onClick = primaryClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.matchParentSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val maxR = size.minDimension * 0.44f
                            for (ratio in listOf(0.56f, 0.78f, 1.0f)) {
                                drawCircle(
                                    color = Pace.Ice.copy(alpha = 0.2f),
                                    radius = maxR * ratio,
                                    center = center,
                                    style = Stroke(width = 1.5.dp.toPx()),
                                )
                            }
                            drawCircle(
                                color = Pace.Volt,
                                radius = 4.dp.toPx(),
                                center = Offset(center.x + maxR * 0.78f, center.y),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(Pace.Volt),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (favorites.isNotEmpty() || recentPlayed.isNotEmpty()) {
                                    Icons.Default.PlayArrow
                                } else {
                                    Icons.Default.Search
                                },
                                contentDescription = null,
                                tint = Pace.Ink,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "随时开听",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "点右上角搜索歌曲或粘贴链接，也可直接从收藏与榜单开播",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(0.86f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (favorites.isNotEmpty()) {
                            Button(
                                onClick = onPlayFavorites,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("播放我喜欢（${favorites.size} 首）")
                            }
                        } else if (recentPlayed.isNotEmpty()) {
                            Button(
                                onClick = onPlayRecent,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("继续最近播放")
                            }
                        }
                        FilledTonalButton(
                            onClick = onOpenSearch,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Icon(Icons.Default.Search, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("搜索歌曲 / 粘贴链接")
                        }
                        OutlinedButton(
                            onClick = onGoDiscover,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text("去发现榜单")
                        }
                    }
                }
            }
        }
    }
}
