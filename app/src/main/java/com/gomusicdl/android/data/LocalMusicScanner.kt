package com.gomusicdl.android.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object LocalMusicScanner {

    internal fun fileExtras(
        displayName: String,
        filePath: String? = null,
        relativePath: String? = null,
        mimeType: String? = null,
    ): Map<String, String> = buildMap {
        put("display_name", displayName)
        if (!filePath.isNullOrBlank()) put("file_path", filePath)
        if (!relativePath.isNullOrBlank()) put("relative_path", relativePath)
        if (!mimeType.isNullOrBlank()) put("mime_type", mimeType)
        if (DownloadFiles.isPreviewStem(displayName.substringBeforeLast('.'))) put("is_preview", "true")
    }

    // Retain the original key for the default Music directory. A file name cannot contain '/'.
    internal fun privateFileId(name: String, inDownloads: Boolean): String =
        if (inDownloads) "file_Download/$name" else "file_$name"

    internal fun bitrateKbps(bitsPerSecond: Long, bytes: Long, durationMs: Long): Int = when {
        bitsPerSecond > 0L -> (bitsPerSecond / 1000L).toInt()
        bytes > 0L && durationMs > 0L -> (bytes * 8.0 / durationMs).toInt()
        else -> 0
    }

    private fun String?.tagOrNull() = this?.trim()?.takeUnless { it.isBlank() || it == "<unknown>" }

    private data class FileTags(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val durationMs: Long = 0,
        val bitrate: Long = 0,
        val mimeType: String? = null,
    )

    // Only private downloads need per-file inspection. MediaStore already indexes public files.
    private fun readFileTags(file: File): FileTags = runCatching {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.absolutePath)
            FileTags(
                title = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).tagOrNull(),
                artist = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).tagOrNull()
                    ?: reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).tagOrNull(),
                album = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).tagOrNull(),
                durationMs = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                bitrate = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L,
                mimeType = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
            )
        } finally {
            reader.release()
        }
    }.getOrDefault(FileTags())

    suspend fun scanDeviceAudio(context: Context): List<Song> = withContext(Dispatchers.IO) {
        val result = mutableListOf<Song>()
        val seenUris = hashSetOf<String>()

        // 1. Scan system MediaStore audio
        runCatching {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val projection = mutableListOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) projection.add(MediaStore.MediaColumns.BITRATE)
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} >= 15000"
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                selection,
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1
                val bitrateCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.BITRATE)
                } else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                    if (!seenUris.add(contentUri)) continue
                    val displayName = cursor.getString(nameCol).orEmpty()
                    val title = cursor.getString(titleCol).tagOrNull()
                        ?: displayName.substringBeforeLast('.').ifBlank { "未知曲目" }
                    val artist = cursor.getString(artistCol).tagOrNull() ?: "未知歌手"
                    val album = cursor.getString(albumCol).tagOrNull().orEmpty()
                    val albumId = cursor.getLong(albumIdCol)
                    val durationMs = cursor.getLong(durCol).coerceAtLeast(0L)
                    val size = cursor.getLong(sizeCol)
                    val bitsPerSecond = if (bitrateCol >= 0) cursor.getLong(bitrateCol) else 0L
                    val ext = displayName.substringAfterLast('.', "").lowercase()
                    val coverUri = if (albumId > 0) {
                        Uri.parse("content://media/external/audio/albumart/$albumId").toString()
                    } else ""
                    result.add(
                        Song(
                            id = "ms_$id",
                            name = title,
                            artist = artist,
                            album = album,
                            albumId = albumId.toString(),
                            duration = (durationMs / 1000L).toInt(),
                            size = size,
                            bitrate = bitrateKbps(bitsPerSecond, size, durationMs),
                            source = MusicSource.LOCAL.id,
                            ext = ext,
                            cover = coverUri,
                            isLocal = true,
                            localUri = contentUri,
                            extra = fileExtras(
                                displayName,
                                relativePath = if (pathCol >= 0) cursor.getString(pathCol) else null,
                                mimeType = if (mimeCol >= 0) cursor.getString(mimeCol) else null,
                            ),
                        )
                    )
                }
            }
        }

        // 2. Also scan app-private Music/GoMusicDL & Download/GoMusicDL fallback folders
        for (directory in listOf(Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS)) {
            val root = context.getExternalFilesDir(directory) ?: continue
            val appMusicDir = File(root, "GoMusicDL")
            if (!appMusicDir.exists()) continue
            appMusicDir.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() in setOf("mp3", "flac", "wav", "m4a", "ogg", "aac") }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { file ->
                    val uri = Uri.fromFile(file).toString()
                    if (!seenUris.add(uri)) return@forEach
                    val base = file.nameWithoutExtension
                    val parts = base.split(" - ", limit = 2)
                    val tags = readFileTags(file)
                    val size = file.length()
                    val artist = tags.artist ?: if (parts.size == 2) parts[0].trim() else "本地下载"
                    val title = tags.title ?: if (parts.size == 2) parts[1].trim() else base
                    result.add(
                        Song(
                            id = privateFileId(file.name, inDownloads = directory == Environment.DIRECTORY_DOWNLOADS),
                            name = title,
                            artist = artist,
                            album = tags.album.orEmpty(),
                            duration = (tags.durationMs.coerceAtLeast(0L) / 1000L).toInt(),
                            bitrate = bitrateKbps(tags.bitrate, size, tags.durationMs),
                            size = size,
                            source = MusicSource.LOCAL.id,
                            ext = file.extension.lowercase(),
                            isLocal = true,
                            localUri = uri,
                            extra = fileExtras(file.name, file.absolutePath, mimeType = tags.mimeType),
                        )
                    )
                }
        }
        result
    }

    internal fun readSidecar(file: File): ParsedLyrics? = runCatching {
        if (!file.isFile || file.length() !in 1L..1_048_576L) return null
        LyricParser.parseMusic(decodeLyricText(file.readBytes())).takeUnless { it.isEmpty }
    }.getOrNull()

    /**
     * Reads lyrics for a local or downloaded track:
     * 1. Explicit lyric sidecar path (if known from DownloadTask)
     * 2. Adjacent / cached `.lrc` sidecar file
     * 3. Native embedded lyrics inside MP3 (ID3v2 USLT), FLAC (VORBIS_COMMENT), or M4A (©lyr)
     */
    fun readLocalLyrics(
        context: Context,
        song: Song,
        localUri: String = song.localUri,
        localFilePath: String = song.extra["file_path"].orEmpty(),
        explicitLyricPath: String = "",
        extHint: String = song.ext,
    ): ParsedLyrics? {
        val candidates = sequence {
            val files = linkedSetOf<File>()
            if (explicitLyricPath.isNotBlank()) files += File(explicitLyricPath)
            val paths = listOf(song.extra["file_path"].orEmpty(), localFilePath).filter(String::isNotBlank).distinct()
            for (path in paths) files += File(path.substringBeforeLast('.') + ".lrc")
            val displayName = song.extra["display_name"]
            if (!displayName.isNullOrBlank()) {
                val stem = File(displayName).name.substringBeforeLast('.')
                val dir = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "GoMusicDL")
                files += File(dir, "$stem.lrc")
            }
            for (path in paths) for (extension in listOf("srt", "vtt")) {
                files += File(path.substringBeforeLast('.') + ".$extension")
            }
            for (file in files) yield(readSidecar(file))
            if (localFilePath.isNotBlank()) {
                yield(AudioMetadataTagger.extractEmbeddedLyrics(File(localFilePath), extHint)?.let(LyricParser::parseMusic))
            }
            if (localUri.isNotBlank()) {
                yield(AudioMetadataTagger.extractEmbeddedLyrics(context, localUri, extHint)?.let(LyricParser::parseMusic))
            }
        }
        var plain: ParsedLyrics? = null
        for (lyrics in candidates.filterNotNull()) {
            if (lyrics.isEmpty) continue
            if (lyrics.isTimed) return lyrics
            if (plain == null) plain = lyrics
        }
        return plain
    }
}
