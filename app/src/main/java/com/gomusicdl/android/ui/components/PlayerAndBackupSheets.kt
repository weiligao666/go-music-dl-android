package com.gomusicdl.android.ui.components

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gomusicdl.android.data.AppBackupPayload
import com.gomusicdl.android.data.RestoreMergeMode
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.EqPreset
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.formatListenDuration
import com.gomusicdl.android.player.AudioEffectsController
import com.gomusicdl.android.player.AudioEffectsRuntimeInfo
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.theme.positive
import com.gomusicdl.android.ui.theme.warning
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EqualizerBottomSheet(
    settings: AppSettings,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fxInfo by AudioEffectsController.runtimeInfo.collectAsStateWithLifecycle()
    val bands = settings.normalizedEqBands
    val freqLabels = remember(fxInfo.bandCenterFreqHz) {
        AudioEffectsRuntimeInfo.DEFAULT_BAND_FREQS_HZ.mapIndexed { index, fallback ->
            AudioEffectsController.formatFreqLabel(fxInfo.bandCenterFreqHz.getOrElse(index) { fallback })
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PaceHeader("音效与均衡器") {
                TextButton(onClick = vm::resetEqualizer) { Text("重置") }
            }
            SurroundHighlightCard(
                enabled = settings.surroundEnabled,
                preset = settings.surroundPreset,
                strengthPercent = settings.normalizedSurroundStrength,
                onToggle = vm::setSurroundEnabled,
                onOpenDetail = {
                    vm.setShowEqualizerSheet(false)
                    vm.setShowSurroundSheet(true)
                },
            )
            SheetSwitchRow(
                title = "五段均衡器 · ${settings.eqPreset.label}",
                subtitle = when {
                    fxInfo.attachedSessionId <= 0 -> "播放后自动连接音频引擎"
                    !fxInfo.isEqualizerSupported -> "当前设备的音频会话不支持均衡器"
                    else -> "音频引擎已连接，调整即时生效"
                },
                checked = settings.eqEnabled,
                onCheckedChange = vm::setEqEnabled,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EqPreset.entries.forEach { preset ->
                    BrowseChoiceChip(preset.label, settings.eqPreset == preset) { vm.selectEqPreset(preset) }
                }
            }
            Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("增益曲线", style = MaterialTheme.typography.titleSmall)
                    EqCurve(bands, settings.eqEnabled)
                    bands.forEachIndexed { idx, levelMb ->
                        LabeledSlider(
                            label = freqLabels[idx],
                            displayValue = String.format(Locale.ROOT, "%+.1f dB", levelMb / 100f),
                            value = levelMb.toFloat(),
                            valueRange = -1200f..1200f,
                            enabled = settings.eqEnabled,
                            onValueChange = { vm.setEqBandLevel(idx, (it / 50f).roundToInt() * 50) },
                        )
                    }
                    HorizontalDivider(Modifier.padding(bottom = 12.dp))
                    LabeledSlider(
                        label = "重低音增强",
                        displayValue = "${settings.bassBoostStrength / 10}%",
                        value = settings.bassBoostStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = settings.eqEnabled,
                        onValueChange = { vm.setBassBoostStrength((it / 50f).roundToInt() * 50) },
                    )
                }
            }
            Text("音量与过渡", style = MaterialTheme.typography.titleMedium)
            SheetSwitchRow(
                title = "跨平台音量均衡",
                subtitle = "减小歌曲之间的音量落差，限制过高的峰值。",
                checked = settings.volumeLevelingEnabled,
                onCheckedChange = { checked -> vm.updateSettings { it.copy(volumeLevelingEnabled = checked) } },
            )
            SheetSwitchRow(
                title = "平滑淡入淡出",
                subtitle = "暂停、恢复和切歌时，音量渐变。",
                checked = settings.smoothFadeEnabled,
                onCheckedChange = { checked -> vm.updateSettings { it.copy(smoothFadeEnabled = checked) } },
            )
            Text("曲间过渡时长", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSettings.CROSSFADE_OPTIONS_SEC.forEach { sec ->
                    BrowseChoiceChip(if (sec == 0) "关闭" else "${sec}秒", settings.crossfadeDurationSec == sec) {
                        vm.updateSettings { it.copy(crossfadeDurationSec = sec) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EqCurve(bands: List<Int>, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val ink = if (enabled) colors.primary else colors.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 8.dp, vertical = 12.dp)) {
        drawLine(colors.outlineVariant, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx())
        var previous: Offset? = null
        bands.forEachIndexed { index, level ->
            val x = size.width * index / bands.lastIndex
            val point = Offset(x, center.y * (1f - level / 1200f))
            drawLine(colors.outlineVariant, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            previous?.let { drawLine(ink, it, point, 3.dp.toPx(), StrokeCap.Round) }
            drawCircle(ink, 4.dp.toPx(), point)
            previous = point
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    displayValue: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(displayValue, style = MaterialTheme.typography.labelLarge, color = if (enabled) colors.primary else colors.onSurfaceVariant)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                contentDescription = label
                stateDescription = displayValue
            },
        )
    }
}

@Composable
private fun SheetSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(MaterialTheme.shapes.small)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LyricsToolsBottomSheet(
    state: PlaybackUiState,
    settings: AppSettings,
    candidates: List<Song>,
    isSearching: Boolean,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val song = state.currentSong ?: return
    val colors = MaterialTheme.colorScheme
    var searchKeyword by remember(song.uniqueKey) { mutableStateOf("${song.name} ${song.artist}".trim()) }
    var searched by remember(song.uniqueKey) { mutableStateOf(false) }
    val hasTrans = remember(state.lyrics) { state.lyrics.lines.any { it.translation.isNotBlank() } }
    val hasRoma = remember(state.lyrics) { state.lyrics.lines.any { it.romaji.isNotBlank() } }
    val canSearch = !isSearching && searchKeyword.isNotBlank()
    val imported by remember(song.uniqueKey, vm) {
        vm.repository.importedLyrics.observe(song.uniqueKey)
    }.collectAsStateWithLifecycle(initialValue = false)
    // Keep the original queue key even if playback advances while the file picker is visible.
    var pendingOwnerKey by rememberSaveable { mutableStateOf<String?>(null) }
    val pickLyrics = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val owner = pendingOwnerKey
        pendingOwnerKey = null
        if (uri != null && owner != null) vm.importLyricFile(owner, uri)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surface) {
        val focusManager = LocalFocusManager.current
        val search: () -> Unit = {
            if (canSearch) {
                focusManager.clearFocus()
                searched = true
                vm.searchLyricCandidates(searchKeyword)
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            item {
                PaceHeader("歌词调校") {
                    if (state.hasCustomLyricOverride && !imported) {
                        TextButton(onClick = vm::clearManualLyricOverride) { Text("恢复默认") }
                    }
                }
                Text(song.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TagPill(if (hasTrans) "含翻译" else "无翻译", if (hasTrans) colors.primary else colors.onSurfaceVariant)
                    TagPill(if (hasRoma) "含罗马音" else "无罗马音", if (hasRoma) colors.secondary else colors.onSurfaceVariant)
                    if (imported) TagPill("已导入本地歌词", colors.positive)
                    else if (state.hasCustomLyricOverride) TagPill("手选在线歌词", colors.positive)
                }
                Text(
                    if (imported) "本机导入的文件优先显示。清除副本后恢复此前的歌词选择，原文件会保留。"
                    else "可为这首歌导入 LRC、SRT 或 VTT 文件，最大 1 MB。导入后离线也能查看。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            pendingOwnerKey = song.uniqueKey
                            try {
                                // Android providers often label LRC as an unknown binary type.
                                pickLyrics.launch(arrayOf("*/*"))
                            } catch (_: ActivityNotFoundException) {
                                pendingOwnerKey = null
                                vm.showToast("设备上没有可用的文件选择器")
                            }
                        },
                        enabled = pendingOwnerKey == null,
                    ) { Text(if (imported) "替换歌词文件" else "导入歌词文件") }
                    if (imported) {
                        TextButton(onClick = { vm.clearImportedLyrics(song.uniqueKey) }) { Text("清除本机副本") }
                    }
                }
                LyricOffsetPanel(
                    offsetMs = state.lyricOffsetMs,
                    onAdjust = vm.playerController::adjustLyricOffsetMs,
                    onReset = vm.playerController::resetLyricOffset,
                )
            }
            item {
                Text("副行显示", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LyricSecondaryMode.entries.forEach { mode ->
                        BrowseChoiceChip(mode.label, settings.lyricSecondaryMode == mode) {
                            vm.updateSettings { it.copy(lyricSecondaryMode = mode) }
                        }
                    }
                }
                LabeledSlider(
                    label = "歌词字号",
                    displayValue = "${settings.lyricFontSizeSp} sp",
                    value = settings.lyricFontSizeSp.toFloat(),
                    valueRange = 14f..26f,
                    onValueChange = { size -> vm.updateSettings { it.copy(lyricFontSizeSp = size.toInt().coerceIn(14, 26)) } },
                )
                HorizontalDivider()
            }
            if (imported) {
                item {
                    Text(
                        "如需跨平台换词，请先清除上方的本机副本。",
                        modifier = Modifier.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                return@LazyColumn
            }
            item {
                Text("跨平台换词", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = searchKeyword,
                    onValueChange = { searchKeyword = it; searched = false },
                    label = { Text("输入歌名或歌手") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = {
                        FilledIconButton(onClick = search, enabled = canSearch, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Search, contentDescription = "搜词")
                        }
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searched && isSearching) {
                item {
                    Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("正在搜索歌词…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else if (searched && candidates.isNotEmpty()) {
                items(candidates, key = { it.uniqueKey }) { candidate ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = "应用歌词") {
                                vm.applyManualLyricCandidate(candidate) { ok -> if (ok) onDismiss() }
                            }.padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SourcePill(candidate.source)
                        Column(Modifier.weight(1f)) {
                            Text(candidate.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${candidate.artist.ifBlank { "未知歌手" }} · ${candidate.formatDuration()}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("应用", style = MaterialTheme.typography.labelLarge, color = colors.primary)
                    }
                }
            } else if (searched) {
                item {
                    Text("没有匹配结果，试试其他歌名或歌手。", Modifier.padding(top = 12.dp), color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LyricOffsetPanel(offsetMs: Long, onAdjust: (Long) -> Unit, onReset: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val offsetText = when {
        offsetMs > 0L -> String.format(Locale.ROOT, "提前 +%.1f s", offsetMs / 1000.0)
        offsetMs < 0L -> String.format(Locale.ROOT, "延后 %.1f s", offsetMs / 1000.0)
        else -> "同步 0.0 s"
    }
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("歌词偏移 · 按曲记忆", style = MaterialTheme.typography.labelLarge)
                    Text(offsetText, style = MaterialTheme.typography.titleLarge, color = colors.primary)
                }
                TextButton(onClick = onReset, enabled = offsetMs != 0L) { Text("重置") }
            }
            listOf(100L, 500L).forEach { step ->
                val seconds = String.format(Locale.ROOT, "%.1f", step / 1000.0)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-step, step).forEach { delta ->
                        OutlinedButton(
                            onClick = { onAdjust(delta) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        ) {
                            Text(if (delta < 0) "延后 $seconds 秒" else "提前 $seconds 秒", textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            Text("歌词慢了就提前，快了就延后。全屏和桌面歌词同步调整。", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
fun BackupRestorePreviewDialog(
    payload: AppBackupPayload,
    sourceLabel: String,
    onConfirm: (RestoreMergeMode, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val summary = remember(payload) { payload.summarize() }
    var selectedMode by remember(payload) { mutableStateOf(RestoreMergeMode.LIBRARY) }
    var restoreCookies by remember(payload, selectedMode) { mutableStateOf(false) }
    val onlyLibrary = selectedMode == RestoreMergeMode.LIBRARY
    val overwrite = selectedMode == RestoreMergeMode.OVERWRITE

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PaceHeader("恢复备份")
                Text("来源：$sourceLabel${if (summary.appVersion.isNotBlank()) " · v${summary.appVersion}" else ""}")
                Text("备份时间：${summary.formatExportTime()}")
                Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("喜欢 ${summary.favoritesCount} 首 · 最近播放 ${summary.recentCount} 首", style = MaterialTheme.typography.titleSmall)
                        Text("自建歌单 ${summary.collectionsCount} 个，共 ${summary.collectionSongsCount} 首")
                        Text("绑定平台歌单 ${summary.boundPlaylistsCount} 个")
                        if (!onlyLibrary) Text("累计听歌 ${formatListenDuration(summary.listeningTotalSeconds)}")
                        if (!onlyLibrary && summary.lyricCustomizationsCount > 0) {
                            Text("歌词偏移与换词记录 ${summary.lyricCustomizationsCount} 条")
                        }
                    }
                }
                Text("恢复方式", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                Column(Modifier.selectableGroup()) {
                    RestoreMergeMode.entries.filter { mode ->
                        when (mode) {
                            RestoreMergeMode.LIBRARY -> true
                            RestoreMergeMode.MERGE -> !payload.libraryOnly
                            RestoreMergeMode.OVERWRITE -> payload.canOverwrite
                        }
                    }.forEach { mode ->
                        val selected = selectedMode == mode
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                                .selectable(selected, role = Role.RadioButton) { selectedMode = mode }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(mode.label, color = if (selected) colors.primary else colors.onSurface)
                        }
                    }
                }
                if (onlyLibrary) {
                    Text("合并本机喜欢、最近播放、自建和绑定歌单。保留账号、偏好、听歌时长和歌词设置。")
                }
                if (overwrite) {
                    Text("备份将替换本机收藏、歌单、历史、听歌时长和歌词设置。", color = colors.warning)
                } else {
                    Text("合并不会同步删除，另一台设备仍收藏的歌可能重新出现。最近播放去重保留 100 首，旧记录按各自顺序交错排列。")
                }
                if (!onlyLibrary && summary.hasSettings) {
                    Text("应用备份中的偏好与音效设置，保留本机已登录的其他账号的时长数据。")
                }
                if (!onlyLibrary && (summary.cookiesCount > 0 || payload.settings?.webDav?.url?.isNotBlank() == true)) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(restoreCookies, role = Role.Checkbox) { restoreCookies = it },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked = restoreCookies, onCheckedChange = null)
                        Text("同时恢复登录凭证（${summary.cookiesCount} 个平台）及 WebDAV 配置", color = colors.onSurface)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selectedMode, !onlyLibrary && restoreCookies) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (overwrite) "覆盖恢复" else "合并到本机")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
