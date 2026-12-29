package com.gomusicdl.android.data

import org.json.JSONArray
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

data class DeltaAsset(
    val baseSha256: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
)

/** GMDIFF01: zlib-compressed, big-endian COPY/ADD stream over the exact signed APK bytes. */
internal object ApkDelta {
    const val MAX_APK_BYTES = 128L * 1024 * 1024
    private const val MAX_OPERATIONS = 65_536
    private val assetName = Regex("go-music-android-from-([0-9a-f]{64})\\.gmpatch")
    private val digest = Regex("sha256:([0-9a-fA-F]{64})")
    private val stableTag = Regex("v[0-9]+(?:\\.[0-9]+){1,3}")

    /** No requests to a manifest server. Only use assets belonging to this exact GitHub release. */
    fun match(assets: JSONArray?, release: ReleaseUpdateInfo, installed: File): DeltaAsset? {
        if (assets == null || !stableTag.matches(release.tagName) ||
            release.apkSizeBytes !in 1..MAX_APK_BYTES || release.apkSha256.isBlank()
        ) return null
        val prefix = "${AppUpdater.RELEASES_PAGE_URL}/download/${release.tagName}/"
        if (release.apkDownloadUrl != prefix + AppUpdater.DEFAULT_APK_ASSET_NAME) return null
        var baseHash: String? = null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            val base = assetName.matchEntire(name)?.groupValues?.get(1) ?: continue
            val size = asset.optLong("size")
            if (size !in 1..(release.apkSizeBytes * 9 / 10) || base == release.apkSha256) continue
            if (asset.optString("state", "uploaded") != "uploaded" ||
                asset.optString("browser_download_url") != prefix + name
            ) continue
            val sha = digest.matchEntire(asset.optString("digest"))?.groupValues?.get(1) ?: continue
            if (baseHash == null) {
                if (installed.length() !in 1..MAX_APK_BYTES) return null
                baseHash = try {
                    fileHash(installed)
                } catch (_: IOException) {
                    return null
                } catch (_: SecurityException) {
                    return null
                }
            }
            if (base == baseHash) return DeltaAsset(base, prefix + name, size, sha.lowercase())
        }
        return null
    }

    fun fileHash(file: File, checkActive: () -> Unit = {}): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                checkActive()
                val n = input.read(buffer)
                if (n == -1) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** The caller owns the staging file and must verify the reconstructed APK before promoting it. */
    fun rebuild(
        installed: File,
        patch: File,
        staging: File,
        release: ReleaseUpdateInfo,
        checkActive: () -> Unit,
    ) {
        val delta = requireNotNull(release.delta)
        require(release.apkSizeBytes in 1..MAX_APK_BYTES && installed.length() in 1..MAX_APK_BYTES)
        require(patch.length() == delta.sizeBytes && fileHash(patch, checkActive) == delta.sha256) { "增量包校验失败" }
        require(fileHash(installed, checkActive) == delta.baseSha256) { "已安装版本与增量包不匹配" }
        val inflater = Inflater()
        try {
            patch.inputStream().use { source ->
                val input = DataInputStream(InflaterInputStream(source, inflater, 32 * 1024).buffered())
                require(input.readLong() == 0x474D444946463031L) { "不支持的增量包格式" } // GMDIFF01
                require(ByteArray(32).also(input::readFully).hex() == delta.baseSha256)
                require(ByteArray(32).also(input::readFully).hex() == release.apkSha256)
                require(input.readInt().toLong() == release.apkSizeBytes)
                RandomAccessFile(installed, "r").use { base ->
                    staging.outputStream().buffered().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var remaining = release.apkSizeBytes
                        var operations = 0
                        while (remaining > 0L) {
                            require(++operations <= MAX_OPERATIONS)
                            val copy = when (input.readUnsignedByte()) {
                                0 -> true
                                1 -> false
                                else -> throw IOException("未知增量指令")
                            }
                            val offset = if (copy) input.readInt().toLong() else 0L
                            var length = input.readInt()
                            require(length > 0 && length <= remaining)
                            if (copy) {
                                require(offset >= 0 && offset + length <= base.length())
                                base.seek(offset)
                            }
                            remaining -= length
                            while (length > 0) {
                                checkActive()
                                val n = minOf(length, buffer.size)
                                if (copy) base.readFully(buffer, 0, n) else input.readFully(buffer, 0, n)
                                output.write(buffer, 0, n)
                                length -= n
                            }
                        }
                        require(input.read() == -1 && inflater.finished() && inflater.remaining == 0 && source.read() == -1)
                    }
                }
            }
        } finally {
            inflater.end()
        }
    }
}
