package com.gomusicdl.android

import com.gomusicdl.android.data.DownloadManager
import com.gomusicdl.android.data.pcmDurationMs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavDurationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fixture(seconds: Int, rate: Int = 8000, wrongRate: Boolean = false) =
        tmp.newFile().apply {
            val size = seconds * rate * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(1).putInt(rate).putInt(if (wrongRate) 1 else rate * 2)
                .putShort(2).putShort(16).put("data".toByteArray()).putInt(size).array()
            RandomAccessFile(this, "rw").use { file -> file.write(header); file.setLength(size + 44L) }
        }

    @Test fun smallMonoSpeechHasACompleteTimeline() {
        val file = fixture(90)
        assertEquals(90000L, pcmDurationMs(file))
        assertFalse(DownloadManager.isSuspiciouslySmallFile(file.length(), "WAV", 90, false, file))
    }

    @Test fun partialOrContradictoryWavIsRejectedEvenWhenItIsLarge() {
        val partial = fixture(90, 44100)
        RandomAccessFile(partial, "rw").use { it.setLength(partial.length() - 4) }
        for (f in listOf(partial, fixture(90, 44100, true), fixture(30, 48000))) {
            assertTrue(DownloadManager.isSuspiciouslySmallFile(f.length(), "wav", 90, false, f))
        }
    }

    @Test fun unknownFormatRetainsExistingConservativeThreshold() {
        val unknown = tmp.newFile()
        RandomAccessFile(unknown, "rw").use { it.setLength(160000L) }
        assertNull(pcmDurationMs(unknown))
        assertTrue(DownloadManager.isSuspiciouslySmallFile(unknown.length(), "wav", 90, false, unknown))
    }
}
