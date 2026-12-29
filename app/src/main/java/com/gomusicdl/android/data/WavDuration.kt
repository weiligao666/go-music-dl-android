package com.gomusicdl.android.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Uncompressed PCM can be smaller than the generic lossless estimate, especially mono speech.
 * Only trust a consistent RIFF container, sample format, frame count and byte rate.
 * null retains the existing heuristic for other codecs. Zero flags a malformed PCM file.
 */
internal fun pcmDurationMs(file: File): Long? {
    try {
        RandomAccessFile(file, "r").use { input ->
            fun u32(): Long = Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
            fun u16(): Int = java.lang.Short.reverseBytes(input.readShort()).toInt() and 0xffff
            val end = input.length()
            if (end < 12 || input.readInt() != 0x52494646) return null // RIFF
            val declared = u32() + 8
            if (input.readInt() != 0x57415645) return null // WAVE
            if (declared != end) return 0
            var byteRate = 0L
            var frameBytes = 0
            repeat(64) {
                if (input.filePointer + 8 > end) return 0
                val chunk = input.readInt()
                val size = u32()
                val next = input.filePointer + size + (size and 1)
                if (next > end) return 0
                when (chunk) {
                    0x666d7420 -> { // fmt
                        if (size < 16 || byteRate != 0L) return 0
                        if (u16() != 1) return null
                        val channels = u16()
                        val rate = u32()
                        byteRate = u32()
                        frameBytes = u16()
                        val bits = u16()
                        if (channels !in 1..32 || rate !in 1000L..768000L || bits !in setOf(8, 16, 24, 32)) return 0
                        if (frameBytes != channels * (bits / 8) || rate * frameBytes != byteRate) return 0
                    }
                    0x64617461 -> { // data
                        if (byteRate == 0L || size % frameBytes != 0L) return 0
                        return size * 1000L / byteRate
                    }
                }
                input.seek(next)
            }
            return null
        }
    } catch (_: IOException) {
        return null
    }
}
