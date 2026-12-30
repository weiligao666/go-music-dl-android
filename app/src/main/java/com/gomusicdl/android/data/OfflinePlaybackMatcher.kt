package com.gomusicdl.android.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.Song
import java.io.File
import java.util.Locale

data class LocalAudioMatch(
    val uri: String,
    val path: String,
    val ext: String,
    val size: Long,
    val bitrate: Int = 0,
    val lyricPath: String = "",
)

/**
 * Matches an online [Song] to an already-downloaded local audio file for zero-data offline playback.
 * Resolution order:
 * 1. Exact uniqueKey in DownloadManager's playable task history (verified readable on disk/MediaStore).
 * 2. Matching filename in Music/GoMusicDL or Download/GoMusicDL (both current template & default "{artist} - {name}").
 * 3. Strict normalized (title + artist) match in playable DownloadManager tasks across platforms.
 */
object OfflinePlaybackMatcher {

    private val AUDIO_EXTS = listOf("flac", "wav", "mp3", "m4a", "ogg", "aac")

    fun findLocalMatch(
        context: Context,
        song: Song,
        downloadTasks: List<DownloadTask>,
        settings: AppSettings,
    ): LocalAudioMatch? {
        if (song.isLocal && song.localUri.isNotBlank()) {
            return LocalAudioMatch(
                uri = song.localUri,
                path = song.extra["file_path"].orEmpty(),
                ext = song.ext.ifBlank { "mp3" },
                size = song.size,
                bitrate = song.bitrate,
            )
        }

        // 1. Exact song uniqueKey in playable download history
        val exactTask = findPlayableTaskMatch(song, downloadTasks, exactOnly = true)
        if (exactTask != null && isUriReadable(context, exactTask.savedUri)) {
            return taskToMatch(exactTask, song.duration)
        }

        // 2. Direct disk/MediaStore lookup by formatted filename in both download folders
        val candidateBaseNames = linkedSetOf(
            formatFilename(settings.filenameTemplate, song),
            formatFilename("{artist} - {name}", song),
        ).filter { it.isNotBlank() }

        val dirModes = listOf(settings.downloadDirMode) +
            DownloadDirMode.entries.filter { it != settings.downloadDirMode }
        val previewUris = DownloadFiles.previewUris(downloadTasks)
        for (mode in dirModes) {
            for (baseName in candidateBaseNames) {
                val found = findExistingAudioInStorage(context, baseName, mode, previewUris)
                if (found != null && isUriReadable(context, found.uri)) {
                    val bitrate = estimateBitrateKbps(found.size, song.duration)
                    return found.copy(bitrate = bitrate)
                }
            }
        }

        // 3. Cross-platform normalized (title + artist) match in playable download history
        val crossTask = findPlayableTaskMatch(song, downloadTasks, exactOnly = false)
        if (crossTask != null && isUriReadable(context, crossTask.savedUri)) {
            return taskToMatch(crossTask, song.duration)
        }

        return null
    }

    internal fun findPlayableTaskMatch(
        song: Song,
        downloadTasks: List<DownloadTask>,
        exactOnly: Boolean,
    ): DownloadTask? {
        val playable = downloadTasks.filter { it.status.isPlayable && !it.isPreview && it.savedUri.isNotBlank() }
        if (playable.isEmpty()) return null

        playable.firstOrNull { it.song.uniqueKey == song.uniqueKey }?.let { return it }
        if (exactOnly) return null

        val targetName = normalizeKey(song.name)
        val targetArtist = normalizeKey(song.artist)
        if (targetName.isEmpty() || targetArtist.isEmpty()) return null

        return playable.firstOrNull { task ->
            normalizeKey(task.song.name) == targetName &&
                normalizeKey(task.song.artist) == targetArtist
        }
    }

    internal fun taskToMatch(task: DownloadTask, fallbackDurationSec: Int): LocalAudioMatch {
        val size = task.totalBytes.takeIf { it > 0L } ?: task.bytesDownloaded
        val dur = task.song.duration.takeIf { it > 0 } ?: fallbackDurationSec
        val ext = task.ext.ifBlank { task.song.ext }.ifBlank { "mp3" }
        val bitrate = task.resolvedBitrate.takeIf { it > 0 }
            ?: estimateBitrateKbps(size, dur).takeIf { it > 0 } ?: task.song.bitrate
        return LocalAudioMatch(
            uri = task.savedUri,
            path = task.savedPath,
            ext = ext,
            size = size,
            bitrate = bitrate,
            lyricPath = task.lyricPath,
        )
    }

