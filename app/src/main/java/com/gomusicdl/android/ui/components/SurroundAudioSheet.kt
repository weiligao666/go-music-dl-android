package com.gomusicdl.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SpatialAudioOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SurroundPreset
import com.gomusicdl.android.player.SurroundAudioProcessor
import com.gomusicdl.android.player.SurroundChannelLevels
import com.gomusicdl.android.ui.AppViewModel
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

val SurroundGoldPrimary = Color(0xFFD4A853)
val SurroundGoldLight = Color(0xFFF3D999)
val SurroundGoldDeep = Color(0xFF231C11)
val SurroundGoldSurface = Color(0xFF17130C)

/**
 * Prominent golden "沉浸环绕声 Surround Audio" highlight card for the Quality Dialog & Equalizer Sheet.
 */
@Composable
fun SurroundHighlightCard(
    enabled: Boolean,
    preset: SurroundPreset,
    strengthPercent: Int,
    onToggle: (Boolean) -> Unit,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor by animateColorAsState(
        targetValue = if (enabled) SurroundGoldPrimary else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = tween(220),
        label = "surround_card_border",
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (enabled) 1.5.dp else 1.dp, borderColor),
        color = Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onOpenDetail() },
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.horizontalGradient(
                        colors = if (enabled) {
                            listOf(
                                SurroundGoldDeep,
                                Color(0xFF332613),
                            )
                        } else {
                            listOf(
                                MaterialTheme.colorScheme.surfaceContainerHigh,
                                MaterialTheme.colorScheme.surfaceContainer,
                            )
                        },
                    )
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "沉浸环绕声",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (enabled) SurroundGoldLight else MaterialTheme.colorScheme.onSurface,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(SurroundGoldPrimary.copy(alpha = 0.22f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "听感升级",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SurroundGoldPrimary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFF16A34A).copy(alpha = 0.18f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "免VIP通用",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF22C55E),
                            )
                        }
                    }
                    Text(
                        text = "Surround Audio · 环绕音感 最高 5.1 声道",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) SurroundGoldLight.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (enabled) {
                            "已开启：${preset.label} · 环绕强度 ${strengthPercent}%（点此精调声场）"
                        } else {
                            "12 平台与本地歌曲实时 5.1 声场渲染（点此试听对比）"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) SurroundGoldPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                )
            }
        }
    }
}

