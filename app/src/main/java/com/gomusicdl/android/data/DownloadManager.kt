package com.gomusicdl.android.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.WebDavConfig
import com.gomusicdl.android.player.AudioCacheManager
import com.gomusicdl.android.player.NetworkQualityPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadManager(
    private val context: Context,
    private val aggregator: MusicAggregator,
    private val repository: AppRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow(repository.loadDownloadHistory())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val pendingQueue = ArrayDeque<String>()
    private val queueLock = Any()

    private val tempDir: File by lazy {
        File(context.cacheDir, "dl_tmp").apply { mkdirs() }
    }

    init {
        // Clean leftover temp files from any previous killed session
        scope.launch {
            runCatching { tempDir.listFiles()?.forEach { it.delete() } }
        }
    }

    fun enqueue(song: Song, quality: AudioQuality = repository.settings.value.defaultQuality) {
        val existingActive = _tasks.value.firstOrNull {
            it.song.uniqueKey == song.uniqueKey && it.status.isActive
        }
        if (existingActive != null) return

        val taskId = UUID.randomUUID().toString()
        val task = DownloadTask(
            id = taskId,
            song = song,
            requestedQuality = quality.value,
            status = DownloadStatus.QUEUED,
            message = "等待下载",
        )
        _tasks.update { listOf(task) + it }
        persistHistoryAsync()
        synchronized(queueLock) {
            pendingQueue.addLast(taskId)
        }
        DownloadForegroundService.start(context)
        pumpQueue()
    }

    fun enqueueBatch(songs: List<Song>, quality: AudioQuality = repository.settings.value.defaultQuality) {
        if (songs.isEmpty()) return
        var addedAny = false
        for (song in songs) {
            val existingActive = _tasks.value.firstOrNull {
                it.song.uniqueKey == song.uniqueKey && it.status.isActive
            }
            if (existingActive != null) continue
            val taskId = UUID.randomUUID().toString()
            val task = DownloadTask(
                id = taskId,
                song = song,
                requestedQuality = quality.value,
                status = DownloadStatus.QUEUED,
                message = "等待下载",
            )
            _tasks.update { listOf(task) + it }
            synchronized(queueLock) { pendingQueue.addLast(taskId) }
            addedAny = true
        }
        if (addedAny) {
            persistHistoryAsync()
            DownloadForegroundService.start(context)
            pumpQueue()
        }
    }

    fun cancel(taskId: String) {
        synchronized(queueLock) { pendingQueue.remove(taskId) }
        runningJobs.remove(taskId)?.cancel()
        updateTask(taskId, persist = true) { it.copy(status = DownloadStatus.CANCELLED, message = "已取消") }
        pumpQueue()
    }

    fun cancelAllActive() {
        synchronized(queueLock) { pendingQueue.clear() }
        val activeIds = _tasks.value.filter { it.status.isActive }.map { it.id }
        activeIds.forEach { id -> runningJobs.remove(id)?.cancel() }
        _tasks.update { list ->
            list.map { if (it.status.isActive) it.copy(status = DownloadStatus.CANCELLED, message = "已取消") else it }
        }
        persistHistoryAsync()
    }

    fun retry(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.status.isActive) return
        updateTask(taskId, persist = true) {
            it.copy(status = DownloadStatus.QUEUED, progress = 0f, message = "重新排队", warning = "")
        }
        synchronized(queueLock) {
            if (!pendingQueue.contains(taskId)) pendingQueue.addLast(taskId)
        }
        DownloadForegroundService.start(context)
        pumpQueue()
    }

    fun retryAllFailed() {
        val retryIds = _tasks.value
            .filter { it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED }
            .map { it.id }
        if (retryIds.isEmpty()) return
        _tasks.update { list ->
            list.map {
                if (it.id in retryIds) it.copy(status = DownloadStatus.QUEUED, progress = 0f, message = "重新排队", warning = "")
                else it
            }
        }
        synchronized(queueLock) {
            retryIds.forEach { id -> if (!pendingQueue.contains(id)) pendingQueue.addLast(id) }
        }
        persistHistoryAsync()
        DownloadForegroundService.start(context)
        pumpQueue()
    }

    fun removeTask(taskId: String) {
        cancel(taskId)
        _tasks.update { list -> list.filterNot { it.id == taskId } }
        persistHistoryAsync()
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.status.isActive } }
        persistHistoryAsync()
    }

    private fun pumpQueue() {
        val maxConc = repository.settings.value.maxConcurrentDownloads.coerceIn(1, 5)
        while (true) {
            val nextId = synchronized(queueLock) {
                if (runningJobs.size >= maxConc || pendingQueue.isEmpty()) null
                else pendingQueue.removeFirst()
            } ?: break

            val task = _tasks.value.firstOrNull { it.id == nextId }
            if (task == null || task.status != DownloadStatus.QUEUED) continue

            val job = scope.launch {
                try {
                    executeDownload(nextId, task.song, AudioQuality.normalize(task.requestedQuality))
                } finally {
                    runningJobs.remove(nextId)
                    pumpQueue()
                }
            }
            runningJobs[nextId] = job
        }
    }

    private suspend fun executeDownload(taskId: String, song: Song, quality: AudioQuality) {
        val tempRaw = File(tempDir, "${taskId}.raw")
        val tempDec = File(tempDir, "${taskId}.dec")
        val tempTagged = File(tempDir, "${taskId}.tag")

        try {
            val settings = repository.settings.value
            val baseName = formatFilename(settings.filenameTemplate, song)

            // 1. Duplicate check before network resolution/download
            if (settings.skipExistingFiles) {
                val existing = findExistingAudio(baseName, settings.downloadDirMode)
                if (existing != null) {
                    val (path, uri, existingExt, existingSize) = existing
                    updateTask(taskId, persist = true) {
                        it.copy(
                            status = DownloadStatus.SKIPPED,
                            progress = 1f,
                            bytesDownloaded = existingSize,
                            totalBytes = existingSize,
                            savedPath = path,
                            savedUri = uri,
                            ext = existingExt,
                            message = "本地已存在同名音频，已自动跳过",
                        )
                    }
                    return
                }
            }

            // 1.5 Wi-Fi-only download guard (prevents cellular traffic before any network call)
            if (NetworkQualityPolicy.shouldBlockDownloadForContext(context, settings)) {
                updateTask(taskId, persist = true) {
                    it.copy(
                        status = DownloadStatus.CANCELLED,
                        message = "已开启「仅 Wi-Fi 下载」，当前为移动网络（连接 Wi-Fi 后可一键重试）",
                    )
                }
                return
            }

            // 2. Resolve audio stream URL
            updateTask(taskId) { it.copy(status = DownloadStatus.RESOLVING, message = "正在解析音质链接...") }
            val resolvedPair = aggregator.resolveStream(
                song = song,
                quality = quality,
                allowCrossSourceFallback = settings.autoSwitchSource,
            )
            if (resolvedPair == null) {
                updateTask(taskId, persist = true) {
                    it.copy(status = DownloadStatus.FAILED, message = "未能获取可用音频链接（可能需要登录或 VIP）")
                }
                return
            }
            val (actualSong, stream) = resolvedPair
            val switchedWarning = if (actualSong.source != song.source) "已自动换源至 ${actualSong.sourceEnum().shortName}" else ""
            val previewWarning = if (stream.isPreview) "当前为试听片段" else ""
            val warningParts = mutableListOf<String>()
            if (switchedWarning.isNotEmpty()) warningParts.add(switchedWarning)
            if (previewWarning.isNotEmpty()) warningParts.add(previewWarning)

            // 3. Try reusing ExoPlayer disk cache first (play-and-save zero re-download)
            val cacheKey = AudioCacheManager.buildCacheKey(actualSong, stream.ext, stream.bitrate)
            var reusedFromCache = false
            if (stream.encryptedMode.isEmpty() && AudioCacheManager.copyCompleteCachedToFile(context, cacheKey, tempRaw)) {
                reusedFromCache = true
                val sz = tempRaw.length()
                updateTask(taskId) {
                    it.copy(
                        status = DownloadStatus.DOWNLOADING,
                        progress = 0.85f,
                        bytesDownloaded = sz,
                        totalBytes = sz,
                        warning = warningParts.joinToString("；"),
                        message = "已命中本地试听缓存，免流量保存...",
                    )
                }
            }

            // 4. Streaming network download directly to disk (zero OOM on 100MB+ Master FLAC)
            if (!reusedFromCache) {
                updateTask(taskId) {
                    it.copy(
                        status = DownloadStatus.DOWNLOADING,
                        message = "正在流式下载音频...",
                        warning = warningParts.joinToString("；"),
                    )
                }
                HttpClientFactory.getResponse(
                    url = stream.url,
                    headers = stream.headers,
                    okHttp = HttpClientFactory.downloadClient,
                ).use { resp ->
                    if (resp.code !in 200..299) {
                        updateTask(taskId, persist = true) {
                            it.copy(status = DownloadStatus.FAILED, message = "下载失败: HTTP ${resp.code}")
                        }
                        return
                    }
                    val body = resp.body ?: run {
                        updateTask(taskId, persist = true) {
                            it.copy(status = DownloadStatus.FAILED, message = "下载失败: 空响应体")
                        }
                        return
                    }
                    val total = body.contentLength().coerceAtLeast(stream.size)
                    val input = body.byteStream()
                    FileOutputStream(tempRaw).use { out ->
                        val buf = ByteArray(32 * 1024)
                        var downloaded = 0L
                        var lastEmit = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 160L) {
                                lastEmit = now
                                val prog = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.88f) else 0.45f
                                val mbText = String.format(java.util.Locale.ROOT, "%.1f MB", downloaded / (1024.0 * 1024.0))
                                updateTask(taskId) {
                                    it.copy(
                                        progress = prog,
                                        bytesDownloaded = downloaded,
                                        totalBytes = total,
                                        message = "正在下载 ($mbText)",
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!tempRaw.exists() || tempRaw.length() == 0L) {
                updateTask(taskId, persist = true) {
                    it.copy(status = DownloadStatus.FAILED, message = "下载内容为空")
                }
                return
            }

            // 5. Decrypt if needed (Streaming for Migu Z3D)
            var audioFile = tempRaw
            if (stream.encryptedMode.isNotEmpty() && stream.decryptKey.isNotEmpty()) {
                updateTask(taskId) { it.copy(status = DownloadStatus.DECRYPTING, progress = 0.90f, message = "正在解密音频...") }
                when (stream.encryptedMode) {
                    "migu_z3d" -> {
                        CryptoUtils.decryptMiguZ3DFile(tempRaw, tempDec, stream.decryptKey)
                        audioFile = tempDec
                        tempRaw.delete()
                    }
                    "soda_cenc" -> {
                        val plain = CryptoUtils.decryptSodaMp4(tempRaw.readBytes(), stream.decryptKey)
                        FileOutputStream(tempDec).use { it.write(plain) }
                        audioFile = tempDec
                        tempRaw.delete()
                    }
                }
            }

            val ext = CryptoUtils.detectAudioExt(audioFile, stream.ext.ifBlank { "mp3" })
            val finalFileName = "$baseName.$ext"

            // 6. Fetch lyrics once (shared between embedded audio metadata and .lrc sidecar)
            var lrcText = ""
            if (settings.exportLyricsLrc || settings.embedMetadata) {
                runCatching {
                    val lyrics = aggregator.getLyrics(actualSong)
                    if (!lyrics.isEmpty) {
                        lrcText = LyricParser.exportStandardLrc(lyrics.lines, song.name, song.artist, song.album)
                    }
                }
            }

            // 7. Embed native metadata + HD cover + lyrics into MP3 / FLAC / M4A
            var outputAudioFile = audioFile
            var taggedOk = false
            if (settings.embedMetadata && ext in setOf("mp3", "flac", "m4a")) {
                updateTask(taskId) {
                    it.copy(status = DownloadStatus.TAGGING, progress = 0.93f, message = "正在内嵌封面与歌曲标签...")
                }
                val coverBytes = fetchCoverBytes(song.cover.ifBlank { actualSong.cover })
                val meta = AudioTagMetadata(
                    title = song.name,
                    artist = song.artist,
                    album = song.album,
                    lyrics = lrcText,
                    coverBytes = coverBytes,
                    coverMime = AudioMetadataTagger.detectImageMime(coverBytes),
                )
                taggedOk = AudioMetadataTagger.embedMetadata(audioFile, tempTagged, ext, meta)
                if (tempTagged.exists() && tempTagged.length() > 0L) {
                    outputAudioFile = tempTagged
                    audioFile.delete()
                }
            }

            // 8. Save final audio file to public Music/GoMusicDL or Download/GoMusicDL
            val finalSize = outputAudioFile.length()
            val (savedPath, savedUri) = saveAudioFileStreaming(finalFileName, ext, outputAudioFile, settings.downloadDirMode)

            // 9. Export .lrc sidecar if enabled
            var lyricPath = ""
            if (settings.exportLyricsLrc && lrcText.isNotBlank()) {
                runCatching {
                    lyricPath = saveLyricFile("$baseName.lrc", lrcText, settings.downloadDirMode)
                }
            }

            // 10. Optional streaming WebDAV sync
            if (settings.webDav.isConfigured) {
                updateTask(taskId) {
                    it.copy(status = DownloadStatus.SYNCING_WEBDAV, progress = 0.98f, message = "正在同步至 WebDAV...")
                }
                val davErr = uploadFileToWebDav(settings.webDav, finalFileName, outputAudioFile)
                if (davErr != null) {
                    warningParts.add("WebDAV 上传失败: $davErr")
                }
            }

            val finalWarning = warningParts.joinToString("；")
            val finalStatus = if (finalWarning.isNotEmpty()) DownloadStatus.COMPLETED_WITH_WARNING else DownloadStatus.COMPLETED
            val suffixNote = buildList {
                if (reusedFromCache) add("缓存秒存")
                if (taggedOk) add("已嵌封面标签")
            }.joinToString(" · ")
            val finalMsg = if (suffixNote.isNotEmpty()) "已保存: $finalFileName（$suffixNote）" else "已保存: $finalFileName"

            updateTask(taskId, persist = true) {
                it.copy(
                    status = finalStatus,
                    progress = 1f,
                    bytesDownloaded = finalSize,
                    totalBytes = finalSize,
                    savedPath = savedPath,
                    savedUri = savedUri,
                    lyricPath = lyricPath,
                    ext = ext,
                    warning = finalWarning,
                    message = finalMsg,
                )
            }
        } catch (_: CancellationException) {
            updateTask(taskId, persist = true) { it.copy(status = DownloadStatus.CANCELLED, message = "已取消") }
        } catch (e: Exception) {
            updateTask(taskId, persist = true) { it.copy(status = DownloadStatus.FAILED, message = e.message ?: "下载出错") }
        } finally {
            runCatching { tempRaw.delete() }
            runCatching { tempDec.delete() }
            runCatching { tempTagged.delete() }
        }
    }

    private fun fetchCoverBytes(coverUrl: String): ByteArray? {
        if (!coverUrl.startsWith("http")) return null
        return runCatching {
            HttpClientFactory.getResponse(coverUrl, okHttp = HttpClientFactory.client).use { resp ->
                if (resp.code !in 200..299) return@runCatching null
                val body = resp.body ?: return@runCatching null
                val len = body.contentLength()
                if (len > 4 * 1024 * 1024L) return@runCatching null
                val bytes = body.bytes()
                if (bytes.size in 100..(4 * 1024 * 1024)) bytes else null
            }
        }.getOrNull()
    }

    private data class ExistingAudioInfo(val path: String, val uri: String, val ext: String, val size: Long)

    private fun findExistingAudio(baseName: String, dirMode: DownloadDirMode): ExistingAudioInfo? {
        val candidateExts = listOf("flac", "wav", "mp3", "m4a", "ogg")
        val candidateNames = candidateExts.map { "$baseName.$it" }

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
                    if (c.moveToFirst()) {
                        val id = c.getLong(0)
                        val name = c.getString(1).orEmpty()
                        val size = c.getLong(2)
                        if (size > 0L) {
                            val uri = ContentUris.withAppendedId(collection, id).toString()
                            val ext = name.substringAfterLast('.', "mp3").lowercase()
                            return ExistingAudioInfo("${dirMode.displayPath}/$name", uri, ext, size)
                        }
                    }
                }
            }
        }

        // Check app external folder / legacy directory
        val baseDir = when (dirMode) {
            DownloadDirMode.MUSIC -> Environment.DIRECTORY_MUSIC
            DownloadDirMode.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
        }
        val legacyDir = File(context.getExternalFilesDir(baseDir), "GoMusicDL")
        for (name in candidateNames) {
            val f = File(legacyDir, name)
            if (f.exists() && f.length() > 0L) {
                return ExistingAudioInfo(
                    path = f.absolutePath,
                    uri = Uri.fromFile(f).toString(),
                    ext = f.extension.lowercase(),
                    size = f.length(),
                )
            }
        }
        return null
    }

    private fun saveAudioFileStreaming(
        fileName: String,
        ext: String,
        sourceFile: File,
        dirMode: DownloadDirMode,
    ): Pair<String, String> {
        val mime = when (ext.lowercase()) {
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            else -> "audio/mpeg"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val (collection, relPath, displayPrefix) = when (dirMode) {
                DownloadDirMode.MUSIC -> Triple(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    "${Environment.DIRECTORY_MUSIC}/GoMusicDL",
                    "Music/GoMusicDL",
                )
                DownloadDirMode.DOWNLOADS -> Triple(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${Environment.DIRECTORY_DOWNLOADS}/GoMusicDL",
                    "Download/GoMusicDL",
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = runCatching { context.contentResolver.insert(collection, values) }.getOrNull()
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { inp -> inp.copyTo(out, 64 * 1024) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                return "$displayPrefix/$fileName" to uri.toString()
            }
        }
        val baseDir = if (dirMode == DownloadDirMode.DOWNLOADS) Environment.DIRECTORY_DOWNLOADS else Environment.DIRECTORY_MUSIC
        val dir = File(context.getExternalFilesDir(baseDir), "GoMusicDL").apply { mkdirs() }
        val file = File(dir, fileName)
        AudioMetadataTagger.streamCopy(sourceFile, file)
        return file.absolutePath to Uri.fromFile(file).toString()
    }

    private fun saveLyricFile(fileName: String, content: String, dirMode: DownloadDirMode): String {
        val bytes = content.toByteArray(Charsets.UTF_8)
        var publicPath = ""

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (dirMode == DownloadDirMode.DOWNLOADS) {
                // MediaStore.Downloads allows .lrc right next to the audio file in Download/GoMusicDL
                val uri = writeMediaStoreText(
                    collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    relPath = "${Environment.DIRECTORY_DOWNLOADS}/GoMusicDL",
                    fileName = fileName,
                    bytes = bytes,
                )
                if (uri != null) publicPath = "Download/GoMusicDL/$fileName"
            } else {
                // Try Music/GoMusicDL via MediaStore.Files first (works on some ROMs),
                // otherwise fall back to public Download/GoMusicDL so it's user-accessible.
                val musicUri = writeMediaStoreText(
                    collection = MediaStore.Files.getContentUri("external"),
                    relPath = "${Environment.DIRECTORY_MUSIC}/GoMusicDL",
                    fileName = fileName,
                    bytes = bytes,
                )
                if (musicUri != null) {
                    publicPath = "Music/GoMusicDL/$fileName"
                } else {
                    val dlUri = writeMediaStoreText(
                        collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        relPath = "${Environment.DIRECTORY_DOWNLOADS}/GoMusicDL",
                        fileName = fileName,
                        bytes = bytes,
                    )
                    if (dlUri != null) publicPath = "Download/GoMusicDL/$fileName"
                }
            }
        }

        // Also keep a lightweight copy in app external lyric cache so LocalMusicScanner can always find it
        val appDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "GoMusicDL").apply { mkdirs() }
        val appFile = File(appDir, fileName)
        runCatching { appFile.writeBytes(bytes) }
        return publicPath.ifBlank { appFile.absolutePath }
    }

    private fun writeMediaStoreText(collection: Uri, relPath: String, fileName: String, bytes: ByteArray): Uri? {
        return runCatching {
            // Remove existing entry with same display name in that relative path if we own it
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    context.contentResolver.delete(
                        collection,
                        "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                        arrayOf(fileName, "$relPath%"),
                    )
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(collection, values) ?: return@runCatching null
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    private fun formatFilename(template: String, song: Song): String {
        val raw = template
            .replace("{name}", song.name)
            .replace("{artist}", song.artist.ifBlank { "Unknown" })
            .replace("{album}", song.album.ifBlank { "Unknown" })
            .replace("{source}", song.source)
        return HttpClientFactory.sanitizeFilename(raw).take(120)
    }

    suspend fun testWebDav(config: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = config.url.trim().trimEnd('/')
            require(base.startsWith("http://") || base.startsWith("https://")) { "WebDAV 地址需以 http:// 或 https:// 开头" }
            val req = Request.Builder()
                .url("$base/")
                .method("PROPFIND", "".toRequestBody("application/xml".toMediaType()))
                .header("Depth", "0")
                .apply {
                    if (config.username.isNotBlank()) {
                        header("Authorization", Credentials.basic(config.username, config.password))
                    }
                }
                .build()
            HttpClientFactory.client.newCall(req).execute().use { resp ->
                if (resp.code in listOf(200, 207, 204)) "连接成功 (HTTP ${resp.code})"
                else throw IllegalStateException("服务器返回 HTTP ${resp.code}")
            }
        }
    }

    private fun uploadFileToWebDav(config: WebDavConfig, filename: String, file: File): String? {
        return try {
            val base = config.url.trim().trimEnd('/')
            val remoteDir = config.remoteDir.trim().trim('/')
            val auth = if (config.username.isNotBlank()) Credentials.basic(config.username, config.password) else null
            if (remoteDir.isNotEmpty()) {
                val mkcol = Request.Builder()
                    .url("$base/$remoteDir/")
                    .method("MKCOL", null)
                    .apply { if (auth != null) header("Authorization", auth) }
                    .build()
                runCatching { HttpClientFactory.client.newCall(mkcol).execute().close() }
            }
            val targetUrl = if (remoteDir.isNotEmpty()) {
                "$base/$remoteDir/${HttpClientFactory.urlEncode(filename)}"
            } else {
                "$base/${HttpClientFactory.urlEncode(filename)}"
            }
            val putReq = Request.Builder()
                .url(targetUrl)
                .put(file.asRequestBody("application/octet-stream".toMediaType()))
                .apply { if (auth != null) header("Authorization", auth) }
                .build()
            HttpClientFactory.downloadClient.newCall(putReq).execute().use { resp ->
                if (resp.code in 200..299) null else "HTTP ${resp.code}"
            }
        } catch (e: Exception) {
            e.message ?: "上传异常"
        }
    }

    private fun updateTask(taskId: String, persist: Boolean = false, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
        if (persist) persistHistoryAsync()
    }

    private fun persistHistoryAsync() {
        val snapshot = _tasks.value
        scope.launch {
            repository.saveDownloadHistory(snapshot)
        }
    }
}