    internal fun estimateBitrateKbps(sizeBytes: Long, durationSec: Int): Int {
        if (sizeBytes <= 0L || durationSec <= 0) return 0
        return ((sizeBytes * 8L) / 1000L / durationSec.toLong()).toInt().coerceIn(32, 9600)
    }

    fun formatFilename(template: String, song: Song): String {
        val raw = template
            .replace("{name}", song.name)
            .replace("{artist}", song.artist.ifBlank { "Unknown" })
            .replace("{album}", song.album.ifBlank { "Unknown" })
            .replace("{source}", song.source)
        return HttpClientFactory.sanitizeFilename(raw).take(120)
    }

    internal fun normalizeKey(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\([^)]*\\)|（[^）]*）|\\[[^]]*]"), "")
            .replace(Regex("[^\\p{L}\\p{Nd}]"), "")

    fun findExistingAudioInStorage(
        context: Context,
        baseName: String,
        dirMode: DownloadDirMode,
        previewUris: Set<String> = emptySet(),
    ): LocalAudioMatch? {
        if (baseName.isBlank()) return null
        val candidateNames = DownloadFiles.fullStems(baseName).flatMap { stem -> AUDIO_EXTS.map { "$stem.$it" } }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val (collection, relPath) = when (dirMode) {
                DownloadDirMode.MUSIC -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MUSIC}/GoMusicDL/"
                DownloadDirMode.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/GoMusicDL/"
            }
            val placeholders = candidateNames.joinToString(",") { "?" }
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} IN ($placeholders) AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val args = (candidateNames + "$relPath%").toTypedArray()
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
            )
            runCatching {
                context.contentResolver.query(collection, projection, selection, args, null)?.use { c ->
                    var best: LocalAudioMatch? = null
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val name = c.getString(1).orEmpty()
                        val size = c.getLong(2)
                        if (size <= 0L) continue
                        val uri = ContentUris.withAppendedId(collection, id).toString()
                        if (DownloadFiles.isPreviewUri(uri, previewUris)) continue
                        val ext = name.substringAfterLast('.', "mp3").lowercase(Locale.ROOT)
                        val candidate = LocalAudioMatch(
                            uri = uri,
                            path = "${dirMode.displayPath}/$name",
                            ext = ext,
                            size = size,
                        )
                        if (best == null || extPriority(ext) > extPriority(best.ext)) {
                            best = candidate
                        }
                    }
                    if (best != null) return best
                }
            }
        }

        val baseDir = when (dirMode) {
            DownloadDirMode.MUSIC -> Environment.DIRECTORY_MUSIC
            DownloadDirMode.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
        }
        val legacyDir = File(context.getExternalFilesDir(baseDir), "GoMusicDL")
        for (name in candidateNames) {
            val f = File(legacyDir, name)
            if (f.exists() && f.length() > 0L) {
                val uri = Uri.fromFile(f).toString()
                if (DownloadFiles.isPreviewUri(uri, previewUris)) continue
                val lrc = File(legacyDir, "${f.nameWithoutExtension}.lrc").takeIf { it.exists() }?.absolutePath.orEmpty()
                return LocalAudioMatch(
                    uri = uri,
                    path = f.absolutePath,
                    ext = f.extension.lowercase(Locale.ROOT),
                    size = f.length(),
                    lyricPath = lrc,
                )
            }
        }
        return null
    }

    private fun extPriority(ext: String): Int = when (ext.lowercase(Locale.ROOT)) {
        "flac" -> 5
        "wav" -> 4
        "m4a" -> 3
        "mp3" -> 2
        else -> 1
    }

    fun isUriReadable(context: Context, uriStr: String): Boolean {
        if (uriStr.isBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriStr)
            when (uri.scheme?.lowercase(Locale.ROOT)) {
                "file" -> {
                    val f = File(uri.path ?: return@runCatching false)
                    f.exists() && f.length() > 0L
                }
                "content" -> {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        afd.length != 0L
                    } == true
                }
                else -> false
            }
        }.getOrDefault(false)
    }
}
