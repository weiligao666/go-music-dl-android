package com.gomusicdl.android.ui.components

import com.gomusicdl.android.player.WaveformFrame
import com.gomusicdl.android.player.WaveformHistory.Companion.CURSOR
import com.gomusicdl.android.player.WaveformHistory.Companion.SIZE
import com.gomusicdl.android.player.WaveformHistory.Companion.STEP_US
import kotlin.math.abs
import kotlin.math.roundToInt

private const val REFERENCE_TICKS = 32
// Keep the leftmost bar's contrast reference and the ends of partially visible bars.
internal const val WAVE_PADDING = REFERENCE_TICKS + 16

/** Offset is in column widths, relative to the visible left edge. */
internal class WaveformColumns(val levels: FloatArray, val offset: Float, val played: Int)

/** Anchor each group to media time, not screen x. Only the viewport moves between ticks. */
internal fun waveformColumns(frame: WaveformFrame, bars: Int): WaveformColumns {
    val samples = frame.samples
    val padding = (samples.size - SIZE) / 2
    require(bars in 28..SIZE && padding >= 0)
    val time = frame.timeUs.coerceAtLeast(0L)
    val leftTick = time / STEP_US - CURSOR
    val fraction = (time % STEP_US).toFloat() / STEP_US
    // Subtract the absolute origin before converting to Float (long tracks, renderer offsets).
    // Keep even/odd columns anchored too (the Nature reflection uses every other bar).
    val first = Math.floorDiv(leftTick * bars, 2L * SIZE) * 2L - 2L
    val offset = (first * SIZE - leftTick * bars + (.5f - fraction) * bars) / SIZE
    val played = ((CURSOR + .5f) * bars / SIZE - offset).roundToInt()
    val headEnd = padding + CURSOR + 1
    fun boundary(i: Int): Int {
        // The group under the cursor may be incomplete. Split it there so no pulse is
        // dropped or shown early, leaving at least one tick per neighbouring column.
        val nominal = padding + (Math.floorDiv((first + i) * SIZE + bars / 2, bars.toLong()) - leftTick).toInt()
        val limit = headEnd + i - played
        return when {
            i < played -> minOf(nominal, limit)
            i > played -> maxOf(nominal, limit)
            else -> headEnd
        }
    }
    // Overscan both sides so the first / last visible columns aren't recreated at the edge.
    val levels = FloatArray(bars + 6)
    for (i in levels.indices) {
        val start = maxOf(0, boundary(i))
        val end = minOf(boundary(i + 1), samples.size)
        if (start >= end) continue
        var peak = 0f
        var total = 0f
        for (j in start until end) {
            peak = maxOf(peak, samples[j])
            total += samples[j]
        }
        if (peak == 0f) continue
        // Contrast must also be anchored: a new beat must not resize the entire history.
        val refEnd = minOf(end, headEnd)
        var sum = 0f
        var audible = 0
        for (j in maxOf(0, refEnd - REFERENCE_TICKS) until refEnd) {
            if (samples[j] > 0f) {
                sum += samples[j]
                audible++
            }
        }
        val center = (sum / maxOf(1, audible)).coerceIn(.01f, .99f)
        val gain = 1f + 3.5f * (center / .32f).coerceAtMost(1f)
        val level = .45f * peak + .55f * total / (end - start)
        val delta = level - center
        val span = if (delta > 0f) 1f - center else center
        levels[i] = (center + delta * gain / (1f + (gain - 1f) * abs(delta) / span)).coerceIn(0f, 1f)
    }
    return WaveformColumns(levels, offset, played)
}
