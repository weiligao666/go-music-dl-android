package com.gomusicdl.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.WaveformStyle
import com.gomusicdl.android.model.WaveformMode
import com.gomusicdl.android.player.WaveformFrame
import com.gomusicdl.android.player.PlaybackWaveform
import com.gomusicdl.android.player.WaveformHistory
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WaveformStyleButton(
    settings: AppSettings,
    update: (WaveformStyle, WaveformMode, Boolean) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val selected = settings.waveformStyle
    val enabled = settings.waveformEnabled
    val mode = settings.waveformMode
    val ripple = mode == WaveformMode.RIPPLE
    FilterChip(
        selected = enabled,
        onClick = { choosing = true },
        shape = CircleShape,
        leadingIcon = {
            Icon(if (ripple && enabled) Icons.Default.WaterDrop else Icons.Default.GraphicEq, null, Modifier.size(16.dp))
        },
        label = { Text(if (enabled) (if (ripple) "涟漪 · " else "音纹 · ") + selected.label else "音纹") },
    )
    if (!choosing) return
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = { choosing = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("音纹", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Switch(enabled, onCheckedChange = {
                    update(selected, mode, it)
                    choosing = false
                }, modifier = Modifier.semantics { contentDescription = "显示音纹" })
            }
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHighest, CircleShape)
                .padding(4.dp).selectableGroup()) {
                WaveformMode.entries.forEach { option ->
                    val active = mode == option
                    val color = if (active) colors.onPrimary else colors.onSurfaceVariant
                    Row(
                        Modifier.weight(1f).clip(CircleShape)
                            .background(if (active) colors.primary else Color.Transparent)
                            .selectable(active, role = Role.Tab) { update(selected, option, true) }
                            .heightIn(min = 42.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (option == WaveformMode.RIPPLE) Icons.Default.WaterDrop else Icons.Default.GraphicEq,
                            null, Modifier.size(18.dp), tint = color)
                        Spacer(Modifier.width(6.dp))
                        Text(if (option == WaveformMode.RIPPLE) "3D 涟漪" else option.label,
                            style = MaterialTheme.typography.titleSmall, color = color)
                    }
                }
            }
            // These small, static previews also work while playback is paused.
            val sample = remember { floatArrayOf(
                .06f,.12f,.24f,.39f,.28f,.15f,.08f,.16f,.26f,.63f,.86f,.74f,.35f,.25f,
                .13f,.19f,.34f,.59f,.47f,.23f,.12f,.08f,.21f,.44f,.51f,.36f,.18f,.06f,
            ) }
            val drop = remember {
                val levels = FloatArray(WaveformHistory.SIZE)
                for (age in listOf(32, 19, 8, 0)) levels[WaveformHistory.CURSOR - age] = .66f
                WaveformFrame(levels, WaveformHistory.CURSOR * WaveformHistory.STEP_US)
            }
            WaveformStyle.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { style ->
                        val active = enabled && style == selected
                        val shape = RoundedCornerShape(18.dp)
                        Column(
                            Modifier.weight(1f).clip(shape)
                                .background(if (active) colors.primaryContainer else colors.surfaceContainerLow)
                                .then(if (active) Modifier.border(1.5.dp, colors.primary, shape) else Modifier)
                                .clickable(role = Role.Button) {
                                    update(style, mode, true)
                                    choosing = false
                                }.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val preview = Modifier.fillMaxWidth().height(54.dp)
                            if (ripple) RipplePlot(style, drop, preview, swatch = true)
                            else WavePlot(style, preview, swatch = sample)
                            Row(Modifier.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(style.label, style = MaterialTheme.typography.titleSmall,
                                    color = if (active) colors.primary else colors.onSurface,
                                    modifier = Modifier.weight(1f))
                                if (active) Icon(Icons.Default.Check, "已选择", Modifier.size(18.dp), tint = colors.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaybackWaveformView(
    style: WaveformStyle,
    mode: WaveformMode,
    trackKey: String,
    playing: Boolean,
    positionMs: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keep the redraw local to this canvas. Nothing ticks under a stopped activity.
    val owner = LocalLifecycleOwner.current
    val padding = if (mode == WaveformMode.WAVE) WAVE_PADDING else 0
    val frame = remember(trackKey, mode) { mutableStateOf(PlaybackWaveform.frame(padding)) }
    LaunchedEffect(owner, trackKey, mode, playing, if (playing) 0L else positionMs) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            frame.value = PlaybackWaveform.frame(padding)
            if (!playing) {
                // A paused seek is delivered to the audio sink after the UI position changes.
                delay(180L)
                frame.value = PlaybackWaveform.frame(padding)
                return@repeatOnLifecycle
            }
            while (isActive) {
                if (mode == WaveformMode.RIPPLE) delay(32L) else withFrameNanos { }
                val next = PlaybackWaveform.frame(padding)
                if (next.timeUs != frame.value.timeUs) frame.value = next
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val description = if (expanded) "收起音纹" else "展开音纹"
    BoxWithConstraints(
        modifier.clip(RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClickLabel = description, onClick = onToggle)
            .semantics { contentDescription = description + " · " + mode.label + " · " + style.label },
    ) {
        val generous = mode == WaveformMode.WAVE && expanded && maxHeight >= 154.dp
        val tall = maxHeight >= 250.dp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (generous) {
                val time = (positionMs / 1000L).coerceAtLeast(0L)
                Text(String.format(Locale.ROOT, "%02d:%02d", time / 60, time % 60),
                    fontSize = if (tall) 46.sp else 30.sp,
                    lineHeight = if (tall) 54.sp else 38.sp,
                    fontWeight = FontWeight.Light, color = colors.onSurface, maxLines = 1)
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (mode == WaveformMode.RIPPLE) {
                    RippleViewport(style, frame.value, expanded)
                } else {
                    WavePlot(style, Modifier.fillMaxSize().padding(vertical = if (expanded) 8.dp else 3.dp), live = frame)
                }
                if (mode != WaveformMode.RIPPLE) {
                    Icon(
                        if (expanded) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull, null,
                        modifier = Modifier.align(Alignment.TopEnd).padding(7.dp).size(14.dp),
                        tint = if (style == WaveformStyle.TECH) Color(0xff99d8ff) else colors.onSurfaceVariant.copy(alpha = .7f),
                    )
                }
            }
            if (generous) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    for (n in 4 downTo 0) {
                        val seconds = positionMs / 1000 - n
                        Text(if (seconds < 0) "" else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60),
                            modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (n == 0) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun WavePlot(
    style: WaveformStyle,
    modifier: Modifier,
    live: State<WaveformFrame>? = null,
    swatch: FloatArray? = null,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = MaterialTheme.colorScheme.surface.luminance() < .4f
    Canvas(modifier.clip(RoundedCornerShape(if (swatch != null) 10.dp else 16.dp))) {
        if (size.width < 2 || size.height < 2) return@Canvas
        // Read live state only here: a screen refresh invalidates the canvas, not the player UI.
        val visible = swatch?.size ?: (size.width / 6.3.dp.toPx()).roundToInt().coerceIn(28, 100)
        val plot = live?.let { waveformColumns(it.value, visible) }
        val columns = swatch ?: requireNotNull(plot).levels
        val bars = columns.size
        val step = size.width / visible
        val left = (plot?.offset ?: 0f) * step
        val mid = size.height / 2f
        val cursor = if (swatch != null) size.width else size.width * (WaveformHistory.CURSOR + .5f) / WaveformHistory.SIZE
        val split = plot?.played ?: bars
        fun amplitude(i: Int, radius: Int = 0): Float {
            val index = i.coerceIn(columns.indices)
            if (radius == 0) return columns[index]
            val low = if (index < split) 0 else split
            val high = if (index < split) split - 1 else columns.lastIndex
            var sum = 0f
            var weight = 0f
            for (j in -radius..radius) {
                val w = (radius + 1 - abs(j)).toFloat()
                sum += columns[(index + j).coerceIn(low, high)] * w
                weight += w
            }
            return sum / weight
        }
        fun x(i: Int) = left + (i + .5f) * step
        val muted = ink.copy(alpha = .22f)
        when (style) {
            WaveformStyle.BLUE_WHITE, WaveformStyle.COLORFUL -> {
                val blueWhite = style == WaveformStyle.BLUE_WHITE
                val sky = if (dark) Color(0xFF90E7FF) else Color(0xFF339BFF)
                val blue = if (dark) Color(0xFF508EFF) else Color(0xFF1546CA)
                if (blueWhite) {
                    val ice = if (dark) Color(0xFF102456) else Color(0xFFDDEBFF)
                    val base = if (dark) Color(0xFF081631) else Color.White
                    drawRect(Brush.verticalGradient(listOf(base, ice, base)))
                }
                val spectrum = if (blueWhite) Brush.horizontalGradient(
                    listOf(sky, blue, sky, blue, Color(0xFF428BFF)), endX = cursor,
                ) else Brush.horizontalGradient(listOf(
                    Color(0xFF23B5F5), Color(0xFF4477FF), Color(0xFF8968FB),
                    Color(0xFFDC6DD4), Color(0xFFFF757B), Color(0xFFFF9C38),
                ), endX = cursor)
                for (i in 0 until bars) {
                    val h = maxOf(1.1.dp.toPx(), mid * .94f * amplitude(i))
                    val start = Offset(x(i), mid - h)
                    val end = Offset(x(i), mid + h)
                    val width = step * .67f
                    if (i < split) drawLine(spectrum, start, end, width, StrokeCap.Round)
                    else drawLine(if (blueWhite) blue.copy(.24f) else muted, start, end, width, StrokeCap.Round)
                }
                if (swatch == null) {
                    if (blueWhite) drawPlayhead(cursor, blue, sky)
                    else drawPlayhead(cursor, Color(0xFFFF9348), Color(0xFF5573F8))
                }
            }
            WaveformStyle.FRESH -> {
                val aqua = if (dark) Color(0xFF5FE3CD) else Color(0xFF0CABA3)
                val blue = if (dark) Color(0xFF8FCDFF) else Color(0xFF3E91EC)
                val line = Brush.horizontalGradient(listOf(blue, aqua, blue))
                for (sign in listOf(-1, 1)) {
                    val edge = profile(bars, mid, left, step) { i -> mid + sign * (.8.dp.toPx() + mid * .88f * amplitude(i, 1)) }
                    drawPath(edge, line, style = Stroke(2.8.dp.toPx()))
                    edge.lineTo(size.width, mid)
                    edge.lineTo(0f, mid)
                    edge.close()
                    drawPath(edge, Brush.verticalGradient(listOf(aqua.copy(.56f), blue.copy(.04f), aqua.copy(.56f))))
                }
                if (swatch == null) drawPlayhead(cursor, aqua, blue)
            }
            WaveformStyle.MINIMAL -> {
                drawLine(ink.copy(.18f), Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
                for (i in 0 until bars) {
                    val h = maxOf(.5.dp.toPx(), mid * .93f * amplitude(i))
                    drawLine(if (i < split) ink else muted, Offset(x(i), mid - h), Offset(x(i), mid + h),
                        step * .54f, StrokeCap.Round)
                }
                if (swatch == null) drawPlayhead(cursor, ink, ink)
            }
            WaveformStyle.NATURE -> {
                val base = size.height * .8f
                val mountain = if (dark) Color(0xFF66CE99) else Color(0xFF197456)
                val gold = Color(0xFFFFB653)
                drawCircle(gold, minOf(size.height * .105f, size.width * .055f),
                    Offset(size.width * .75f, size.height * .27f))
                for (layer in 0..2) {
                    val color = when (layer) {
                        0 -> Color(0xFF94C9A2).copy(.6f)
                        1 -> Color(0xFF55AB87).copy(.75f)
                        else -> mountain
                    }
                    val path = profile(bars, base, left, step) { i ->
                        val value = amplitude(i - (2 - layer) * 3, 3 - layer)
                        base - value * size.height * (.84f - layer * .19f)
                    }
                    path.lineTo(size.width, base + 1.dp.toPx())
                    path.lineTo(0f, base + 1.dp.toPx())
                    path.close()
                    drawPath(path, color)
                }
                for (i in 0 until bars step 2) {
                    drawLine(mountain.copy(.4f), Offset(x(i), base + 3.dp.toPx()),
                        Offset(x(i), base + 3.dp.toPx() + size.height * .12f * amplitude(i, 2)), step)
                }
                if (swatch == null) drawPlayhead(cursor, gold, mountain)
            }
            WaveformStyle.TECH -> {
                val cyan = Color(0xFF44F5FF)
                val violet = Color(0xFFB08AFF)
                val indigo = Color(0xFF6670FF)
                drawRect(Brush.radialGradient(listOf(Color(0xFF1A2470), Color(0xFF090F36), Color(0xFF030723)),
                    radius = size.maxDimension * .7f))
                val beam = Brush.horizontalGradient(listOf(cyan, Color(0xFF82CBFF), violet, Color(0xFF697AFF), cyan))
                val core = if (swatch != null) 1.65.dp.toPx() else 2.8.dp.toPx()
                // Each edge follows the envelope. The slower reflections trail actual peaks.
                for (sign in listOf(-1, 1)) {
                    val edge = profile(bars, mid, left, step) { i -> mid + sign * (core * .35f + mid * .87f * amplitude(i)) }
                    drawPath(edge, beam, alpha = .09f, style = Stroke(core * 5f))
                    drawPath(edge, beam, alpha = .25f, style = Stroke(core * 2.4f))
                    drawPath(edge, beam, style = Stroke(core))
                    drawPath(edge, Color.White.copy(.72f), style = Stroke(core * .33f))
                    edge.lineTo(0f, mid)
                    edge.close()
                    drawPath(edge, Brush.verticalGradient(listOf(
                        cyan.copy(.55f), indigo.copy(.07f), violet.copy(.55f),
                    )))
                }
                for (layer in 1..2) {
                    val trail = profile(bars, mid, left, step) { i ->
                        val a = amplitude(i - 2 * layer, 3)
                        val b = amplitude(i + layer, 2)
                        mid + (a - b) * mid * (if (layer == 2) .65f else -.58f)
                    }
                    val tint = if (layer == 1) cyan else violet
                    drawPath(trail, tint.copy(.17f), style = Stroke(core * 2.8f))
                    drawPath(trail, tint.copy(.85f), style = Stroke(core * .82f))
                }
                if (swatch == null) drawPlayhead(cursor, violet, cyan)
            }
        }
    }
}

private inline fun profile(bars: Int, base: Float, left: Float, width: Float, ordinate: (Int) -> Float): Path {
    val path = Path()
    path.moveTo(left, base)
    var previous = ordinate(0)
    for (i in 1 until bars) {
        val y = ordinate(i)
        path.quadraticTo(left + (i - .5f) * width, previous, left + i * width, (y + previous) / 2f)
        previous = y
    }
    path.lineTo(left + bars * width, base)
    return path
}

private fun DrawScope.drawPlayhead(x: Float, top: Color, bottom: Color) {
    val pad = 3.dp.toPx()
    val a = Offset(x, pad)
    val b = Offset(x, size.height - pad)
    drawLine(Brush.verticalGradient(listOf(top, bottom)), a, b, 2.dp.toPx())
    drawCircle(top, 2.8.dp.toPx(), a)
    drawCircle(bottom, 2.8.dp.toPx(), b)
}
