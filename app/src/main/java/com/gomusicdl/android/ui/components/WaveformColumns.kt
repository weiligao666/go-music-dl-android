package com.gomusicdl.android.ui.components

import com.gomusicdl.android.player.WaveformHistory
import kotlin.math.abs
import kotlin.math.roundToInt

/** Display-only contrast. Never rescale PCM or the envelope used by the ripple detector. */
internal fun waveformColumns(samples: FloatArray, bars: Int): FloatArray {
    require(samples.size == WaveformHistory.SIZE && bars in 2..samples.size)
    val played = WaveformHistory.CURSOR + 1
    var sum = 0f
    var audible = 0
    for (i in 0 until played) {
        if (samples[i] > 0f) {
            sum += samples[i]
            audible++
        }
    }
    // Empty history at startup and decoded audio ahead of the playhead must not
    // change the reference level. Avoid amplifying noise in very quiet passages.
    val center = (sum / maxOf(1, audible)).coerceIn(.01f, .99f)
    val gain = 1f + 3.5f * (center / .32f).coerceAtMost(1f)
    val result = FloatArray(bars)
    fun reduce(first: Int, end: Int, from: Int, until: Int) {
        for (i in first until end) {
            val start = from + (i - first) * (until - from) / (end - first)
            val stop = from + (i + 1 - first) * (until - from) / (end - first)
            var peak = 0f
            var total = 0f
            for (j in start until stop) {
                peak = maxOf(peak, samples[j])
                total += samples[j]
            }
            // Include every 40 ms bin, keeping short transients without turning
            // the whole column into the maximum. Soft knees pin silence and 1.
            val level = .45f * peak + .55f * total / (stop - start)
            if (level == 0f) continue
            val delta = level - center
            val span = if (delta > 0f) 1f - center else center
            result[i] = (center + delta * gain / (1f + (gain - 1f) * abs(delta) / span)).coerceIn(0f, 1f)
        }
    }
    val split = ((WaveformHistory.CURSOR + .5f) * bars / samples.size).roundToInt()
        .coerceIn(maxOf(1, bars - (samples.size - played)), minOf(played, bars - 1))
    reduce(0, split, 0, played)
    reduce(split, bars, played, samples.size)
    return result
}
