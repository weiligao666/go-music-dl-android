package com.gomusicdl.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SurroundPreset
import com.gomusicdl.android.player.SurroundAudioProcessor
import com.gomusicdl.android.player.SurroundChannelLevels
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.theme.Pace
import java.util.Locale
import kotlin.math.roundToInt

/** Compact entry shared by the quality dialog and the equalizer. */
@Composable
fun SurroundHighlightCard(
    enabled: Boolean,
    preset: SurroundPreset,
    strengthPercent: Int,
    onToggle: (Boolean) -> Unit,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = Pace.Ink,
        contentColor = Pace.Frost,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .background(Brush.horizontalGradient(listOf(Pace.Ink, Pace.Track)))
                .padding(end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f)
                    .clickable(role = Role.Button, onClickLabel = "打开环绕声设置", onClick = onOpenDetail)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("沉浸环绕声", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (enabled) "${preset.label} · $strengthPercent%" else "标准原声 · 虚拟 5.1 已关闭",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("A/B 试听与调节", style = MaterialTheme.typography.labelLarge, color = Pace.Ice)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Pace.Ice, modifier = Modifier.size(18.dp))
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.semantics { contentDescription = "沉浸环绕声" },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Pace.Ink,
                    checkedTrackColor = Pace.Volt,
                    uncheckedThumbColor = Pace.Frost,
                    uncheckedTrackColor = Pace.Ink,
                    uncheckedBorderColor = Pace.Frost,
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SurroundAudioBottomSheet(
    settings: AppSettings,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val enabled = settings.surroundEnabled
    val preset = settings.surroundPreset
    val strength = settings.normalizedSurroundStrength
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PaceHeader("沉浸环绕声") {
                TextButton(onClick = vm::resetSurroundAudio) { Text("恢复默认") }
            }
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = Pace.Ink,
                contentColor = Pace.Frost,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Pace.Track, Pace.Ink, Pace.Ink)))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SurroundComparison(enabled, vm::setSurroundEnabled)
                    SurroundMonitor(vm, enabled, strength)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("虚拟 5.1 声场", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SurroundPreset.entries.forEach { item ->
                        BrowseChoiceChip(item.label, enabled && preset == item) { vm.selectSurroundPreset(item) }
                    }
                }
                Text(
                    text = if (enabled) preset.subtitle else "B · ${preset.label}：${preset.subtitle}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                if (!enabled) {
                    Text("选择预设或调整强度会切换到 B 环绕模式。", style = MaterialTheme.typography.bodyMedium, color = colors.primary)
                }
            }
            Column {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("环绕强度", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text("$strength%", style = MaterialTheme.typography.titleLarge, color = colors.primary)
                }
                Slider(
                    value = strength.toFloat(),
                    onValueChange = { vm.setSurroundStrength((it / 5f).roundToInt() * 5) },
                    valueRange = 0f..100f,
                    steps = 19,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                        contentDescription = "环绕强度"
                        stateDescription = "$strength%"
                    },
                )
                Text(
                    "从自然微宽到全景包围 · 默认 ${AppSettings.DEFAULT_SURROUND_STRENGTH}%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SurroundComparison(enabled: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(false, true).forEach { surround ->
            val selected = enabled == surround
            val fill = when {
                !selected -> Pace.Frost.copy(alpha = .12f)
                surround -> Pace.Volt
                else -> Pace.Frost
            }
            Row(
                modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.medium).background(fill)
                    .selectable(selected = selected, role = Role.RadioButton) { onSelect(surround) }
                    .padding(horizontal = 6.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected) Icon(Icons.Default.Check, null, tint = Pace.Ink, modifier = Modifier.size(18.dp))
                Text(
                    if (surround) "B  环绕" else "A  原声",
                    color = if (selected) Pace.Ink else Pace.Frost,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private val SilentLevels = SurroundChannelLevels()

@Composable
private fun SurroundMonitor(vm: AppViewModel, enabled: Boolean, strength: Int) {
    val runtime = SurroundAudioProcessor.runtimeState.collectAsStateWithLifecycle()
    val playback = vm.playerController.state.collectAsStateWithLifecycle()
    // Keep high-frequency PCM changes in the draw phase; paused playback can retain a nonzero snapshot.
    val format by remember(runtime) { derivedStateOf { runtime.value.copy(levels = SilentLevels) } }
    val playing by remember(playback) { derivedStateOf { playback.value.isPlaying && !playback.value.isBuffering } }
    val attached = format.isPipelineAttached && format.sampleRateHz > 0 && format.inputChannelCount > 0
    val active = enabled && format.enabled && attached && playing
    val levels = remember(runtime, active) {
        derivedStateOf {
            if (active) runtime.value.levels.takeUnless { it.isSilent } ?: SilentLevels else SilentLevels
        }
    }
    val silent by remember(levels) { derivedStateOf { levels.value.isSilent } }
    val status = when {
        !enabled -> "标准原声 · 环绕已关闭"
        !playing -> "等待播放 · 虚拟 5.1"
        !attached || !format.enabled -> "等待音频接入"
        silent -> "虚拟 5.1 · 暂无信号"
        else -> "虚拟 5.1 · 实时电平"
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(status, color = if (silent) Pace.Frost else Pace.Volt, style = MaterialTheme.typography.labelLarge)
        if (attached) {
            Text(
                String.format(Locale.ROOT, "%.1f kHz · %d 声道输入", format.sampleRateHz / 1000.0, format.inputChannelCount),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        SurroundSoundstageCanvas(levels, if (enabled) strength else 0)
    }
    ChannelRows.forEach { channels ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            channels.forEach { channel ->
                ChannelMeter(channel, levels, Modifier.weight(1f))
            }
        }
    }
}

/** Virtual speaker positions on the oval; the LFE channel drives the ring around the listener. */
private enum class VirtualChannel(
    val label: String,
    val x: Float,
    val y: Float,
    val tint: Color,
    val energy: (SurroundChannelLevels) -> Float,
) {
    FL("左前 FL", -.5f, -.866f, Pace.Ice, SurroundChannelLevels::frontLeft),
    C("中置 C", 0f, -1f, Pace.Volt, SurroundChannelLevels::center),
    FR("右前 FR", .5f, -.866f, Pace.Ice, SurroundChannelLevels::frontRight),
    SL("左环 SL", -.94f, .342f, Pace.Ice, SurroundChannelLevels::surroundLeft),
    LFE("低音 LFE", 0f, 0f, Pace.Volt, SurroundChannelLevels::lfe),
    SR("右环 SR", .94f, .342f, Pace.Ice, SurroundChannelLevels::surroundRight),
}

private val ChannelRows = VirtualChannel.entries.chunked(3)

@Composable
private fun ChannelMeter(channel: VirtualChannel, levels: State<SurroundChannelLevels>, modifier: Modifier) {
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = ProgressBarRangeInfo(channel.energy(levels.value).coerceIn(0f, 1f), 0f..1f)
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(channel.label, style = MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
            val energy = channel.energy(levels.value).coerceIn(0f, 1f)
            drawRect(Pace.Frost.copy(alpha = .16f))
            drawRect(channel.tint, size = Size(size.width * energy, size.height))
            for (i in 1 until 8) {
                val x = size.width * i / 8f
                drawLine(Pace.Ink, Offset(x + 1.dp.toPx(), 0f), Offset(x - 1.dp.toPx(), size.height), 1.dp.toPx())
            }
        }
    }
}

@Composable
private fun SurroundSoundstageCanvas(levels: State<SurroundChannelLevels>, strength: Int) {
    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val signal = levels.value
            val radiusY = minOf(size.height * .36f, size.width * .22f)
            val radiusX = minOf(size.width * .405f, radiusY * 2.15f) * (.82f + .18f * strength / 100f)
            val lane = Pace.Frost.copy(alpha = .22f)
            for (index in 0..2) {
                val scale = 1f - index * .14f
                drawOval(
                    color = lane,
                    topLeft = Offset(center.x - radiusX * scale, center.y - radiusY * scale),
                    size = Size(2 * radiusX * scale, 2 * radiusY * scale),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            for (channel in VirtualChannel.entries) {
                if (channel == VirtualChannel.LFE) continue
                val energy = channel.energy(signal).coerceIn(0f, 1f)
                val axis = Offset(radiusX * channel.x, radiusY * channel.y)
                val point = center + axis
                drawLine(lane, center, point, 1.dp.toPx())
                drawCircle(Pace.Frost.copy(alpha = .52f), 5.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
                if (energy > 0f) {
                    drawLine(channel.tint, point, point - axis * (.72f * energy), 3.dp.toPx(), StrokeCap.Round)
                    drawCircle(channel.tint.copy(alpha = energy * .35f), (6f + 14f * energy).dp.toPx(), point)
                    drawCircle(channel.tint, (3f + 5f * energy).dp.toPx(), point)
                }
            }
            val bass = signal.lfe.coerceIn(0f, 1f)
            drawCircle(Pace.Ink, 20.dp.toPx())
            drawCircle(lane, 20.dp.toPx(), style = Stroke(1.dp.toPx()))
            if (bass > 0f) {
                drawCircle(Pace.Volt.copy(alpha = bass), (20f + 13f * bass).dp.toPx(), style = Stroke(3.dp.toPx()))
            }
        }
        Icon(Icons.Default.Headphones, null, tint = Pace.Frost, modifier = Modifier.size(24.dp))
    }
}
