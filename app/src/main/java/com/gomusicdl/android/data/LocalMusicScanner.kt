package com.gomusicdl.android.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object LocalMusicScanner {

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
            )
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

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                    if (!seenUris.add(contentUri)) continue
                    val displayName = cursor.getString(nameCol).orEmpty()
                    val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                        ?: displayName.substringBeforeLast('.')
                    val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "未知歌手"
                    val album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                    val albumId = cursor.getLong(albumIdCol)
                    val durationSec = (cursor.getLong(durCol) / 1000L).toInt()
                    val size = cursor.getLong(sizeCol)
                    val ext = displayName.substringAfterLast('.', "mp3").lowercase()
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
                            duration = durationSec,
                            size = size,
                            bitrate = if (durationSec > 0 && size > 0) ((size * 8) / 1000 / durationSec).toInt() else 0,
                            source = MusicSource.LOCAL.id,
                            ext = ext,
                            cover = coverUri,
                            isLocal = true,
                            localUri = contentUri,
                            extra = mapOf("display_name" to displayName),
                        )
                    )
                }
            }
        }

        // 2. Also scan app-private Music/GoMusicDL & Download/GoMusicDL fallback folders
        val fallbackDirs = listOf(
            File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "GoMusicDL"),
            File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "GoMusicDL"),
        )
        for (appMusicDir in fallbackDirs) {
            if (!appMusicDir.exists()) continue
            appMusicDir.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() in setOf("mp3", "flac", "wav", "m4a", "ogg", "aac") }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { file ->
                    val uri = Uri.fromFile(file).toString()
                    if (!seenUris.add(uri)) return@forEach
                    val base = file.nameWithoutExtension
                    val parts = base.split(" - ", limit = 2)
                    val artist = if (parts.size == 2) parts[0].trim() else "本地下载"
                    val title = if (parts.size == 2) parts[1].trim() else base
                    result.add(
                        Song(
                            id = "file_${file.name}",
                            name = title,
                            artist = artist,
                            size = file.length(),
                            source = MusicSource.LOCAL.id,
                            ext = file.extension.lowercase(),
                            isLocal = true,
                            localUri = uri,
                            extra = mapOf("file_path" to file.absolutePath, "display_name" to file.name),
                        )
                    )
                }
        }
        result
    }

    fun readSidecarLyrics(context: Context, song: Song): ParsedLyrics? {
        val filePath = song.extra["file_path"]
        if (!filePath.isNullOrBlank()) {
            val lrcFile = File(filePath.substringBeforeLast('.') + ".lrc")
            if (lrcFile.exists()) {
                val parsed = runCatching { LyricParser.parseAuto(lrcFile.readText(Charsets.UTF_8)) }.getOrNull()
                if (parsed != null && !parsed.isEmpty) return parsed
            }
        }
        val displayName = song.extra["display_name"]
        if (!displayName.isNullOrBlank()) {
            val stem = displayName.substringBeforeLast('.')
            val cachedLrc = File(File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "GoMusicDL"), "$stem.lrc")
            if (cachedLrc.exists()) {
                val parsed = runCatching { LyricParser.parseAuto(cachedLrc.readText(Charsets.UTF_8)) }.getOrNull()
                if (parsed != null && !parsed.isEmpty) return parsed
            }
        }
        return null
    }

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
        if (explicitLyricPath.isNotBlank()) {
            val f = File(explicitLyricPath)
            if (f.exists()) {
                val parsed = runCatching { LyricParser.parseAuto(f.readText(Charsets.UTF_8)) }.getOrNull()
                if (parsed != null && !parsed.isEmpty) return parsed
            }
        }
        readSidecarLyrics(context, song)?.let { return it }

        if (localFilePath.isNotBlank()) {
            val sidecar = File(localFilePath.substringBeforeLast('.') + ".lrc")
            if (sidecar.exists()) {
                val parsed = runCatching { LyricParser.parseAuto(sidecar.readText(Charsets.UTF_8)) }.getOrNull()
                if (parsed != null && !parsed.isEmpty) return parsed
            }
            val embedded = AudioMetadataTagger.extractEmbeddedLyrics(File(localFilePath), extHint)
            if (!embedded.isNullOrBlank()) {
                val parsed = LyricParser.parseAuto(embedded)
                if (!parsed.isEmpty) return parsed
            }
        }

        if (localUri.isNotBlank()) {
            val embedded = AudioMetadataTagger.extractEmbeddedLyrics(context, localUri, extHint)
            if (!embedded.isNullOrBlank()) {
                val parsed = LyricParser.parseAuto(embedded)
                if (!parsed.isEmpty) return parsed
            }
        }
        return null
    }
}
