package com.gomusicdl.android.player

import kotlin.math.max
import kotlin.math.min

/**
 * Rebuild the wave fronts from the same media clock as the sound. A seek, a
 * change of track or a pause never leaves a wall-clock animation running.
 */
internal class RippleField {
    val radii = FloatArray(8)
    val forces = FloatArray(8)
    var impact = 0f
        private set

    fun update(frame: WaveformFrame) {
        radii.fill(0f)
        forces.fill(0f)
        impact = 0f
        if (frame.timeUs < 0) return
        val samples = frame.samples
        val head = WaveformHistory.CURSOR
        val tick = frame.timeUs / WaveformHistory.STEP_US
        val fraction = (frame.timeUs % WaveformHistory.STEP_US).toFloat() / WaveformHistory.STEP_US
        var last = -16
        var slot = 0
        // Only audible samples count. The decoder can already hold 320 ms of future audio.
        for (i in head - 76..head) {
            val level = samples[i]
            if (level < .024f || i - last < 7) continue
            val prior = (samples[i - 1] + samples[i - 2] + samples[i - 3]) / 3f
            val attack = level - prior > max(.014f, prior * .15f)
            // Sustained notes have no second attack. Emit quieter ripples on their
            // media-time boundaries only while there is measurable sound.
            val sustained = (tick - (head - i)) % 16L == 0L && i - last >= 12
            if (!attack && !sustained) continue
            last = i
            var peak = level
            for (j in i + 1..min(i + 5, head)) peak = max(peak, samples[j])
            // Lift quiet passages without flattening the loudest quarter of the range.
            val intensity = peak * (1f + .30f * (1f - peak))
            val age = head - i + fraction
            val life = age / (30f + intensity * 24f)
            if (life >= 1f) continue
            val remaining = 1f - life
            // Stronger attacks travel faster and farther. The crest decays as it spreads.
            radii[slot] = .025f + (.33f + intensity * 1.06f) * life * (1.5f - .5f * life)
            forces[slot] = intensity * remaining * (if (attack) 1f else .7f)
            impact = max(impact, forces[slot] * (1f - age / 8f).coerceAtLeast(0f))
            slot++
        }
        impact = max(impact, samples[head] * .44f)
    }
}
