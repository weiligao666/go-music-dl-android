package com.gomusicdl.android

import com.gomusicdl.android.player.WaveformHistory
import com.gomusicdl.android.ui.components.waveformColumns
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformColumnsTest {
    private val size = WaveformHistory.SIZE
    private val head = WaveformHistory.CURSOR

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
