package com.gomusicdl.android.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.player.PlayerController
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.components.CoverArt
import com.gomusicdl.android.ui.components.LyricsToolsBottomSheet
import com.gomusicdl.android.ui.components.SourcePill
import com.gomusicdl.android.ui.components.SurroundGoldPrimary
import com.gomusicdl.android.ui.components.SurroundHighlightCard
import com.gomusicdl.android.ui.components.TagPill
import com.gomusicdl.android.ui.theme.CoverColors
import com.gomusicdl.android.ui.theme.CoverPaletteExtractor
import java.util.Locale

@Composable
fun NowPlayingFullScreen(
    state: PlaybackUiState,
    settings: AppSettings,
    isFavorite: Boolean,
    vm: AppViewModel,
    onClose: () -> Unit,
) {
    val song = state.currentSong ?: return
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    var showLyricsView by remember { mutableStateOf(false) }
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
    val coverScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.92f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "cover_scale",
    )

    val effectiveLyricPosMs = state.effectiveLyricPositionMs
    val lyricListState = rememberLazyListState()
    val isLyricListDragged by lyricListState.interactionSource.collectIsDraggedAsState()
    var lyricFollowState by remember { mutableStateOf(LyricScrollFollowState(lastSongKey = song.uniqueKey)) }
    val activeIdx = remember(state.lyrics, effectiveLyricPosMs) {
        state.lyrics.activeLineIndex(effectiveLyricPosMs)
    }
    val hasTranslation = remember(state.lyrics) { state.lyrics.lines.any { it.translation.isNotBlank() } }
    val hasRomaji = remember(state.lyrics) { state.lyrics.lines.any { it.romaji.isNotBlank() } }

    LaunchedEffect(song.uniqueKey) {
        lyricFollowState = lyricFollowState.onSongChanged(song.uniqueKey)
    }
    LaunchedEffect(showLyricsView) {
        lyricFollowState = lyricFollowState.onLyricsVisibilityChanged(showLyricsView)
    }
    LaunchedEffect(isLyricListDragged) {
        if (isLyricListDragged && showLyricsView) {
            lyricFollowState = lyricFollowState.onUserDragStarted()
        }
    }
    LaunchedEffect(activeIdx, showLyricsView, lyricFollowState.isUserBrowsing, lyricFollowState.snapToken) {
        if (lyricFollowState.shouldAutoScroll(showLyricsView, activeIdx, state.lyrics.lines.size)) {
            val viewportHeight = lyricListState.layoutInfo.viewportSize.height
            val (targetIndex, offsetPx) = LyricScrollFollowState.computeScrollTarget(
                activeIdx = activeIdx,
                viewportHeightPx = viewportHeight,
                headerItemCount = 1,
            )
            runCatching {
                lyricListState.animateScrollToItem(index = targetIndex, scrollOffset = offsetPx)
            }
        }
    }

    val centeredLyricIdx by remember(state.lyrics) {
        derivedStateOf {
            val info = lyricListState.layoutInfo
            val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
            LyricScrollFollowState.findCenterLyricIndex(
                visibleItems = info.visibleItemsInfo.map {
                    VisibleLyricItem(listIndex = it.index, offsetPx = it.offset, sizePx = it.size)
                },
                viewportCenterY = viewportCenter,
                lineCount = state.lyrics.lines.size,
                headerItemCount = 1,
            )
        }
    }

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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                        FilterChip(
                            selected = state.playbackSpeed == spd,
                            onClick = { vm.playerController.setPlaybackSpeed(spd); showSpeedDialog = false },
                            label = { Text("${spd}x") },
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(15, 30, 45).forEach { min ->
                            OutlinedButton(
                                onClick = { vm.playerController.setSleepTimerMinutes(min); showTimerDialog = false },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("${min}分", fontSize = 12.sp) }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(60, 90, 0).forEach { min ->
                            OutlinedButton(
                                onClick = { vm.playerController.setSleepTimerMinutes(min); showTimerDialog = false },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(if (min == 0) "关闭" else "${min}分", fontSize = 12.sp) }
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
            confirmButton = { TextButton(onClick = { showTimerDialog = false }) { Text("关闭") } },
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
                        }
                    }
                    AudioQuality.userSelectable.forEach { q ->
                        val isTarget = selectedTarget == q
                        val isActual = inferredActual == q
                        Surface(
                            onClick = { vm.playerController.switchCurrentQuality(q); showQualityDialog = false },
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isTarget -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                isActual -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                                else -> Color.Transparent
                            },
                            modifier = Modifier.fillMaxWidth(),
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

    val surfaceBg = MaterialTheme.colorScheme.background
    val bgBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to animatedPrimary.copy(alpha = 0.44f),
            0.42f to animatedSecondary.copy(alpha = 0.24f),
            0.78f to surfaceBg.copy(alpha = 0.94f),
            1.0f to surfaceBg,
        )
    )

    Surface(modifier = Modifier.fillMaxSize(), color = surfaceBg) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Soft blurred cover art atmospheric layer (Android 12+ real blur, Android 8-11 smooth palette tint)
            if (song.cover.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AsyncImage(
                    model = song.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(56.dp)
                        .alpha(0.26f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgBrush),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Top Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "收起", modifier = Modifier.size(30.dp))
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(song.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artist.ifBlank { "未知歌手" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    IconButton(onClick = { vm.openSwitchSource(song) }) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = "换源")
                    }
                }

                // Stream badge + Lyrics / Secondary Mode / Lyric Tools quick controls
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                ) {
                    SourcePill(song.source)
                    if (state.isPlayingOfflineLocal && !song.isLocal) {
                        TagPill("离线", Color(0xFF16A34A))
                    }
                    val streamInfo = state.resolvedStream
                    if (streamInfo != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = !song.isLocal) { showQualityDialog = true },
                        ) {
                            TagPill(
                                text = buildString {
                                    append(streamInfo.ext.uppercase())
                                    if (streamInfo.bitrate > 0) append(" ${streamInfo.bitrate}k")
                                },
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (state.lyrics.lines.any { it.words.isNotEmpty() }) {
                        TagPill("逐字", MaterialTheme.colorScheme.tertiary)
                    }
                    FilterChip(
                        selected = settings.surroundEnabled,
                        onClick = { vm.setShowSurroundSheet(true) },
                        label = {
                            Text(
                                text = if (settings.surroundEnabled) "5.1 环绕 · 开" else "5.1 环绕",
                                fontSize = 11.sp,
                                fontWeight = if (settings.surroundEnabled) FontWeight.Bold else FontWeight.Normal,
                                color = if (settings.surroundEnabled) SurroundGoldPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                    )
                    FilterChip(
                        selected = showLyricsView,
                        onClick = { showLyricsView = !showLyricsView },
                        label = { Text(if (showLyricsView) "封面" else "全屏歌词", fontSize = 11.sp) },
                    )
                    if (showLyricsView && !state.lyrics.isEmpty) {
                        FilterChip(
                            selected = lyricFollowState.isUserBrowsing,
                            onClick = { lyricFollowState = lyricFollowState.onToggleBrowsing() },
                            label = { Text(if (lyricFollowState.isUserBrowsing) "自由看词" else "自动跟随", fontSize = 11.sp) },
                        )
                    }
                    if (hasTranslation || hasRomaji) {
                        FilterChip(
                            selected = settings.lyricSecondaryMode != LyricSecondaryMode.OFF,
                            onClick = {
                                val nextMode = settings.lyricSecondaryMode.next(hasTranslation, hasRomaji)
                                vm.updateSettings { it.copy(lyricSecondaryMode = nextMode) }
                            },
                            label = { Text(settings.lyricSecondaryMode.shortLabel, fontSize = 11.sp) },
                        )
                    }
                    FilterChip(
                        selected = state.lyricOffsetMs != 0L || state.hasCustomLyricOverride,
                        onClick = { showLyricToolsSheet = true },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(Icons.Default.Tune, contentDescription = "调词", modifier = Modifier.size(13.dp))
                                Text("调词", fontSize = 11.sp)
                            }
                        },
                    )
                }

                if (state.statusNotice.isNotEmpty() || state.errorMessage.isNotEmpty() || state.heartNotice.isNotEmpty()) {
                    Text(
                        text = state.errorMessage.ifEmpty { state.statusNotice.ifEmpty { state.heartNotice } },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.errorMessage.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                    )
                }

                // Center Area: Cover or Synced Karaoke Lyrics
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(if (!showLyricsView) Modifier.clickable { showLyricsView = true } else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!showLyricsView) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CoverArt(
                                url = song.cover,
                                modifier = Modifier
                                    .fillMaxWidth(0.76f)
                                    .aspectRatio(1f)
                                    .scale(coverScale)
                                    .shadow(
                                        elevation = if (state.isPlaying) 22.dp else 8.dp,
                                        shape = RoundedCornerShape(22.dp),
                                        ambientColor = animatedPrimary,
                                        spotColor = animatedPrimary,
                                    ),
                                cornerRadius = 22,
                            )
                            Spacer(Modifier.height(20.dp))
                            val currentLine = state.lyrics.lines.getOrNull(activeIdx)
                            val nextLine = state.lyrics.lines.getOrNull(if (activeIdx < 0) 0 else activeIdx + 1)
                            if (currentLine != null) {
                                KaraokeLyricLine(
                                    line = currentLine,
                                    positionMs = effectiveLyricPosMs,
                                    isActive = true,
                                    fontSizeSp = settings.lyricFontSizeSp,
                                    activeColor = MaterialTheme.colorScheme.primary,
                                    inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                                val willShowSecondary = when (settings.lyricSecondaryMode) {
                                    LyricSecondaryMode.OFF -> false
                                    LyricSecondaryMode.TRANSLATION -> currentLine.translation.isNotBlank()
                                    LyricSecondaryMode.ROMAJI -> currentLine.romaji.isNotBlank()
                                    LyricSecondaryMode.BOTH -> currentLine.translation.isNotBlank() || currentLine.romaji.isNotBlank()
                                }
                                if (willShowSecondary) {
                                    SecondaryLyricLines(
                                        line = currentLine,
                                        mode = settings.lyricSecondaryMode,
                                        fontSizeSp = (settings.lyricFontSizeSp - 5).coerceAtLeast(11),
                                        isActive = true,
                                        singleLineCompact = true,
                                    )
                                } else if (nextLine != null && nextLine.text.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = nextLine.text,
                                        fontSize = (settings.lyricFontSizeSp - 4).coerceAtLeast(12).sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Text("轻触封面查看同步歌词", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        if (state.lyrics.isEmpty) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("暂无歌词", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onClick = { showLyricToolsSheet = true }) {
                                    Text("手动搜词匹配")
                                }
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = lyricListState,
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    item { Spacer(Modifier.height(120.dp)) }
                                    itemsIndexed(state.lyrics.lines) { idx, line ->
                                        val isActive = idx == activeIdx
                                        val isCenterPreview = lyricFollowState.isUserBrowsing && isLyricListDragged && idx == centeredLyricIdx
                                        val lineScale by animateFloatAsState(
                                            targetValue = if (isActive) 1.04f else if (isCenterPreview) 1.01f else 0.96f,
                                            animationSpec = tween(220),
                                            label = "lyric_scale",
                                        )
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .scale(lineScale)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    vm.playerController.seekTo((line.startMs - state.lyricOffsetMs).coerceAtLeast(0L))
                                                    lyricFollowState = lyricFollowState.onLineTappedToSeek()
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                        ) {
                                            KaraokeLyricLine(
                                                line = line,
                                                positionMs = effectiveLyricPosMs,
                                                isActive = isActive,
                                                fontSizeSp = if (isActive) settings.lyricFontSizeSp + 2 else settings.lyricFontSizeSp,
                                                activeColor = MaterialTheme.colorScheme.primary,
                                                inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                                    alpha = when {
                                                        isActive -> 0.55f
                                                        isCenterPreview -> 0.92f
                                                        else -> 0.68f
                                                    },
                                                ),
                                            )
                                            SecondaryLyricLines(
                                                line = line,
                                                mode = settings.lyricSecondaryMode,
                                                fontSizeSp = (settings.lyricFontSizeSp - 4).coerceAtLeast(12),
                                                isActive = isActive,
                                                singleLineCompact = false,
                                            )
                                        }
                                    }
                                    item { Spacer(Modifier.height(140.dp)) }
                                }

                                // Subtle center seek guide while actively dragging in free-browse mode
                                val previewLine = centeredLyricIdx?.let { state.lyrics.lines.getOrNull(it) }
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = lyricFollowState.isUserBrowsing && isLyricListDragged && previewLine != null,
                                    enter = fadeIn(tween(150)),
                                    exit = fadeOut(tween(220)),
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .fillMaxWidth(),
                                ) {
                                    if (previewLine != null) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = formatMs((previewLine.startMs - state.lyricOffsetMs).coerceAtLeast(0L)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            HorizontalDivider(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 8.dp),
                                                thickness = 0.75.dp,
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                            )
                                            Surface(
                                                onClick = {
                                                    vm.playerController.seekTo((previewLine.startMs - state.lyricOffsetMs).coerceAtLeast(0L))
                                                    lyricFollowState = lyricFollowState.onLineTappedToSeek()
                                                },
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = "从此处播放",
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier
                                                        .padding(4.dp)
                                                        .size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                // Floating pill in free-browsing mode: never force-snaps back until tapped
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = lyricFollowState.isUserBrowsing,
                                    enter = fadeIn(tween(180)),
                                    exit = fadeOut(tween(180)),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 8.dp),
                                ) {
                                    Surface(
                                        onClick = { lyricFollowState = lyricFollowState.onReturnToCurrent() },
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                                        tonalElevation = 4.dp,
                                        shadowElevation = 4.dp,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.MyLocation,
                                                contentDescription = "回到当前歌词",
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Text(
                                                text = "回到当前歌词",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Secondary Action Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {
                        val added = vm.repository.toggleFavorite(song)
                        vm.showToast(if (added) "已加入我喜欢" else "已取消喜欢")
                    }) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "喜欢",
                            tint = if (isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!song.isLocal) {
                        IconButton(onClick = { vm.downloadSong(song) }) {
                            Icon(Icons.Default.Download, contentDescription = "下载")
                        }
                        val qualityBtnLabel = state.resolvedStream?.let { s ->
                            when (AudioQuality.inferFromStream(s.ext, s.bitrate, s.isPreview)) {
                                AudioQuality.MASTER -> "母带"
                                AudioQuality.HIRES -> "Hi-Res"
                                AudioQuality.LOSSLESS -> "无损"
                                AudioQuality.HIGH -> "320k"
                                AudioQuality.HIGHER -> "192k"
                                AudioQuality.STANDARD -> "128k"
                                AudioQuality.LOW -> "64k"
                                AudioQuality.PREVIEW -> "试听"
                                else -> s.ext.uppercase().ifBlank { "音质" }
                            }
                        } ?: "音质"
                        TextButton(
                            onClick = { showQualityDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(qualityBtnLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        TextButton(
                            onClick = { vm.setShowSurroundSheet(true) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "5.1环绕",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (settings.surroundEnabled) SurroundGoldPrimary else MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = { vm.setShowEqualizerSheet(true) }) {
                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = "均衡器与音效",
                            tint = when {
                                settings.surroundEnabled -> SurroundGoldPrimary
                                settings.eqEnabled || settings.volumeLevelingEnabled -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = { showSpeedDialog = true }) {
                        Icon(Icons.Default.Speed, contentDescription = "倍速")
                    }
                    IconButton(onClick = { showTimerDialog = true }) {
                        Icon(
                            Icons.Default.Timer,
                            contentDescription = "定时关闭",
                            tint = if (state.isSleepTimerActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { vm.openAddToCollection(song) }) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "收藏")
                    }
                }

                // Progress Slider (preview locally while dragging; seek once on release)
                val dur = state.durationMs.coerceAtLeast(1L)
                var draggingPos by remember(song.uniqueKey) { mutableStateOf<Float?>(null) }
                val shownPosMs = draggingPos?.toLong() ?: state.positionMs
                Slider(
                    value = shownPosMs.coerceIn(0L, dur).toFloat(),
                    onValueChange = { draggingPos = it },
                    onValueChangeFinished = {
                        draggingPos?.let { vm.playerController.seekTo(it.toLong()) }
                        draggingPos = null
                    },
                    valueRange = 0f..dur.toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(formatMs(shownPosMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(formatMs(state.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Spacer(Modifier.height(6.dp))

                // Main Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaybackModePicker(state, vm.playerController)
                    IconButton(onClick = vm.playerController::playPrevious, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "上一首", modifier = Modifier.size(34.dp))
                    }
                    FilledIconButton(
                        onClick = vm.playerController::togglePlayPause,
                        modifier = Modifier.size(64.dp),
                        shape = CircleShape,
                    ) {
                        if (state.isResolving || state.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 3.dp,
                            )
                        } else {
                            Icon(
                                imageVector = if (state.playRequested) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "播放/暂停",
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }
                    IconButton(onClick = vm.playerController::playNext, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.SkipNext, contentDescription = "下一首", modifier = Modifier.size(34.dp))
                    }
                    IconButton(onClick = { vm.setShowQueueSheet(true) }) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "播放队列")
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/**
 * Renders word-by-word karaoke sweep when [LyricLine.words] timestamps are present,
 * or smooth highlighted text for standard line-based LRC.
 */
@Composable
private fun KaraokeLyricLine(
    line: LyricLine,
    positionMs: Long,
    isActive: Boolean,
    fontSizeSp: Int,
    activeColor: Color,
    inactiveColor: Color,
    maxLines: Int = Int.MAX_VALUE,
) {
    if (!isActive || line.words.isEmpty()) {
        Text(
            text = line.text,
            fontSize = fontSizeSp.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            color = if (isActive) activeColor else inactiveColor,
            textAlign = TextAlign.Center,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }

    val annotated = buildAnnotatedString {
        for (word in line.words) {
            val dur = (word.endMs - word.startMs).coerceAtLeast(1L)
            val progress = ((positionMs - word.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            if (word.text.length <= 1 || progress <= 0f || progress >= 1f) {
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
                val chars = word.text
                val totalChars = chars.length.toFloat()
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

    Text(
        text = annotated,
        fontSize = fontSizeSp.sp,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SecondaryLyricLines(
    line: LyricLine,
    mode: LyricSecondaryMode,
    fontSizeSp: Int,
    isActive: Boolean,
    singleLineCompact: Boolean,
) {
    val showRoma = (mode == LyricSecondaryMode.ROMAJI || mode == LyricSecondaryMode.BOTH) && line.romaji.isNotBlank()
    val showTrans = (mode == LyricSecondaryMode.TRANSLATION || mode == LyricSecondaryMode.BOTH) && line.translation.isNotBlank()
    // Graceful fallback: if user selected ROMAJI on a song that only has translation, keep clean; only show what's selected
    if (showRoma) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = line.romaji,
            fontSize = (fontSizeSp - 1).coerceAtLeast(11).sp,
            color = MaterialTheme.colorScheme.tertiary.copy(alpha = if (isActive) 0.92f else 0.56f),
            textAlign = TextAlign.Center,
            maxLines = if (singleLineCompact) 1 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (showTrans) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = line.translation,
            fontSize = fontSizeSp.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isActive) 0.92f else 0.58f),
            textAlign = TextAlign.Center,
            maxLines = if (singleLineCompact) 1 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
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
private fun PlaybackModePicker(state: PlaybackUiState, player: PlayerController, textButton: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        if (textButton) {
            TextButton(onClick = { expanded = true }) { Text(state.playMode.label) }
        } else {
            IconButton(onClick = { expanded = true }) {
                Icon(
                    playModeIcon(state.playMode),
                    contentDescription = "播放模式：${state.playMode.label}",
                    tint = if (state.playMode == PlayMode.HEART) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayQueueBottomSheet(
    state: PlaybackUiState,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("播放队列 (${state.queue.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                PlaybackModePicker(state, vm.playerController, textButton = true)
                TextButton(onClick = { vm.playerController.clearQueue(); onDismiss() }) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
            }
            if (state.playMode == PlayMode.HEART && state.heartNotice.isNotBlank()) {
                Text(
                    state.heartNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            LazyColumn(modifier = Modifier.height(360.dp)) {
                itemsIndexed(state.queue, key = { idx, s -> "${s.uniqueKey}_$idx" }) { idx, song ->
                    val active = idx == state.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.playerController.playAtIndex(idx) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SourcePill(song.source)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.name,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(song.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = { vm.playerController.removeFromQueue(idx) }) {
                            Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.ROOT, "%02d:%02d", min, sec)
}
