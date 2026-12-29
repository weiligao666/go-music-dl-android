package com.gomusicdl.android.data

import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.model.ParsedLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Store a private copy per queue identity. A stream provider change must not change this identity. */
internal class ImportedLyricStore(private val directory: File) {
    private val changes = MutableStateFlow(0L)
    private val writes = Mutex()

    private fun fileFor(ownerKey: String): File {
        require(ownerKey.isNotBlank()) { "请先选择一首歌" }
        val hash = MessageDigest.getInstance("SHA-256").digest(ownerKey.toByteArray())
        return File(directory, hash.joinToString("") { "%02x".format(it) } + ".txt")
    }

    fun observe(ownerKey: String): Flow<Boolean> = changes.map { fileFor(ownerKey).isFile }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun save(ownerKey: String, open: () -> InputStream?): Unit = writes.withLock {
        withContext(Dispatchers.IO) {
            val target = fileFor(ownerKey).toPath()
            val bytes = open()?.use(::readBounded) ?: throw IOException("无法读取所选文件")
            parse(bytes) // Validate before replacing a previously working file.
            ensureActive()
            Files.createDirectories(directory.toPath())
            val temp = Files.createTempFile(directory.toPath(), "import-", ".tmp")
            try {
                Files.write(temp, bytes)
                ensureActive()
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                changes.value++
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }

    suspend fun clear(ownerKey: String): Unit = writes.withLock {
        withContext(Dispatchers.IO) {
            if (Files.deleteIfExists(fileFor(ownerKey).toPath())) changes.value++
        }
    }

    suspend fun read(ownerKey: String): ParsedLyrics? = withContext(Dispatchers.IO) {
        val file = fileFor(ownerKey)
        if (!file.isFile) return@withContext null
        try {
            parse(file.inputStream().use(::readBounded))
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(out.size() + count <= MAX_BYTES) { "歌词文件不能超过 1 MB" }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun parse(bytes: ByteArray): ParsedLyrics {
        val text = decodeLyricText(bytes)
        require(text.isNotEmpty() && '\u0000' !in text) { "请选择有效的 LRC、SRT 或 VTT 文件" }
        val parsed = LyricParser.parseAuto(text)
        require(!parsed.isEmpty) { "未找到有效时间轴，请选择 LRC、SRT 或 VTT 文件" }
        return parsed
    }

    private companion object {
        const val MAX_BYTES = 1024 * 1024
    }
}

/** Use the same encoding rules for adjacent files and explicit imports. */
internal fun decodeLyricText(bytes: ByteArray): String {
    val bom = if (bytes.size >= 2) ByteBuffer.wrap(bytes).short.toInt() and 0xffff else 0
    val encoding = if (bom == 0xfffe || bom == 0xfeff) Charsets.UTF_16 else Charsets.UTF_8
    return try {
        encoding.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    }.removePrefix("\uFEFF").trim()
}
