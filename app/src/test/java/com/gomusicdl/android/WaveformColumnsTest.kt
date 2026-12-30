package com.gomusicdl.android

import com.gomusicdl.android.player.WaveformFrame
import com.gomusicdl.android.player.WaveformHistory
import com.gomusicdl.android.ui.components.WAVE_PADDING
import com.gomusicdl.android.ui.components.waveformColumns as project
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformColumnsTest {
    private val size = WaveformHistory.SIZE
    private val head = WaveformHistory.CURSOR
    private val step = WaveformHistory.STEP_US

    // At the middle of tick 111, the viewport starts at tick 0. Exclude overscan.
    private fun waveformColumns(samples: FloatArray, bars: Int): FloatArray {
        val plot = project(WaveformFrame(samples, head * step + step / 2), bars)
        val first = -plot.offset.roundToInt()
        return plot.levels.copyOfRange(first, first + bars)
    }

    private fun at(time: Long, bars: Int, signal: (Long) -> Float) = project(
        WaveformFrame(FloatArray(size + 2 * WAVE_PADDING) { signal(time / step - head - WAVE_PADDING + it) }, time),
        bars,
    )

    @Test fun alternatingPairsScrollInsteadOfFlashingAllBarsEveryOtherTick() {
        for (tick in 200L..235L) {
            val plot = at(tick * step, 60) { if (it % 4 < 2) 1f else 0f }
            for (i in 4 until plot.played - 1) {
                assertEquals(if (i % 2 == 0) 1f else 0f, plot.levels[i], .00001f)
            }
        }
    }

    @Test fun pulseMovesContinuouslyAtMediaSpeedEvenAcrossTickBoundariesAndLongOffsets() {
        val pulse = 30_000_000L
        for (bars in listOf(28, 45, 59, 60, 99, 100)) {
            fun x(time: Long): Float {
                val plot = at(time, bars) { if (it == pulse) .76f else 0f }
                val i = plot.levels.indices.single { plot.levels[it] > 0f }
                return plot.offset + i + .5f
            }
            val start = (pulse + 6) * step - 1L
            val origin = x(start)
            for (speed in listOf(.5, 1.0, 2.0)) {
                for (n in 0..110) {
                    val elapsed = (n * 16_667 * speed).toLong()
                    assertEquals(origin - elapsed.toFloat() * bars / (size * step), x(start + elapsed), .00002f)
                }
            }
            assertEquals(origin, x(start), 0f)
        }
    }

    @Test fun completedBarsKeepExactHeightWhenNewLoudAudioArrives() {
        for (bars in listOf(28, 45, 59, 60, 99, 100)) {
            fun plot(tick: Long) = at(tick * step + 17000L, bars) {
                if (it >= 210L) 1f else .25f + (it % 7) * .02f
            }
            val a = plot(209L)
            for (ticks in 1L..70L) {
                val b = plot(209L + ticks)
                val shift = (b.offset - a.offset + ticks * bars.toFloat() / size).roundToInt()
                for (i in shift + 4 until a.played - 2) {
                    assertEquals(a.levels[i], b.levels[i - shift], 0f)
                }
            }
        }
    }

    @Test fun noFuturePeaksLeakOrDisappearAtFractionalPlayheadOffsets() {
        for (bars in 28..100) for (phase in listOf(0L, 1000L, 19000L, 35000L, step - 1)) {
            for (pulse in 202L..212L) {
                val plot = at(207 * step + phase, bars) { if (it == pulse) .81f else 0f }
                val index = plot.levels.indices.single { plot.levels[it] > 0f }
                assertEquals(pulse <= 207L, index < plot.played)
            }
        }
    }

    @Test fun silenceIsFlatAndSustainedLevelsDoNotPump() {
        for (level in listOf(0f, .025f, .35f, .62f, 1f)) {
            val samples = FloatArray(size) { level }
            for (bars in listOf(28, 59, 100, size)) {
                assertArrayEquals(FloatArray(bars) { level }, waveformColumns(samples, bars), .00001f)
            }
        }
    }

    @Test fun fullHistoryIncreasesSmallDifferencesWithoutChangingSource() {
        val levels = FloatArray(size) { if (it % 8 < 4) .54f else .62f }
        val original = levels.copyOf()
        val columns = waveformColumns(levels, 60)
        assertTrue(columns.max() - columns.min() > .23f)
        assertTrue(columns.all { it in .1f.. .95f })
        assertArrayEquals(original, levels, 0f)
    }

    @Test fun missingHistoryAndQuietPassagesStayQuiet() {
        val levels = FloatArray(size) { if (it in head-3..head) .52f else 0f }
        val columns = waveformColumns(levels, size)
        assertArrayEquals(levels, columns, .00001f)
        val noise = FloatArray(size) { if (it % 2 == 0) .02f else .024f }
        assertTrue(waveformColumns(noise, size).all { abs(it - .022f) < .003f })
    }

    @Test fun everyShortPulseSurvivesReductionOnItsSideOfTheCursor() {
        for (bars in listOf(28, 45, 60, 99, 100, size)) {
            val split = ((head + .5f) * bars / size).roundToInt()
            for (index in 0 until size) {
                val levels = FloatArray(size).also { it[index] = .9f }
                val columns = waveformColumns(levels, bars)
                assertEquals(1, columns.count { it > 0f })
                assertEquals(index <= head, columns.indexOfFirst { it > 0f } < split)
            }
        }
    }

    @Test fun futureAudioCannotChangePlayedColumnsAtAnyScreenWidth() {
        val samples = FloatArray(size) { if (it > head) 0f else (it % 13) / 12f }
        val next = samples.copyOf().apply { fill(1f, head + 1) }
        for (bars in 28..100) {
            val split = ((head + .5f) * bars / size).roundToInt()
            val old = waveformColumns(samples, bars)
            val new = waveformColumns(next, bars)
            assertArrayEquals(old.copyOf(split), new.copyOf(split), 0f)
            assertTrue(new.all { it in 0f..1f })
            assertTrue(old.drop(split).all { it == 0f })
            assertTrue(new.drop(split).all { it > .999f })
        }
    }
}
