package com.gomusicdl.android.player

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

/** One short envelope per 40 ms of media time. No PCM is retained or sent to the UI. */
internal class WaveformHistory {
    private val ticks = LongArray(256) { Long.MIN_VALUE }
    private val levels = FloatArray(ticks.size)
    private val streams = LongArray(ticks.size)
    private var lastTick = Long.MIN_VALUE
    private var lastStream = Long.MIN_VALUE
    private var sum = 0.0
    private var peak = 0
    private var count = 0

    @Synchronized
    fun clear() {
        ticks.fill(Long.MIN_VALUE)
        lastTick = Long.MIN_VALUE
    }

    // Called on the audio thread, after both the fast copy and the surround mix.
    // Absolute reads preserve the buffer's position, limit, byte order and samples.
    fun accept(pcm: ByteBuffer, rate: Int, startUs: Long, stream: Long) {
        if (rate <= 0 || startUs < 0) return
        val frames = pcm.remaining() / 4
        var frame = 0
        while (frame < frames) {
            val timeUs = startUs + frame * 1_000_000L / rate
            val tick = timeUs / STEP_US
            val next = (((tick + 1) * STEP_US - startUs) * rate + 999_999L) / 1_000_000L
            val stop = minOf(frames.toLong(), next).toInt().coerceAtLeast(frame + 1)
            if (tick != lastTick || stream != lastStream) {
                sum = 0.0
                peak = 0
                count = 0
                lastTick = tick
                lastStream = stream
            }
            var i = pcm.position() + frame * 4
            val end = pcm.position() + stop * 4
            // The two channels contribute energy separately even in opposite phase.
            var energy = 0L
            var highest = peak
            while (i < end) {
                val sample = pcm.getShort(i).toInt()
                highest = maxOf(highest, abs(sample))
                energy += sample * sample
                i += 2
            }
            sum += energy
            peak = highest
            count += (stop - frame) * 2
            frame = stop
            val amplitude = (sqrt(sum / count) * .8 + peak * .2) / 32768.0
            val level = if (amplitude < .0003) 0f else sqrt(amplitude).toFloat().coerceAtMost(1f)
            synchronized(this) {
                val slot = (tick % ticks.size).toInt()
                ticks[slot] = tick
                streams[slot] = stream
                levels[slot] = level
            }
        }
    }

    /** Never fill a hole in the decoded timeline with data from another track. */
    @Synchronized
    fun read(headUs: Long, padding: Int = 0): FloatArray {
        val result = FloatArray(SIZE + 2 * padding)
        if (headUs < 0) return result
        val head = headUs / STEP_US
        val here = (head % ticks.size).toInt()
        val previous = ((head + ticks.size - 1) % ticks.size).toInt()
        val stream = when {
            ticks[here] == head -> streams[here]
            ticks[previous] == head - 1 -> streams[previous]
            else -> return result
        }
        for (i in result.indices) {
            val tick = head + i - CURSOR - padding
            if (tick < 0) continue
            val slot = (tick % ticks.size).toInt()
            if (ticks[slot] == tick && streams[slot] == stream) result[i] = levels[slot]
        }
        return result
    }

    companion object {
        const val SIZE = 120
        const val CURSOR = 111
        const val STEP_US = 40_000L
    }
}

/** AudioSink position and decoder timestamps share the same renderer clock, even at 2×. */
internal object PlaybackWaveform {
    private val history = WaveformHistory()
    @Volatile private var headUs = -1L
    @Volatile var enabled = true

    fun moveHead(positionUs: Long) {
        if (positionUs >= 0L) headUs = positionUs
    }

    fun clear() {
        headUs = -1L
        history.clear()
    }

    fun capture(output: ByteBuffer, rate: Int, startUs: Long, stream: Long) {
        if (enabled) history.accept(output, rate, startUs, stream)
    }

    fun snapshot(): FloatArray = history.read(if (enabled) headUs else -1L)

    fun frame(padding: Int = 0): WaveformFrame {
        val time = if (enabled) headUs else -1L
        return WaveformFrame(history.read(time, padding), time)
    }
}

internal data class WaveformFrame(val samples: FloatArray, val timeUs: Long)
