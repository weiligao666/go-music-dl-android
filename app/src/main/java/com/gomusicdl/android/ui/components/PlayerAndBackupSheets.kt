package com.gomusicdl.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerBottomSheet(
    settings: AppSettings,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val fxInfo by AudioEffectsController.runtimeInfo.collectAsStateWithLifecycle()
    val bands = settings.normalizedEqBands
    val freqLabels = remember(fxInfo.bandCenterFreqHz) {
        List(5) { idx ->
            val hz = fxInfo.bandCenterFreqHz.getOrElse(idx) {
                AudioEffectsRuntimeInfo.DEFAULT_BAND_FREQS_HZ[idx]
            }
            AudioEffectsController.formatFreqLabel(hz)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("内置均衡器与听感音效", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (fxInfo.attachedSessionId > 0) "音频引擎已挂载（实时生效）" else "开始播放音乐后音效自动生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = vm::resetEqualizer) {
                    Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("重置", fontSize = 12.sp)
                }
            }

            // Virtual 5.1 Surround Audio DSP Engine quick entry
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

            // Master EQ Switch
            SheetSwitchRow(
                title = "启用多段均衡器 (EQ)",
                subtitle = "当前预设：${settings.eqPreset.label}",
                checked = settings.eqEnabled,
                onCheckedChange = vm::setEqEnabled,
            )

            // Preset chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.eqPreset == preset,
                        onClick = { vm.selectEqPreset(preset) },
                        label = { Text(preset.label, fontSize = 12.sp) },
                    )
                }
            }

            // 5-band sliders
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    bands.forEachIndexed { idx, levelMb ->
                        val db = levelMb / 100f
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = freqLabels[idx],
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(54.dp),
                            )
                            Slider(
                                value = levelMb.toFloat(),
                                onValueChange = { v -> vm.setEqBandLevel(idx, (v / 50f).roundToInt() * 50) },
                                valueRange = -1200f..1200f,
                                enabled = settings.eqEnabled,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = String.format(Locale.ROOT, "%+.1fdB", db),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (settings.eqEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(54.dp),
                            )
                        }
                    }
                }
            }

            // Bass Boost
            Column {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("重低音增强 (BassBoost)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${settings.bassBoostStrength / 10}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = settings.bassBoostStrength.toFloat(),
                    onValueChange = { vm.setBassBoostStrength((it / 50f).roundToInt() * 50) },
                    valueRange = 0f..1000f,
                    enabled = settings.eqEnabled,
                )
            }

            HorizontalDivider(thickness = 0.5.dp)

            // Cross-platform volume leveling
            SheetSwitchRow(
                title = "跨平台音量均衡（防忽大忽小）",
                subtitle = "动态柔化老歌/新歌及跨平台响度落差，峰值限幅防爆音",
                checked = settings.volumeLevelingEnabled,
                onCheckedChange = { c -> vm.updateSettings { it.copy(volumeLevelingEnabled = c) } },
            )

            // Smooth pause/resume/track fade
            SheetSwitchRow(
                title = "暂停 / 恢复 / 切歌微淡入淡出",
                subtitle = "消除硬切突兀感，听歌衔接更柔和自然",
                checked = settings.smoothFadeEnabled,
                onCheckedChange = { c -> vm.updateSettings { it.copy(smoothFadeEnabled = c) } },
            )

            // Crossfade duration
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("曲间平滑淡出 / 淡入过渡时长", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppSettings.CROSSFADE_OPTIONS_SEC.forEach { sec ->
                        FilterChip(
                            selected = settings.crossfadeDurationSec == sec,
                            onClick = { vm.updateSettings { it.copy(crossfadeDurationSec = sec) } },
                            label = { Text(if (sec == 0) "关闭" else "${sec}秒", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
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
    var searchKeyword by remember(song.uniqueKey) {
        mutableStateOf("${song.name} ${song.artist}".trim())
    }
    val hasTrans = remember(state.lyrics) { state.lyrics.lines.any { it.translation.isNotBlank() } }
    val hasRoma = remember(state.lyrics) { state.lyrics.lines.any { it.romaji.isNotBlank() } }
    val offsetSecText = remember(state.lyricOffsetMs) {
        when {
            state.lyricOffsetMs > 0L -> String.format(Locale.ROOT, "提前 +%.1fs", state.lyricOffsetMs / 1000.0)
            state.lyricOffsetMs < 0L -> String.format(Locale.ROOT, "延后 %.1fs", state.lyricOffsetMs / 1000.0)
            else -> "同步 0.0s"
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("歌词调校与手动换词", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (state.hasCustomLyricOverride) {
                    TextButton(onClick = vm::clearManualLyricOverride) {
                        Icon(Icons.Default.Restore, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("恢复默认", fontSize = 12.sp)
                    }
                }
            }

            // Availability pills
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TagPill(if (hasTrans) "含翻译" else "无翻译", if (hasTrans) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                TagPill(if (hasRoma) "含罗马音" else "无罗马音", if (hasRoma) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline)
                if (state.hasCustomLyricOverride) {
                    TagPill("已自定义歌词", MaterialTheme.colorScheme.secondary)
                }
            }

            // Secondary mode picker (译 / 音 / 全 / 仅原文)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("副行显示（译文 / 罗马音）", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LyricSecondaryMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.lyricSecondaryMode == mode,
                            onClick = { vm.updateSettings { it.copy(lyricSecondaryMode = mode) } },
                            label = { Text(mode.label, fontSize = 12.sp) },
                        )
                    }
                }
            }

            // Time offset fine-tuning (persisted per song)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("时间轴微调（按曲记忆）", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = offsetSecText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (state.lyricOffsetMs == 0L) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { vm.playerController.adjustLyricOffsetMs(-500L) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("-0.5s", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { vm.playerController.adjustLyricOffsetMs(-100L) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("-0.1s", fontSize = 12.sp) }
                        FilledTonalButton(
                            onClick = { vm.playerController.resetLyricOffset() },
                            enabled = state.lyricOffsetMs != 0L,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("重置", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { vm.playerController.adjustLyricOffsetMs(100L) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("+0.1s", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { vm.playerController.adjustLyricOffsetMs(500L) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("+0.5s", fontSize = 12.sp) }
                    }
                    Text(
                        "歌词慢了点「+0.5s」让歌词提前出现，快了点「-0.5s」延后；全屏歌词与桌面歌词同步生效。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Font size quick slider
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("歌词字号 ${settings.lyricFontSizeSp}sp", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(96.dp))
                Slider(
                    value = settings.lyricFontSizeSp.toFloat(),
                    onValueChange = { v -> vm.updateSettings { it.copy(lyricFontSizeSp = v.toInt().coerceIn(14, 26)) } },
                    valueRange = 14f..26f,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(thickness = 0.5.dp)

            // Manual lyric search & replace
            Text("手动搜词换词（支持跨平台匹配）", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = searchKeyword,
                    onValueChange = { searchKeyword = it },
                    placeholder = { Text("输入歌名或歌手搜歌词...") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.searchLyricCandidates(searchKeyword) }),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = { vm.searchLyricCandidates(searchKeyword) },
                    enabled = !isSearching && searchKeyword.isNotBlank(),
                ) {
                    Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("搜词", fontSize = 12.sp)
                }
            }

            if (isSearching) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(90.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp))
                }
            } else if (candidates.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                ) {
                    items(candidates, key = { it.uniqueKey }) { cand ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    vm.applyManualLyricCandidate(cand) { ok ->
                                        if (ok) onDismiss()
                                    }
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SourcePill(cand.source)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cand.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(
                                    "${cand.artist.ifBlank { "未知歌手" }} · ${cand.formatDuration()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Text("应用", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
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
    val summary = remember(payload) { payload.summarize() }
    var selectedMode by remember(payload) { mutableStateOf(RestoreMergeMode.MERGE) }
    var restoreCookies by remember(payload) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认恢复备份数据") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "来源：$sourceLabel${if (summary.appVersion.isNotBlank()) " (v${summary.appVersion})" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "备份时间：${summary.formatExportTime()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("• 我喜欢的音乐：${summary.favoritesCount} 首", style = MaterialTheme.typography.bodySmall)
                        Text("• 自建歌单：${summary.collectionsCount} 个（共 ${summary.collectionSongsCount} 首）", style = MaterialTheme.typography.bodySmall)
                        Text("• 绑定平台歌单：${summary.boundPlaylistsCount} 个", style = MaterialTheme.typography.bodySmall)
                        Text("• 累计听歌时长：${formatListenDuration(summary.listeningTotalSeconds)}", style = MaterialTheme.typography.bodySmall)
                        if (summary.lyricCustomizationsCount > 0) {
                            Text("• 歌词偏移 / 换词记录：${summary.lyricCustomizationsCount} 条", style = MaterialTheme.typography.bodySmall)
                        }
                        if (summary.hasSettings) {
                            Text("• 含偏好与音效设置", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text("选择恢复方式", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RestoreMergeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(mode.label, fontSize = 12.sp) },
                        )
                    }
                }
                if (summary.cookiesCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { restoreCookies = !restoreCookies },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = restoreCookies, onCheckedChange = { restoreCookies = it })
                        Text(
                            "同时恢复备份中的 ${summary.cookiesCount} 个平台登录 Cookie",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selectedMode, restoreCookies) }) {
                Text("立即恢复")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun SheetSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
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
