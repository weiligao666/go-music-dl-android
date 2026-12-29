package com.gomusicdl.android.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.QrLoginUiState
import com.gomusicdl.android.ui.theme.Pace
import com.gomusicdl.android.ui.theme.sourceBadgeColor
import com.gomusicdl.android.ui.theme.warning

@Composable
fun CoverArt(
    url: String,
    modifier: Modifier = Modifier,
    cornerRadius: Int = 12,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius.dp))
            .background(Brush.linearGradient(listOf(colors.primaryContainer, colors.secondaryContainer))),
        contentAlignment = Alignment.Center,
    ) {
        PaceMark(modifier = Modifier.fillMaxWidth(.46f).aspectRatio(1.2f), color = colors.primary)
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
fun SourcePill(sourceId: String) {
    val label = MusicSource.fromId(sourceId)?.shortName ?: sourceId
    TagPill(label, sourceBadgeColor(sourceId))
}

@Composable
fun TagPill(text: String, color: Color) {
    if (text.isBlank()) return
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SongRow(
    song: Song,
    isPlayingCurrent: Boolean = false,
    isFavorite: Boolean = false,
    rankNumber: Int? = null,
    batchMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onPlayNext: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
    onAddToCollection: () -> Unit = {},
    onSwitchSource: () -> Unit = {},
    onRemoveFromCollection: (() -> Unit)? = null,
    onDeleteLocalFile: (() -> Unit)? = null,
) {
    var menuExpanded by remember(song.uniqueKey) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val rowAction = if (batchMode) {
        Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggleSelect() })
    } else {
        Modifier.clickable(role = Role.Button, onClickLabel = "播放歌曲", onClick = onClick)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(when {
                batchMode && selected -> colors.secondaryContainer
                isPlayingCurrent -> colors.primaryContainer.copy(alpha = .6f)
                else -> Color.Transparent
            })
            .then(rowAction)
            .semantics { if (isPlayingCurrent) stateDescription = "当前曲目" }
            .padding(start = 16.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (batchMode) {
            Checkbox(checked = selected, onCheckedChange = null)
            Spacer(Modifier.width(10.dp))
        }

        Box {
            CoverArt(url = song.cover, modifier = Modifier.size(54.dp))
            if (rankNumber != null && !batchMode) {
                Text(
                    text = rankNumber.toString(),
                    modifier = Modifier.align(Alignment.BottomStart)
                        .background(Pace.Ink, RoundedCornerShape(topEnd = 9.dp, bottomStart = 12.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    fontWeight = FontWeight.Bold,
                    color = if (rankNumber <= 3) Pace.Volt else Pace.Frost,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isPlayingCurrent) {
                    PaceMark(Modifier.size(17.dp, 15.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = song.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isPlayingCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isPlayingCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isFavorite) {
                    Spacer(Modifier.width(5.dp))
                    Icon(Icons.Default.Favorite, "已喜欢", tint = colors.tertiary, modifier = Modifier.size(14.dp))
                }
            }
            Text(
                text = buildString {
                    append(song.artist.ifBlank { "未知歌手" })
                    if (song.album.isNotBlank()) append(" · ").append(song.album)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(3.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SourcePill(song.source)
                TagPill(song.qualityTag(), colors.secondary)
                if (song.isVip) TagPill("VIP", colors.warning)
            }
        }

        if (!batchMode) {
            if (!song.isLocal) {
                IconButton(onClick = onDownload) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "下载 ${song.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "${song.name} 的更多操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    val vm = viewModel<AppViewModel>(factory = AppViewModel.Factory)
                    DropdownMenuItem(
                        text = { Text(if (song.isLocal) "文件详情" else "歌曲详情") },
                        leadingIcon = { Icon(Icons.Default.Info, null) },
                        onClick = { menuExpanded = false; vm.openSongDetails(song) },
                    )
                    DropdownMenuItem(
                        text = { Text("分享音乐") },
                        leadingIcon = { Icon(Icons.Default.Share, null) },
                        onClick = { menuExpanded = false; vm.openSongShare(song) },
                    )
                    DropdownMenuItem(
                        text = { Text("下一首播放") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                        onClick = { menuExpanded = false; onPlayNext() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (isFavorite) "取消喜欢" else "加入我喜欢") },
                        leadingIcon = { Icon(if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null) },
                        onClick = { menuExpanded = false; onToggleFavorite() },
                    )
                    DropdownMenuItem(
                        text = { Text("收藏到自建歌单") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                        onClick = { menuExpanded = false; onAddToCollection() },
                    )
                    if (onRemoveFromCollection != null) {
                        DropdownMenuItem(
                            text = { Text("从歌单移除", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menuExpanded = false; onRemoveFromCollection() },
                        )
                    }
                    if (song.isLocal && onDeleteLocalFile != null) {
                        DropdownMenuItem(
                            text = { Text("删除本地文件", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menuExpanded = false; onDeleteLocalFile() },
                        )
                    }
                    if (song.source != MusicSource.PODCAST.id) {
                        DropdownMenuItem(
                            text = { Text("跨平台换源") },
                            leadingIcon = { Icon(Icons.Default.SwapHoriz, null) },
                            onClick = { menuExpanded = false; onSwitchSource() },
                        )
                    }
                    if (!song.isLocal) {
                        DropdownMenuItem(
                            text = { Text("下载音频 (${song.formatDuration()})") },
                            leadingIcon = { Icon(Icons.Default.Download, null) },
                            onClick = { menuExpanded = false; onDownload() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistRowCard(
    playlist: Playlist,
    onClick: () -> Unit,
    badgeText: String = "",
    onRemove: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(url = playlist.cover, modifier = Modifier.size(56.dp), cornerRadius = 12)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SourcePill(playlist.source)
                if (playlist.extra["partial"] == "true") TagPill("部分曲目", MaterialTheme.colorScheme.secondary)
                if (playlist.isAlbum) TagPill("专辑", MaterialTheme.colorScheme.primary)
                if (badgeText.isNotBlank()) TagPill(badgeText, MaterialTheme.colorScheme.tertiary)
                Text(
                    text = buildString {
                        if (playlist.creator.isNotBlank()) append(playlist.creator)
                        if (playlist.trackCount > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("${playlist.trackCount} 首")
                        }
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "移除绑定歌单",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun MiniPlayerBar(
    state: PlaybackUiState,
    onOpenFullPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val song = state.currentSong ?: return
    val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val activeLyricText = remember(state.lyrics, state.positionMs, state.lyricOffsetMs) {
        val idx = state.lyrics.activeLineIndex(state.effectiveLyricPositionMs)
        state.lyrics.lines.getOrNull(idx)?.text.orEmpty()
    }
    Surface(
        color = Pace.Ink,
        contentColor = Color.White,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        BoxWithConstraints {
            // Three 48dp actions stay visible. Give the title priority over the thumbnail.
            val showArt = maxWidth >= 220.dp + 80.dp * LocalDensity.current.fontScale
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.horizontalGradient(listOf(Pace.Track.copy(alpha = .45f), Color.Transparent)))
                    .clickable(onClickLabel = "展开播放器", role = Role.Button, onClick = onOpenFullPlayer)
                    .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showArt) {
                    CoverArt(url = song.cover, modifier = Modifier.size(46.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(
                        text = song.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when {
                            state.isResolving -> "正在解析音源..."
                            state.errorMessage.isNotEmpty() -> state.errorMessage
                            activeLyricText.isNotBlank() -> activeLyricText
                            else -> song.artist.ifBlank { song.sourceEnum().displayName }
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            state.errorMessage.isNotEmpty() -> Pace.Alert
                            activeLyricText.isNotBlank() -> Pace.Ice
                            else -> Pace.Frost
                        },
                    )
                }
                FilledIconButton(
                    onClick = onTogglePlay,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Pace.Volt, contentColor = Pace.Ink),
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = if (state.playRequested) "暂停" else "播放"
                    },
                ) {
                    if (state.isResolving || state.isBuffering) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Pace.Ink, strokeWidth = 2.5.dp)
                    } else {
                        Icon(
                            imageVector = if (state.playRequested) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Default.SkipNext, contentDescription = "下一首")
                }
                IconButton(onClick = onOpenQueue) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "播放列表")
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                color = Pace.Volt,
                trackColor = Pace.Frost.copy(alpha = .18f),
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
fun AddToCollectionDialog(
    songs: List<Song>,
    collections: List<LocalCollection>,
    onDismiss: () -> Unit,
    onAddToExisting: (Long) -> Unit,
    onCreateAndAdd: (String) -> Unit,
) {
    val first = songs.firstOrNull() ?: return
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (songs.size > 1) "批量收藏到自建歌单 (${songs.size} 首)" else "收藏到自建歌单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (songs.size == 1) "歌曲：${first.name} - ${first.artist}"
                    else "已选 ${songs.size} 首歌曲（含：${first.name} 等）",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("输入新歌单名...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = {
                            if (newName.isNotBlank()) {
                                onCreateAndAdd(newName.trim())
                                onDismiss()
                            }
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "新建并加入")
                    }
                }
                if (collections.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.height(180.dp)) {
                        items(collections, key = { it.id }) { col ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onAddToExisting(col.id)
                                        onDismiss()
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Text(col.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${col.trackCount} 首", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwitchSourceBottomSheet(
    targetSong: Song,
    alternatives: List<Song>,
    isLoading: Boolean,
    onSelect: (Song) -> Unit,
    onDismiss: () -> Unit,
    showRestore: Boolean = false,
    preferDownloads: Boolean = false,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            PaceHeader("跨平台换源")
            if (preferDownloads) {
                Text("优先播放本地已下载文件，未命中时使用所选平台。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (showRestore) {
                TextButton(onClick = { onSelect(targetSong); onDismiss() }) { Text("恢复原曲") }
            }
            Text(targetSong.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            if (isLoading) {
                Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (alternatives.isEmpty()) {
                Text("未在其他平台找到匹配曲目", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(alternatives, key = { it.uniqueKey }) { alt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(alt); onDismiss() }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SourcePill(alt.source)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(alt.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text("${alt.artist} · ${alt.formatDuration()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val sample = alt.source == MusicSource.APPLE.id || alt.extra["is_preview"] == "true"
                            TagPill(if (sample) "试听" else alt.qualityTag(), MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QrLoginDialog(
    state: QrLoginUiState,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onSaveAndOpenApp: (() -> Unit)? = null,
) {
    val openAppLabel = when (state.source) {
        MusicSource.KUGOU -> "保存二维码并打开酷狗 App"
        MusicSource.NETEASE -> "保存二维码并打开网易云"
        MusicSource.QQ -> "保存二维码并打开 QQ"
        MusicSource.BILIBILI -> "保存二维码并打开 B 站"
        else -> "保存二维码到相册"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${state.source.displayName} 扫码登录") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.isLoading) {
                    Box(modifier = Modifier.size(210.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (state.bitmap != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(4.dp),
                    ) {
                        Image(
                            bitmap = state.bitmap.asImageBitmap(),
                            contentDescription = "登录二维码",
                            modifier = Modifier
                                .size(210.dp)
                                .padding(10.dp),
                        )
                    }
                }
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!state.isLoading && state.bitmap != null && onSaveAndOpenApp != null) {
                    FilledTonalButton(
                        onClick = onSaveAndOpenApp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(openAppLabel)
                    }
                    Text(
                        text = "单台手机可存图后在官方 App「扫一扫 → 相册」扫码，授权后切回本软件即自动登录",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("刷新二维码")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