/**
 * Full interactive "沉浸环绕声 (Surround Audio)" 5.1 DSP control & live A/B comparison bottom sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SurroundAudioBottomSheet(
    settings: AppSettings,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val runtime by SurroundAudioProcessor.runtimeState.collectAsStateWithLifecycle()
    val enabled = settings.surroundEnabled
    val preset = settings.surroundPreset
    val strength = settings.normalizedSurroundStrength

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "沉浸环绕声",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(SurroundGoldPrimary.copy(alpha = 0.2f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "听感升级",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = SurroundGoldPrimary,
                            )
                        }
                    }
                    Text(
                        text = "Surround Audio · 虚拟 5.1 声道实时声场引擎（免 VIP 全平台与本地通用）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = vm::resetSurroundAudio) {
                    Icon(Icons.Default.Refresh, contentDescription = "重置", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("默认", fontSize = 12.sp)
                }
            }

            // Golden 5.1 Orbital Soundstage Card + Live A/B Toggle
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SurroundGoldSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (enabled) SurroundGoldPrimary.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0xFF251D11),
                                    Color(0xFF14100A),
                                ),
                            )
                        )
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "实时分离中置人声、左前/右前器乐、左/右环绕空间与 .1 低音声道，锁定人声清晰结像并展开头外 3D 环绕声场。",
                        style = MaterialTheme.typography.bodySmall,
                        color = SurroundGoldLight.copy(alpha = 0.82f),
                        lineHeight = 18.sp,
                    )

                    SurroundSoundstageCanvas(
                        enabled = enabled,
                        levels = runtime.levels,
                        strengthPercent = strength,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(178.dp),
                    )

                    // Pipeline status badge
                    val pipelineLabel = if (runtime.isPipelineAttached && runtime.sampleRateHz > 0) {
                        val khz = String.format(Locale.ROOT, "%.1fkHz", runtime.sampleRateHz / 1000.0)
                        if (enabled) {
                            "$khz · ${runtime.inputChannelCount}ch → 5.1 虚拟环绕声实时渲染中"
                        } else {
                            "$khz · 标准立体声直通（零音染）"
                        }
                    } else {
                        if (enabled) "已就绪 · 播放任意平台或本地音乐即刻渲染 5.1 声场" else "当前为标准原声模式"
                    }
                    Text(
                        text = pipelineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) SurroundGoldPrimary else Color.White.copy(alpha = 0.55f),
                    )

                    // Seamless Live A/B Comparison Buttons ([标准] vs [沉浸环绕声])
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!enabled) {
                            Button(
                                onClick = { vm.setSurroundEnabled(false) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White.copy(alpha = 0.18f),
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.SpatialAudioOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("标准原声 · 当前", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { vm.setSurroundEnabled(false) },
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("切换标准对比", fontSize = 13.sp, color = Color.White.copy(alpha = 0.88f))
                            }
                        }

                        if (enabled) {
                            Button(
                                onClick = { vm.setSurroundEnabled(true) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SurroundGoldPrimary,
                                    contentColor = Color(0xFF1A1307),
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("沉浸环绕声", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { vm.setSurroundEnabled(true) },
                                border = BorderStroke(1.2.dp, SurroundGoldPrimary),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = SurroundGoldPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("开启沉浸环绕", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = SurroundGoldLight)
                            }
                        }
                    }
                }
            }

            // 5.1 Soundfield Preset Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("5.1 声场听感模式", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SurroundPreset.entries.forEach { item ->
                        val selected = preset == item && enabled
                        FilterChip(
                            selected = selected,
                            onClick = { vm.selectSurroundPreset(item) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SurroundGoldPrimary.copy(alpha = 0.24f),
                                selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                selectedBorderColor = SurroundGoldPrimary,
                            ),
                            label = {
                                Text(
                                    text = item.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                        )
                    }
                }
                Text(
                    text = preset.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Surround Immersion Strength Slider
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "环绕包围强度",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${strength}%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (enabled) SurroundGoldPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    value = strength.toFloat(),
                    onValueChange = { v -> vm.setSurroundStrength((v / 5f).roundToInt() * 5) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = SurroundGoldPrimary,
                        activeTrackColor = SurroundGoldPrimary,
                    ),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("自然微宽", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text("标准 70%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text("全景包裹", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            HorizontalDivider(thickness = 0.5.dp)

            // 6-Channel Virtual 5.1 Live Meter Strip
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "5.1 虚拟声道实时能量分布",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "FL · C · FR · SL · SR · LFE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val lv = if (enabled) runtime.levels else SurroundChannelLevels()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChannelMeterBar("左前 FL", lv.frontLeft, enabled, Modifier.weight(1f))
                    ChannelMeterBar("中置 C", lv.center, enabled, Modifier.weight(1f))
                    ChannelMeterBar("右前 FR", lv.frontRight, enabled, Modifier.weight(1f))
                    ChannelMeterBar("左环 SL", lv.surroundLeft, enabled, Modifier.weight(1f))
                    ChannelMeterBar("右环 SR", lv.surroundRight, enabled, Modifier.weight(1f))
                    ChannelMeterBar("低音 .1", lv.lfe, enabled, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ChannelMeterBar(
    label: String,
    level: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val animatedLevel by animateFloatAsState(
        targetValue = if (enabled) level.coerceIn(0.04f, 1f) else 0.04f,
        animationSpec = tween(durationMillis = 120),
        label = "ch_meter_$label",
    )
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .width(16.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(animatedLevel)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (enabled) {
                            Brush.verticalGradient(listOf(SurroundGoldLight, SurroundGoldPrimary))
                        } else {
                            Brush.verticalGradient(listOf(Color.Gray.copy(alpha = 0.35f), Color.Gray.copy(alpha = 0.25f)))
                        }
                    ),
            )
        }
        Text(
            text = label,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun SurroundSoundstageCanvas(
    enabled: Boolean,
    levels: SurroundChannelLevels,
    strengthPercent: Int,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "surround_orbit")
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbit_deg",
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_200),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbit_pulse",
    )

    val activeGlow by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.25f,
        animationSpec = tween(320),
        label = "active_glow",
    )

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = (minOf(size.width, size.height) / 2f) * 0.88f
        val spread = 0.72f + 0.28f * (strengthPercent / 100f)

        // Ambient golden radial nebula
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    SurroundGoldPrimary.copy(alpha = 0.30f * activeGlow),
                    SurroundGoldPrimary.copy(alpha = 0.10f * activeGlow),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = maxR * 1.12f,
            ),
            radius = maxR * 1.12f,
            center = Offset(cx, cy),
        )

        // Outer & middle acoustic soundstage rings
        val outerR = maxR * spread * (if (enabled) pulse else 1f)
        drawCircle(
            color = SurroundGoldLight.copy(alpha = 0.22f * activeGlow + 0.08f),
            radius = outerR,
            center = Offset(cx, cy),
            style = Stroke(width = 1.4.dp.toPx()),
        )
        drawCircle(
            color = SurroundGoldPrimary.copy(alpha = 0.32f * activeGlow + 0.08f),
            radius = maxR * 0.62f,
            center = Offset(cx, cy),
            style = Stroke(width = 1.2.dp.toPx()),
        )

        // Tilted planetary orbital ring (inspired by Surround Audio emblem)
        rotate(degrees = -18f + (if (enabled) sin(orbitAngle * PI / 180.0).toFloat() * 4f else 0f), pivot = Offset(cx, cy)) {
            val ovalW = outerR * 2.25f
            val ovalH = outerR * 0.72f
            drawOval(
                color = SurroundGoldLight.copy(alpha = 0.36f * activeGlow + 0.06f),
                topLeft = Offset(cx - ovalW / 2f, cy - ovalH / 2f),
                size = Size(ovalW, ovalH),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }

        // LFE (.1) Sub-bass halo around center core
        val lfeEnergy = if (enabled) levels.lfe else 0f
        val lfeRadius = maxR * (0.34f + 0.16f * lfeEnergy)
        drawCircle(
            color = SurroundGoldPrimary.copy(alpha = (0.18f + 0.32f * lfeEnergy) * activeGlow),
            radius = lfeRadius,
            center = Offset(cx, cy),
        )

        // Center vocal core sphere
        val centerEnergy = if (enabled) levels.center else 0f
        val coreRadius = maxR * (0.21f + 0.09f * centerEnergy)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    SurroundGoldLight.copy(alpha = 0.92f * activeGlow + 0.15f),
                    SurroundGoldPrimary.copy(alpha = 0.72f * activeGlow + 0.12f),
                ),
                center = Offset(cx, cy),
                radius = coreRadius,
            ),
            radius = coreRadius,
            center = Offset(cx, cy),
        )

        // 5 Virtual Perimeter Speaker Nodes: C (0° top), FL (-38°), FR (+38°), SL (-125°), SR (+125°)
        data class NodeSpec(val angleDeg: Float, val energy: Float, val baseRadiusDp: Float)
        val nodes = listOf(
            NodeSpec(-90f, if (enabled) levels.center else 0f, 5.5f),          // C (front-top)
            NodeSpec(-132f, if (enabled) levels.frontLeft else 0f, 5.0f),      // FL
            NodeSpec(-48f, if (enabled) levels.frontRight else 0f, 5.0f),      // FR
            NodeSpec(142f, if (enabled) levels.surroundLeft else 0f, 4.8f),    // SL
            NodeSpec(38f, if (enabled) levels.surroundRight else 0f, 4.8f),    // SR
        )
        for (node in nodes) {
            val rad = node.angleDeg * (PI / 180.0)
            val nx = cx + (outerR * cos(rad)).toFloat()
            val ny = cy + (outerR * sin(rad)).toFloat()
            val nodeR = (node.baseRadiusDp.dp.toPx()) * (1f + 0.65f * node.energy)
            drawCircle(
                color = SurroundGoldPrimary.copy(alpha = (0.24f + 0.45f * node.energy) * activeGlow),
                radius = nodeR * 1.9f,
                center = Offset(nx, ny),
            )
            drawCircle(
                color = SurroundGoldLight.copy(alpha = 0.55f * activeGlow + 0.25f),
                radius = nodeR,
                center = Offset(nx, ny),
            )
        }
    }
}
