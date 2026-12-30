package com.gomusicdl.android

import com.gomusicdl.android.player.WaveformHistory
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WaveformHistoryTest {
    private val cursor = WaveformHistory.CURSOR
    private fun pcm(frames: Int, left: Int, right: Int = left): ByteBuffer =
        ByteBuffer.allocate(frames * 4 + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            position(4)
            repeat(frames) { putShort(left.toShort()); putShort(right.toShort()) }
            flip()
            position(4)
        }

    @Test fun silenceQuietLoudAndOppositePhaseTrackSignalWithoutChangingSamples() {
        val history = WaveformHistory()
        val input = pcm(320, 26000, -26000)
        val bytes = input.array().clone()
        history.accept(pcm(320, 0), 8000, 0L, 0)
        history.accept(pcm(320, 400), 8000, 40_000L, 0)
        history.accept(input, 8000, 80_000L, 0)
        val data = history.read(86_000L)
        assertEquals(0f, data[cursor - 2], 0f)
        assertTrue(data[cursor - 1] in 0.1f..0.13f)
        assertTrue(data[cursor] > .85f)
        assertEquals(4, input.position())
        assertEquals(1284, input.limit())
        assertEquals(ByteOrder.LITTLE_ENDIAN, input.order())
        assertArrayEquals(bytes, input.array())
    }

    @Test fun binsUseRendererTimeNotNewestBufferedInput() {
        val history = WaveformHistory()
        history.accept(pcm(4410, 0), 44100, 0L, 0)
        history.accept(pcm(4410, 32767), 44100, 100_000L, 0)
        val atStart = history.read(0)
        assertEquals(0f, atStart[cursor], 0f)
        assertTrue(atStart[cursor + 3] > .98f)
        assertEquals(0f, atStart[cursor + 5], 0f)
        val later = history.read(165_000)
        assertTrue(later[cursor] > .98f)
        assertTrue(later[cursor - 2] in 0.7f..0.99f)
        assertTrue(history.read(-1L).all { it == 0f })
    }

    @Test fun streamBoundarySeekAndRingWrapCannotReviveOldBars() {
        val history = WaveformHistory()
        history.accept(pcm(800, 20_000), 8000, 0, 0)
        history.accept(pcm(800, 2400), 8000, 100_000, 100_000)
        assertEquals(0f, history.read(45000)[cursor + 2], 0f)
        val second = history.read(127_000)
        assertEquals(0f, second[cursor - 2], 0f)
        assertTrue(second[cursor] > 0)
        history.clear()
        assertTrue(history.read(127_000).all { it == 0f })
        history.accept(pcm(320, -32768), 8000, 0, 0)
        assertEquals(1f, history.read(0)[cursor], 0f)
        history.accept(pcm(320, 0), 8000, 256 * WaveformHistory.STEP_US, 0)
        assertTrue(history.read(0).all { it == 0f })
    }

    @Test fun splitBuffersMatchWholeBufferWithoutDrift() {
        val combined = WaveformHistory()
        val split = WaveformHistory()
        combined.accept(pcm(14400, 13000), 48000, 0, 0)
        for (i in 0..29) split.accept(pcm(480, 13000), 48000, i * 10_000L, 0)
        assertArrayEquals(combined.read(250_000), split.read(250_000), .0001f)
    }

    @Test fun drawingPaddingCannotImportAudioFromAnotherTrackOrAcrossFlush() {
        val history = WaveformHistory()
        history.accept(pcm(320 * 48, 23000), 8000, 0, 0)
        val start = 48 * WaveformHistory.STEP_US
        history.accept(pcm(320 * 120, 8000), 8000, start, start)
        val time = start + cursor * WaveformHistory.STEP_US
        val padded = history.read(time, 48)
        assertArrayEquals(history.read(time), padded.copyOfRange(48, 168), 0f)
        assertTrue(padded.take(48).all { it == 0f })
        assertTrue(padded.drop(168).all { it == 0f })
        history.clear()
        assertTrue(history.read(time, 48).all { it == 0f })
    }
}
