package com.gomusicdl.android.data

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale

data class AudioTagMetadata(
    val title: String,
    val artist: String = "",
    val album: String = "",
    val lyrics: String = "",
    val coverBytes: ByteArray? = null,
    val coverMime: String = "image/jpeg",
)

/**
 * Pure-Kotlin streaming audio metadata embedder supporting:
 * - MP3: ID3v2.3 (TIT2, TPE1, TALB, USLT, APIC front cover)
 * - FLAC: VORBIS_COMMENT (TITLE, ARTIST, ALBUM, LYRICS) + METADATA_BLOCK_PICTURE
 * - M4A / MP4: moov -> udta -> meta -> ilst (©nam, ©ART, ©alb, ©lyr, covr) with stco/co64 adjustment
 *
 * Audio payloads are always stream-copied in fixed 64 KB chunks to avoid OOM on Hi-Res/Master files.
 */
object AudioMetadataTagger {

    private const val COPY_BUF_SIZE = 64 * 1024
    private const val MAX_FLAC_BLOCK_SIZE = 0x00FFFFFF // 16,777,215 bytes (24-bit)
    private const val MAX_MOOV_SIZE = 16 * 1024 * 1024L

    fun detectImageMime(bytes: ByteArray?): String {
        if (bytes == null || bytes.size < 4) return "image/jpeg"
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) return "image/png"
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "image/jpeg"
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
        ) return "image/webp"
        return "image/jpeg"
    }

    /**
     * Embeds metadata from [inputFile] into [outputFile].
     * Returns true if metadata was successfully written; false if unsupported format or fallback copy occurred.
     */
    fun embedMetadata(
        inputFile: File,
        outputFile: File,
        ext: String,
        meta: AudioTagMetadata,
    ): Boolean {
        if (!inputFile.exists() || inputFile.length() == 0L) return false
        val normalized = ext.trim().lowercase()
        val ok = runCatching {
            when (normalized) {
                "mp3" -> tagMp3(inputFile, outputFile, meta)
                "flac" -> tagFlac(inputFile, outputFile, meta)
                "m4a", "mp4" -> tagM4a(inputFile, outputFile, meta)
                else -> false
            }
        }.getOrDefault(false)

        if (!ok) {
            outputFile.delete()
            streamCopy(inputFile, outputFile)
        }
        return ok
    }

    // ==================== MP3 (ID3v2.3) ====================

    private fun tagMp3(inputFile: File, outputFile: File, meta: AudioTagMetadata): Boolean {
        val frames = ByteArrayOutputStream()
        if (meta.title.isNotBlank()) writeId3TextFrame(frames, "TIT2", meta.title)
        if (meta.artist.isNotBlank()) writeId3TextFrame(frames, "TPE1", meta.artist)
        if (meta.album.isNotBlank()) writeId3TextFrame(frames, "TALB", meta.album)
        if (meta.lyrics.isNotBlank()) writeId3UsltFrame(frames, meta.lyrics)
        val cover = meta.coverBytes
        if (cover != null && cover.isNotEmpty() && cover.size <= 8 * 1024 * 1024) {
            writeId3ApicFrame(frames, cover, meta.coverMime.ifBlank { detectImageMime(cover) })
        }
        val frameBytes = frames.toByteArray()
        if (frameBytes.isEmpty()) return false

        val audioStartOffset = detectExistingId3v2Size(inputFile)

        FileOutputStream(outputFile).use { out ->
            // ID3v2.3 header: "ID3" + version 3.0 + flags 0 + syncsafe size
            out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
            out.write(encodeSyncSafe(frameBytes.size))
            out.write(frameBytes)

            FileInputStream(inputFile).use { inp ->
                skipExact(inp, audioStartOffset)
                val buf = ByteArray(COPY_BUF_SIZE)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        }
        return true
    }

    private fun detectExistingId3v2Size(file: File): Long {
        if (file.length() < 10) return 0L
        FileInputStream(file).use { inp ->
            val hdr = ByteArray(10)
            if (inp.read(hdr) < 10) return 0L
            if (hdr[0] != 'I'.code.toByte() || hdr[1] != 'D'.code.toByte() || hdr[2] != '3'.code.toByte()) {
                return 0L
            }
            val flags = hdr[5].toInt() and 0xFF
            val size = decodeSyncSafe(hdr, 6).toLong()
            val footer = if ((flags and 0x10) != 0) 10L else 0L
            val total = 10L + size + footer
            return if (total in 10L until file.length()) total else 0L
        }
    }

    private fun writeId3TextFrame(out: ByteArrayOutputStream, frameId: String, text: String) {
        val textBytes = text.toByteArray(Charsets.UTF_16LE)
        val payloadSize = 1 + 2 + textBytes.size
        out.write(frameId.toByteArray(Charsets.US_ASCII))
        out.write(u32BE(payloadSize))
        out.write(0) // flags byte 1
        out.write(0) // flags byte 2
        out.write(1) // encoding: UTF-16 with BOM
        out.write(0xFF)
        out.write(0xFE)
        out.write(textBytes)
    }

    private fun writeId3UsltFrame(out: ByteArrayOutputStream, lyrics: String) {
        val textBytes = lyrics.toByteArray(Charsets.UTF_16LE)
        // encoding(1) + lang("eng"=3) + desc BOM+NUL(4) + lyrics BOM(2) + lyricsBytes
        val payloadSize = 1 + 3 + 4 + 2 + textBytes.size
        out.write("USLT".toByteArray(Charsets.US_ASCII))
        out.write(u32BE(payloadSize))
        out.write(0)
        out.write(0)
        out.write(1) // UTF-16 with BOM
        out.write("eng".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)) // empty descriptor
        out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) // lyrics BOM
        out.write(textBytes)
    }

    private fun writeId3ApicFrame(out: ByteArrayOutputStream, imageBytes: ByteArray, mime: String) {
        val mimeBytes = mime.toByteArray(Charsets.ISO_8859_1)
        // encoding(1) + mime + NUL(1) + picType(1: front cover=3) + empty desc NUL(1) + imageBytes
        val payloadSize = 1 + mimeBytes.size + 1 + 1 + 1 + imageBytes.size
        out.write("APIC".toByteArray(Charsets.US_ASCII))
        out.write(u32BE(payloadSize))
        out.write(0)
        out.write(0)
        out.write(0) // ISO-8859-1
        out.write(mimeBytes)
        out.write(0) // MIME terminator
        out.write(3) // Front Cover
        out.write(0) // Empty description terminator
        out.write(imageBytes)
    }

    private fun encodeSyncSafe(v: Int): ByteArray = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(),
        ((v ushr 14) and 0x7F).toByte(),
        ((v ushr 7) and 0x7F).toByte(),
        (v and 0x7F).toByte(),
    )

    private fun decodeSyncSafe(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0x7F) shl 21) or
            ((buf[off + 1].toInt() and 0x7F) shl 14) or
            ((buf[off + 2].toInt() and 0x7F) shl 7) or
            (buf[off + 3].toInt() and 0x7F)

    // ==================== FLAC (Vorbis Comment + Picture) ====================

    private data class FlacMetaBlock(val type: Int, val data: ByteArray)

    private fun tagFlac(inputFile: File, outputFile: File, meta: AudioTagMetadata): Boolean {
        val keptBlocks = mutableListOf<FlacMetaBlock>()
        var audioStartOffset = -1L

        RandomAccessFile(inputFile, "r").use { raf ->
            if (raf.length() < 42) return false
            val magic = ByteArray(4)
            raf.readFully(magic)
            if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
                magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
            ) {
                return false
            }

            val hasNewCover = meta.coverBytes != null && meta.coverBytes.isNotEmpty()
            var isLast = false
            while (!isLast) {
                val hdr = ByteArray(4)
                if (raf.read(hdr) < 4) return false
                val b0 = hdr[0].toInt() and 0xFF
                isLast = (b0 and 0x80) != 0
                val blockType = b0 and 0x7F
                val blockLen = ((hdr[1].toInt() and 0xFF) shl 16) or
                    ((hdr[2].toInt() and 0xFF) shl 8) or
                    (hdr[3].toInt() and 0xFF)
                if (blockType == 127 || raf.filePointer + blockLen > raf.length()) return false

                val dropBlock = blockType == 4 || // always rebuild VORBIS_COMMENT
                    blockType == 1 || // drop old PADDING
                    (blockType == 6 && hasNewCover) // replace PICTURE only when we have cover

                if (dropBlock) {
                    raf.seek(raf.filePointer + blockLen)
                } else {
                    val data = ByteArray(blockLen)
                    raf.readFully(data)
                    keptBlocks.add(FlacMetaBlock(blockType, data))
                }
            }
            audioStartOffset = raf.filePointer
        }

        if (audioStartOffset <= 4L || keptBlocks.none { it.type == 0 }) return false

        // Append our VORBIS_COMMENT block
        val vorbisBytes = buildVorbisCommentBlock(meta)
        if (vorbisBytes.size <= MAX_FLAC_BLOCK_SIZE) {
            keptBlocks.add(FlacMetaBlock(4, vorbisBytes))
        }

        // Append our PICTURE block if cover fits within 24-bit block limit
        val cover = meta.coverBytes
        if (cover != null && cover.isNotEmpty()) {
            val picBytes = buildFlacPictureBlock(cover, meta.coverMime.ifBlank { detectImageMime(cover) })
            if (picBytes.size <= MAX_FLAC_BLOCK_SIZE) {
                keptBlocks.add(FlacMetaBlock(6, picBytes))
            }
        }

        // Ensure STREAMINFO (type 0) stays strictly first
        val streamInfoIdx = keptBlocks.indexOfFirst { it.type == 0 }
        if (streamInfoIdx > 0) {
            val si = keptBlocks.removeAt(streamInfoIdx)
            keptBlocks.add(0, si)
        }

        FileOutputStream(outputFile).use { out ->
            out.write("fLaC".toByteArray(Charsets.US_ASCII))
            keptBlocks.forEachIndexed { idx, block ->
                val lastFlag = if (idx == keptBlocks.lastIndex) 0x80 else 0x00
                val len = block.data.size
                out.write((lastFlag or (block.type and 0x7F)))
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
                out.write(block.data)
            }
            FileInputStream(inputFile).use { inp ->
                skipExact(inp, audioStartOffset)
                val buf = ByteArray(COPY_BUF_SIZE)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        }
        return true
    }

    private fun buildVorbisCommentBlock(meta: AudioTagMetadata): ByteArray {
        val comments = mutableListOf<String>()
        if (meta.title.isNotBlank()) comments.add("TITLE=${meta.title}")
        if (meta.artist.isNotBlank()) comments.add("ARTIST=${meta.artist}")
        if (meta.album.isNotBlank()) comments.add("ALBUM=${meta.album}")
        if (meta.lyrics.isNotBlank()) comments.add("LYRICS=${meta.lyrics}")

        val out = ByteArrayOutputStream()
        val vendor = "GoMusicDL Android".toByteArray(Charsets.UTF_8)
        out.write(u32LE(vendor.size))
        out.write(vendor)
        out.write(u32LE(comments.size))
        for (c in comments) {
            val b = c.toByteArray(Charsets.UTF_8)
            out.write(u32LE(b.size))
            out.write(b)
        }
        return out.toByteArray()
    }

    private fun buildFlacPictureBlock(imageBytes: ByteArray, mime: String): ByteArray {
        val mimeBytes = mime.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(32 + mimeBytes.size + imageBytes.size)
        out.write(u32BE(3)) // Picture type 3 = Front Cover
        out.write(u32BE(mimeBytes.size))
        out.write(mimeBytes)
        out.write(u32BE(0)) // Description length = 0
        out.write(u32BE(0)) // Width (0 = unspecified)
        out.write(u32BE(0)) // Height (0 = unspecified)
        out.write(u32BE(0)) // Color depth
        out.write(u32BE(0)) // Indexed colors
        out.write(u32BE(imageBytes.size))
        out.write(imageBytes)
        return out.toByteArray()
    }

    // ==================== M4A / MP4 (iTunes ilst atoms) ====================

    private data class TopMp4Box(val type: String, val offset: Long, val headerSize: Int, val size: Long)

    private fun tagM4a(inputFile: File, outputFile: File, meta: AudioTagMetadata): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 16L) return false

        val topBoxes = mutableListOf<TopMp4Box>()
        RandomAccessFile(inputFile, "r").use { raf ->
            var ptr = 0L
            while (ptr + 8L <= fileLen) {
                raf.seek(ptr)
                val hdr = ByteArray(8)
                raf.readFully(hdr)
                var sz = readU32BE(hdr, 0)
                val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
                var hdrSize = 8
                if (sz == 1L && ptr + 16L <= fileLen) {
                    val extSz = ByteArray(8)
                    raf.readFully(extSz)
                    sz = ByteBuffer.wrap(extSz).order(ByteOrder.BIG_ENDIAN).long
                    hdrSize = 16
                } else if (sz == 0L) {
                    sz = fileLen - ptr
                }
                if (sz < hdrSize || ptr + sz > fileLen) return false
                topBoxes.add(TopMp4Box(type, ptr, hdrSize, sz))
                ptr += sz
            }
        }

        if (topBoxes.none { it.type == "ftyp" }) return false
        // Skip fragmented MP4 (moof/traf) to guarantee playback safety
        if (topBoxes.any { it.type == "moof" }) return false

        val moov = topBoxes.firstOrNull { it.type == "moov" } ?: return false
        val mdat = topBoxes.firstOrNull { it.type == "mdat" } ?: return false
        if (moov.size > MAX_MOOV_SIZE || moov.size < 8L) return false

        val oldMoovBytes = ByteArray(moov.size.toInt())
        RandomAccessFile(inputFile, "r").use { raf ->
            raf.seek(moov.offset)
            raf.readFully(oldMoovBytes)
        }

        val newUdta = buildMp4UdtaBox(meta)
        val newMoov = rebuildMoovWithUdta(oldMoovBytes, moov.headerSize, newUdta) ?: return false
        val delta = newMoov.size.toLong() - moov.size

        // If moov precedes mdat, shift stco/co64 chunk offsets that point at/after mdat
        if (moov.offset < mdat.offset && delta != 0L) {
            if (!patchChunkOffsetsInMoov(newMoov, 8, newMoov.size, mdat.offset, delta)) {
                return false
            }
        }

        FileOutputStream(outputFile).use { out ->
            RandomAccessFile(inputFile, "r").use { raf ->
                val buf = ByteArray(COPY_BUF_SIZE)
                for (box in topBoxes) {
                    if (box.type == "moov" && box.offset == moov.offset) {
                        out.write(newMoov)
                    } else {
                        raf.seek(box.offset)
                        var remaining = box.size
                        while (remaining > 0L) {
                            val toRead = minOf(remaining, buf.size.toLong()).toInt()
                            val n = raf.read(buf, 0, toRead)
                            if (n <= 0) return false
                            out.write(buf, 0, n)
                            remaining -= n
                        }
                    }
                }
            }
        }
        return true
    }

    private fun buildMp4UdtaBox(meta: AudioTagMetadata): ByteArray {
        val ilstBody = ByteArrayOutputStream()
        if (meta.title.isNotBlank()) ilstBody.write(mp4ItunesTextItem(byteArrayOf(0xA9.toByte(), 'n'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte()), meta.title))
        if (meta.artist.isNotBlank()) ilstBody.write(mp4ItunesTextItem(byteArrayOf(0xA9.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 'T'.code.toByte()), meta.artist))
        if (meta.album.isNotBlank()) ilstBody.write(mp4ItunesTextItem(byteArrayOf(0xA9.toByte(), 'a'.code.toByte(), 'l'.code.toByte(), 'b'.code.toByte()), meta.album))
        if (meta.lyrics.isNotBlank()) ilstBody.write(mp4ItunesTextItem(byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte()), meta.lyrics))
        val cover = meta.coverBytes
        if (cover != null && cover.isNotEmpty() && cover.size <= 8 * 1024 * 1024) {
            val mime = meta.coverMime.ifBlank { detectImageMime(cover) }
            val typeFlag = if (mime.contains("png", ignoreCase = true)) 14 else 13
            val dataPayload = ByteArrayOutputStream(8 + cover.size).apply {
                write(u32BE(typeFlag))
                write(u32BE(0)) // locale
                write(cover)
            }.toByteArray()
            val dataBox = wrapMp4Box("data".toByteArray(Charsets.US_ASCII), dataPayload)
            ilstBody.write(wrapMp4Box("covr".toByteArray(Charsets.US_ASCII), dataBox))
        }

        val ilstBox = wrapMp4Box("ilst".toByteArray(Charsets.US_ASCII), ilstBody.toByteArray())

        // Standard MP4 hdlr box for Apple/iTunes metadata ("mdir" + "appl")
        val hdlrPayload = ByteArrayOutputStream(25).apply {
            write(u32BE(0)) // version + flags
            write(u32BE(0)) // pre_defined
            write("mdir".toByteArray(Charsets.US_ASCII))
            write("appl".toByteArray(Charsets.US_ASCII))
            write(u32BE(0))
            write(u32BE(0))
            write(0) // empty name NUL
        }.toByteArray()
        val hdlrBox = wrapMp4Box("hdlr".toByteArray(Charsets.US_ASCII), hdlrPayload)

        // meta is a FullBox (4-byte version/flags = 0)
        val metaPayload = ByteArrayOutputStream(4 + hdlrBox.size + ilstBox.size).apply {
            write(u32BE(0))
            write(hdlrBox)
            write(ilstBox)
        }.toByteArray()
        val metaBox = wrapMp4Box("meta".toByteArray(Charsets.US_ASCII), metaPayload)
        return wrapMp4Box("udta".toByteArray(Charsets.US_ASCII), metaBox)
    }

    private fun mp4ItunesTextItem(atomType: ByteArray, text: String): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val dataPayload = ByteArrayOutputStream(8 + utf8.size).apply {
            write(u32BE(1)) // UTF-8 text indicator
            write(u32BE(0)) // locale
            write(utf8)
        }.toByteArray()
        val dataBox = wrapMp4Box("data".toByteArray(Charsets.US_ASCII), dataPayload)
        return wrapMp4Box(atomType, dataBox)
    }

    private fun wrapMp4Box(type4: ByteArray, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        System.arraycopy(u32BE(total), 0, out, 0, 4)
        System.arraycopy(type4, 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun rebuildMoovWithUdta(oldMoov: ByteArray, headerSize: Int, newUdta: ByteArray): ByteArray? {
        val body = ByteArrayOutputStream(oldMoov.size + newUdta.size)
        var ptr = headerSize
        while (ptr + 8 <= oldMoov.size) {
            var sz = readU32BE(oldMoov, ptr)
            val type = String(oldMoov, ptr + 4, 4, Charsets.ISO_8859_1)
            var hdr = 8
            if (sz == 1L && ptr + 16 <= oldMoov.size) {
                sz = ByteBuffer.wrap(oldMoov, ptr + 8, 8).order(ByteOrder.BIG_ENDIAN).long
                hdr = 16
            } else if (sz == 0L) {
                sz = (oldMoov.size - ptr).toLong()
            }
            if (sz < hdr || ptr + sz > oldMoov.size) return null
            if (type != "udta") {
                body.write(oldMoov, ptr, sz.toInt())
            }
            ptr += sz.toInt()
        }
        body.write(newUdta)
        return wrapMp4Box("moov".toByteArray(Charsets.US_ASCII), body.toByteArray())
    }

    private fun patchChunkOffsetsInMoov(
        moov: ByteArray,
        start: Int,
        end: Int,
        minOffsetToShift: Long,
        delta: Long,
    ): Boolean {
        var ptr = start
        while (ptr + 8 <= end) {
            var sz = readU32BE(moov, ptr)
            val type = String(moov, ptr + 4, 4, Charsets.ISO_8859_1)
            var hdr = 8
            if (sz == 1L && ptr + 16 <= end) {
                sz = ByteBuffer.wrap(moov, ptr + 8, 8).order(ByteOrder.BIG_ENDIAN).long
                hdr = 16
            } else if (sz == 0L) {
                sz = (end - ptr).toLong()
            }
            if (sz < hdr || ptr + sz > end) return false
            val boxStart = ptr + hdr
            val boxEnd = ptr + sz.toInt()

            when (type) {
                "trak", "mdia", "minf", "stbl" -> {
                    if (!patchChunkOffsetsInMoov(moov, boxStart, boxEnd, minOffsetToShift, delta)) {
                        return false
                    }
                }
                "stco" -> {
                    if (boxStart + 8 > boxEnd) return false
                    val count = readU32BE(moov, boxStart + 4).toInt()
                    var entryPtr = boxStart + 8
                    for (i in 0 until count) {
                        if (entryPtr + 4 > boxEnd) return false
                        val oldOff = readU32BE(moov, entryPtr)
                        if (oldOff >= minOffsetToShift) {
                            val newOff = oldOff + delta
                            if (newOff < 0 || newOff > 0xFFFFFFFFL) return false
                            writeU32BE(moov, entryPtr, newOff)
                        }
                        entryPtr += 4
                    }
                }
                "co64" -> {
                    if (boxStart + 8 > boxEnd) return false
                    val count = readU32BE(moov, boxStart + 4).toInt()
                    var entryPtr = boxStart + 8
                    for (i in 0 until count) {
                        if (entryPtr + 8 > boxEnd) return false
                        val bb = ByteBuffer.wrap(moov, entryPtr, 8).order(ByteOrder.BIG_ENDIAN)
                        val oldOff = bb.long
                        if (oldOff >= minOffsetToShift) {
                            val newOff = oldOff + delta
                            if (newOff < 0) return false
                            ByteBuffer.wrap(moov, entryPtr, 8).order(ByteOrder.BIG_ENDIAN).putLong(newOff)
                        }
                        entryPtr += 8
                    }
                }
            }
            ptr = boxEnd
        }
        return true
    }

    // ==================== Byte & Stream Helpers ====================

    private fun u32BE(v: Int): ByteArray = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte(),
    )

    private fun u32LE(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 24) and 0xFF).toByte(),
    )

    private fun readU32BE(buf: ByteArray, off: Int): Long =
        ((buf[off].toLong() and 0xFF) shl 24) or
            ((buf[off + 1].toLong() and 0xFF) shl 16) or
            ((buf[off + 2].toLong() and 0xFF) shl 8) or
            (buf[off + 3].toLong() and 0xFF)

    private fun writeU32BE(buf: ByteArray, off: Int, value: Long) {
        buf[off] = ((value ushr 24) and 0xFF).toByte()
        buf[off + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[off + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 3] = (value and 0xFF).toByte()
    }

    private fun skipExact(inp: FileInputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = inp.skip(remaining)
            if (skipped <= 0L) {
                if (inp.read() == -1) break
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    fun streamCopy(src: File, dst: File) {
        FileInputStream(src).use { inp ->
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(COPY_BUF_SIZE)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        }
    }

    // ==================== Embedded Lyrics Reader (MP3 / FLAC / M4A) ====================

    private const val MAX_LYRIC_FRAME_BYTES = 512 * 1024

    /**
     * Extracts embedded lyrics from a local [File] (MP3 ID3v2 USLT/TXXX, FLAC VORBIS_COMMENT,
     * or M4A/MP4 ©lyr atom) without loading large cover art or audio payloads into memory.
     */
    fun extractEmbeddedLyrics(file: File, extHint: String = ""): String? {
        if (!file.exists() || file.length() < 16L) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                extractEmbeddedLyricsFromChannel(fis.channel, extHint.ifBlank { file.extension })
            }
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Extracts embedded lyrics from either a `file://` or `content://` URI via [FileChannel] seeking.
     */
    fun extractEmbeddedLyrics(context: Context, uriStr: String, extHint: String = ""): String? {
        if (uriStr.isBlank()) return null
        return runCatching {
            val uri = Uri.parse(uriStr)
            when (uri.scheme?.lowercase(Locale.ROOT)) {
                "file" -> {
                    val f = File(uri.path ?: return@runCatching null)
                    extractEmbeddedLyrics(f, extHint)
                }
                "content" -> {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { fis ->
                            extractEmbeddedLyricsFromChannel(fis.channel, extHint)
                        }
                    }
                }
                else -> null
            }
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractEmbeddedLyricsFromChannel(channel: FileChannel, extHint: String): String? {
        val fileLen = channel.size()
        if (fileLen < 16L) return null
        val head = readAt(channel, 0L, 12) ?: return null
        val magic4 = String(head, 0, 4, Charsets.ISO_8859_1)
        val boxType4 = String(head, 4, 4, Charsets.ISO_8859_1)
        val normExt = extHint.trim().lowercase(Locale.ROOT)

        return when {
            magic4.startsWith("ID3") -> readMp3Lyrics(channel, fileLen)
            magic4 == "fLaC" -> readFlacLyrics(channel, fileLen)
            boxType4 == "ftyp" || normExt == "m4a" || normExt == "mp4" -> readM4aLyrics(channel, fileLen)
            normExt == "flac" -> readFlacLyrics(channel, fileLen)
            normExt == "mp3" -> readMp3Lyrics(channel, fileLen)
            else -> null
        }
    }

    private fun readAt(channel: FileChannel, offset: Long, len: Int): ByteArray? {
        if (offset < 0L || len <= 0 || offset + len > channel.size()) return null
        val buf = ByteBuffer.allocate(len)
        var pos = offset
        while (buf.hasRemaining()) {
            val n = channel.read(buf, pos)
            if (n <= 0) return null
            pos += n
        }
        return buf.array()
    }

    private fun readMp3Lyrics(channel: FileChannel, fileLen: Long): String? {
        val hdr = readAt(channel, 0L, 10) ?: return null
        if (hdr[0] != 'I'.code.toByte() || hdr[1] != 'D'.code.toByte() || hdr[2] != '3'.code.toByte()) return null
        val versionMajor = hdr[3].toInt() and 0xFF
        val flags = hdr[5].toInt() and 0xFF
        val tagSize = decodeSyncSafe(hdr, 6).toLong()
        val tagEnd = minOf(10L + tagSize, fileLen)
        var pos = 10L

        // Skip optional ID3v2.3 / v2.4 extended header
        if ((flags and 0x40) != 0 && pos + 4L <= tagEnd) {
            val extHdr = readAt(channel, pos, 4) ?: return null
            val extSize = if (versionMajor == 4) decodeSyncSafe(extHdr, 0).toLong() else readU32BE(extHdr, 0)
            pos += if (versionMajor == 4) extSize else (4L + extSize)
        }

        var txxxFallback: String? = null
        while (pos < tagEnd) {
            if (versionMajor == 2) {
                if (pos + 6L > tagEnd) break
                val fh = readAt(channel, pos, 6) ?: break
                if (fh[0] == 0.toByte()) break
                val frameId = String(fh, 0, 3, Charsets.ISO_8859_1)
                val frameSize = ((fh[3].toInt() and 0xFF) shl 16) or
                    ((fh[4].toInt() and 0xFF) shl 8) or
                    (fh[5].toInt() and 0xFF)
                pos += 6L
                if (frameSize <= 0 || pos + frameSize > tagEnd) break
                if (frameId == "ULT" && frameSize <= MAX_LYRIC_FRAME_BYTES) {
                    val payload = readAt(channel, pos, frameSize) ?: break
                    decodeUsltPayload(payload)?.let { return it }
                }
                pos += frameSize
            } else {
                if (pos + 10L > tagEnd) break
                val fh = readAt(channel, pos, 10) ?: break
                if (fh[0] == 0.toByte()) break
                val frameId = String(fh, 0, 4, Charsets.ISO_8859_1)
                val frameSize = if (versionMajor == 4) decodeSyncSafe(fh, 4) else readU32BE(fh, 4).toInt()
                pos += 10L
                if (frameSize <= 0 || pos + frameSize > tagEnd) break
                if (frameId == "USLT" && frameSize <= MAX_LYRIC_FRAME_BYTES) {
                    val payload = readAt(channel, pos, frameSize) ?: break
                    decodeUsltPayload(payload)?.let { return it }
                } else if (frameId == "TXXX" && txxxFallback == null && frameSize <= MAX_LYRIC_FRAME_BYTES) {
                    val payload = readAt(channel, pos, frameSize) ?: break
                    decodeTxxxLyricsPayload(payload)?.let { txxxFallback = it }
                }
                pos += frameSize
            }
        }
        return txxxFallback
    }

    private fun decodeUsltPayload(payload: ByteArray): String? {
        if (payload.size < 5) return null
        val encoding = payload[0].toInt() and 0xFF
        // Skip encoding (1 byte) + language (3 bytes)
        val descStart = 4
        val textStart = findNullTerminatorEnd(payload, descStart, isUtf16 = (encoding == 1 || encoding == 2))
        if (textStart >= payload.size) return null
        return decodeId3Text(payload, textStart, payload.size - textStart, encoding)
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun decodeTxxxLyricsPayload(payload: ByteArray): String? {
        if (payload.size < 3) return null
        val encoding = payload[0].toInt() and 0xFF
        val isUtf16 = (encoding == 1 || encoding == 2)
        val valueStart = findNullTerminatorEnd(payload, 1, isUtf16)
        val nullWidth = if (isUtf16) 2 else 1
        val descLen = (valueStart - nullWidth - 1).coerceAtLeast(0)
        val desc = decodeId3Text(payload, 1, descLen, encoding).trim().uppercase(Locale.ROOT)
        if (desc !in setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRIC")) return null
        if (valueStart >= payload.size) return null
        return decodeId3Text(payload, valueStart, payload.size - valueStart, encoding)
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun findNullTerminatorEnd(buf: ByteArray, start: Int, isUtf16: Boolean): Int {
        var i = start
        if (isUtf16) {
            while (i + 1 < buf.size) {
                if (buf[i] == 0.toByte() && buf[i + 1] == 0.toByte()) return i + 2
                i += 2
            }
        } else {
            while (i < buf.size) {
                if (buf[i] == 0.toByte()) return i + 1
                i++
            }
        }
        return buf.size
    }

    private fun decodeId3Text(buf: ByteArray, offset: Int, len: Int, encoding: Int): String {
        if (len <= 0 || offset < 0 || offset + len > buf.size) return ""
        val raw = when (encoding) {
            0 -> String(buf, offset, len, Charsets.ISO_8859_1)
            1 -> {
                when {
                    len >= 2 && buf[offset] == 0xFF.toByte() && buf[offset + 1] == 0xFE.toByte() ->
                        String(buf, offset + 2, len - 2, Charsets.UTF_16LE)
                    len >= 2 && buf[offset] == 0xFE.toByte() && buf[offset + 1] == 0xFF.toByte() ->
                        String(buf, offset + 2, len - 2, Charsets.UTF_16BE)
                    else -> String(buf, offset, len, Charsets.UTF_16)
                }
            }
            2 -> String(buf, offset, len, Charsets.UTF_16BE)
            3 -> String(buf, offset, len, Charsets.UTF_8)
            else -> String(buf, offset, len, Charsets.UTF_8)
        }
        return raw.trimEnd('\u0000')
    }

    private fun readFlacLyrics(channel: FileChannel, fileLen: Long): String? {
        val magic = readAt(channel, 0L, 4) ?: return null
        if (String(magic, Charsets.ISO_8859_1) != "fLaC") return null
        var pos = 4L
        var isLast = false
        while (!isLast && pos + 4L <= fileLen) {
            val hdr = readAt(channel, pos, 4) ?: break
            pos += 4L
            val b0 = hdr[0].toInt() and 0xFF
            isLast = (b0 and 0x80) != 0
            val blockType = b0 and 0x7F
            val blockLen = ((hdr[1].toInt() and 0xFF) shl 16) or
                ((hdr[2].toInt() and 0xFF) shl 8) or
                (hdr[3].toInt() and 0xFF)
            if (blockType == 127 || pos + blockLen > fileLen) break
            if (blockType == 4 && blockLen <= MAX_LYRIC_FRAME_BYTES * 2) {
                val data = readAt(channel, pos, blockLen) ?: break
                parseVorbisCommentLyrics(data)?.let { return it }
            }
            pos += blockLen
        }
        return null
    }

    private fun parseVorbisCommentLyrics(data: ByteArray): String? {
        if (data.size < 8) return null
        val vendorLen = readU32LE(data, 0)
        var ptr = 4 + vendorLen
        if (vendorLen < 0 || ptr + 4 > data.size) return null
        val count = readU32LE(data, ptr)
        ptr += 4
        if (count <= 0 || count > 4096) return null
        for (i in 0 until count) {
            if (ptr + 4 > data.size) break
            val entryLen = readU32LE(data, ptr)
            ptr += 4
            if (entryLen < 0 || ptr + entryLen > data.size) break
            val entry = String(data, ptr, entryLen, Charsets.UTF_8)
            ptr += entryLen
            val eqIdx = entry.indexOf('=')
            if (eqIdx > 0) {
                val key = entry.substring(0, eqIdx).trim().uppercase(Locale.ROOT)
                if (key in setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRIC")) {
                    val value = entry.substring(eqIdx + 1).trim()
                    if (value.isNotEmpty()) return value
                }
            }
        }
        return null
    }

    private fun readM4aLyrics(channel: FileChannel, fileLen: Long): String? {
        var ptr = 0L
        while (ptr + 8L <= fileLen) {
            val hdr = readAt(channel, ptr, 8) ?: break
            var sz = readU32BE(hdr, 0)
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            var hdrSize = 8
            if (sz == 1L && ptr + 16L <= fileLen) {
                val extSz = readAt(channel, ptr + 8L, 8) ?: break
                sz = ByteBuffer.wrap(extSz).order(ByteOrder.BIG_ENDIAN).long
                hdrSize = 16
            } else if (sz == 0L) {
                sz = fileLen - ptr
            }
            if (sz < hdrSize || ptr + sz > fileLen) break
            if (type == "moov" && sz <= MAX_MOOV_SIZE) {
                val moov = readAt(channel, ptr, sz.toInt()) ?: return null
                return extractLyricsFromMp4Container(moov, hdrSize, moov.size)
            }
            ptr += sz
        }
        return null
    }

    private fun extractLyricsFromMp4Container(buf: ByteArray, start: Int, end: Int): String? {
        var ptr = start
        while (ptr + 8 <= end) {
            var sz = readU32BE(buf, ptr)
            val typeBytes0 = buf[ptr + 4]
            val type = String(buf, ptr + 4, 4, Charsets.ISO_8859_1)
            var hdr = 8
            if (sz == 1L && ptr + 16 <= end) {
                sz = ByteBuffer.wrap(buf, ptr + 8, 8).order(ByteOrder.BIG_ENDIAN).long
                hdr = 16
            } else if (sz == 0L) {
                sz = (end - ptr).toLong()
            }
            if (sz < hdr || ptr + sz > end) break
            val childStart = ptr + hdr
            val childEnd = ptr + sz.toInt()
            when {
                type == "udta" || type == "ilst" -> {
                    extractLyricsFromMp4Container(buf, childStart, childEnd)?.let { return it }
                }
                type == "meta" -> {
                    // MP4 meta is a FullBox with 4-byte version/flags before child boxes
                    val metaChildrenStart = if (childStart + 4 <= childEnd) childStart + 4 else childStart
                    extractLyricsFromMp4Container(buf, metaChildrenStart, childEnd)?.let { return it }
                }
                typeBytes0 == 0xA9.toByte() &&
                    buf[ptr + 5] == 'l'.code.toByte() &&
                    buf[ptr + 6] == 'y'.code.toByte() &&
                    buf[ptr + 7] == 'r'.code.toByte() -> {
                    extractMp4DataText(buf, childStart, childEnd)?.let { return it }
                }
            }
            ptr = childEnd
        }
        return null
    }

    private fun extractMp4DataText(buf: ByteArray, start: Int, end: Int): String? {
        var ptr = start
        while (ptr + 8 <= end) {
            val sz = readU32BE(buf, ptr).toInt()
            val type = String(buf, ptr + 4, 4, Charsets.ISO_8859_1)
            if (sz < 8 || ptr + sz > end) break
            if (type == "data" && sz > 16) {
                // data box: 8-byte box hdr + 4-byte type indicator + 4-byte locale + UTF-8 payload
                return String(buf, ptr + 16, sz - 16, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
            }
            ptr += sz
        }
        return null
    }

    private fun readU32LE(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)
}
