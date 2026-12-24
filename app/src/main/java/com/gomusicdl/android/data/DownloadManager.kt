package com.gomusicdl.android.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
import com.gomusicdl.android.player.NetworkTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.EOFException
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
    private val networkLock = Any()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val tempDir: File by lazy {
        File(context.cacheDir, "dl_tmp").apply { mkdirs() }
    }

    init {
        // Keep recent .part checkpoints for unfinished tasks while sweeping stale temp artifacts.
        scope.launch {
            runCatching {
                val keepIds = _tasks.value
                    .asSequence()
                    .filter { !it.status.isPlayable }
                    .map { "${it.id}.part" }
                    .toSet()
                val expireBefore = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
                tempDir.listFiles()?.forEach { f ->
                    val shouldKeep = f.name in keepIds && f.lastModified() >= expireBefore && f.length() > 0L
                    if (!shouldKeep) f.delete()
                }
            }
        }
        scope.launch {
            repository.settings
                .map { it.wifiOnlyDownload }
                .distinctUntilChanged()
                .collect { wifiOnly ->
                    if (!wifiOnly) tryResumeWaitingTasks()
                }
        }
    }

    private fun partFileFor(taskId: String): File = File(tempDir, "${taskId}.part")

    private fun ensureNetworkCallbackRegistered() {
        synchronized(networkLock) {
            if (networkCallback != null) return
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch { tryResumeWaitingTasks() }
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        scope.launch { tryResumeWaitingTasks() }
                    }
                }
            }
            if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) {
                networkCallback = cb
            }
        }
    }

    private fun unregisterNetworkCallbackIfIdle() {
        if (_tasks.value.any { it.status == DownloadStatus.WAITING_NETWORK }) return
        synchronized(networkLock) {
            val cb = networkCallback ?: return
            networkCallback = null
            val cm = context.getSystemService(ConnectivityManager::class.java)
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
    }

    private fun parkWaitingForNetwork(taskId: String, transport: NetworkTransport, wifiOnly: Boolean) {
        val msg = DownloadRetryPolicy.waitingNetworkMessage(transport, wifiOnly)
        updateTask(taskId, persist = true) {
            it.copy(
                status = DownloadStatus.WAITING_NETWORK,
                message = msg,
            )
        }
        ensureNetworkCallbackRegistered()
        DiagnosticLogger.info("DownloadMgr", "Task $taskId parked for network (transport=$transport, wifiOnly=$wifiOnly)")
    }

    fun tryResumeWaitingTasks() {
        val settings = repository.settings.value
        val transport = NetworkQualityPolicy.detectTransport(context)
        if (!DownloadRetryPolicy.canDownloadOnTransport(transport, settings.wifiOnlyDownload)) return

        val waitingIds = _tasks.value
            .filter { it.status == DownloadStatus.WAITING_NETWORK }
            .map { it.id }
        if (waitingIds.isEmpty()) {
            unregisterNetworkCallbackIfIdle()
            return
        }
        _tasks.update { list ->
            list.map { task ->
                if (task.id in waitingIds) {
                    task.copy(status = DownloadStatus.QUEUED, message = "网络已恢复，自动继续下载")
                } else {
                    task
                }
            }
        }
        synchronized(queueLock) {
            waitingIds.forEach { id -> if (!pendingQueue.contains(id)) pendingQueue.addLast(id) }
        }
        persistHistoryAsync()
        unregisterNetworkCallbackIfIdle()
        DownloadForegroundService.start(context)
        pumpQueue()
        DiagnosticLogger.info("DownloadMgr", "Auto-resumed ${waitingIds.size} waiting download(s) on $transport")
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
        runCatching { partFileFor(taskId).delete() }
        updateTask(taskId, persist = true) { it.copy(status = DownloadStatus.CANCELLED, message = "已取消") }
        unregisterNetworkCallbackIfIdle()
        pumpQueue()
    }

    fun cancelAllActive() {
        synchronized(queueLock) { pendingQueue.clear() }
        val activeIds = _tasks.value.filter { it.status.isActive }.map { it.id }
        activeIds.forEach { id ->
            runningJobs.remove(id)?.cancel()
            runCatching { partFileFor(id).delete() }
        }
        _tasks.update { list ->
            list.map { if (it.status.isActive) it.copy(status = DownloadStatus.CANCELLED, message = "已取消") else it }
        }
        persistHistoryAsync()
        unregisterNetworkCallbackIfIdle()
    }

    fun retry(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.status.isActive && task.status != DownloadStatus.WAITING_NETWORK) return
        val hasPart = partFileFor(taskId).let { it.exists() && it.length() > 0L }
        updateTask(taskId, persist = true) {
            it.copy(
                status = DownloadStatus.QUEUED,
                progress = if (hasPart) it.progress.coerceIn(0f, 0.88f) else 0f,
                message = if (hasPart) "从断点重新排队" else "重新排队",
                warning = "",
            )
        }
        synchronized(queueLock) {
            if (!pendingQueue.contains(taskId)) pendingQueue.addLast(taskId)
        }
        unregisterNetworkCallbackIfIdle()
        DownloadForegroundService.start(context)
        pumpQueue()
    }

    fun retryAllFailed() {
        val retryIds = _tasks.value
            .filter {
                it.status == DownloadStatus.FAILED ||
                    it.status == DownloadStatus.CANCELLED ||
                    it.status == DownloadStatus.WAITING_NETWORK
            }
            .map { it.id }
        if (retryIds.isEmpty()) return
        _tasks.update { list ->
            list.map {
                if (it.id in retryIds) {
                    val hasPart = partFileFor(it.id).let { f -> f.exists() && f.length() > 0L }
                    it.copy(
                        status = DownloadStatus.QUEUED,
                        progress = if (hasPart) it.progress.coerceIn(0f, 0.88f) else 0f,
                        message = if (hasPart) "从断点重新排队" else "重新排队",
                        warning = "",
                    )
                } else it
            }
        }
        synchronized(queueLock) {
            retryIds.forEach { id -> if (!pendingQueue.contains(id)) pendingQueue.addLast(id) }
        }
        persistHistoryAsync()
        unregisterNetworkCallbackIfIdle()
        DownloadForegroundService.start(context)
        pumpQueue()
    }

    fun removeTask(taskId: String) {
        cancel(taskId)
        runCatching { partFileFor(taskId).delete() }
        _tasks.update { list -> list.filterNot { it.id == taskId } }
        persistHistoryAsync()
    }

    fun clearFinished() {
        val removed = _tasks.value.filterNot { it.status.isActive }
        removed.forEach { runCatching { partFileFor(it.id).delete() } }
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
        val tempPart = partFileFor(taskId)
        val tempDec = File(tempDir, "${taskId}.dec")
        val tempTagged = File(tempDir, "${taskId}.tag")
        var keepPartOnExit = false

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

            // 2. Network-aware resolution + HTTP Range resumable download with bounded transient retry
            var resolvedPair: Pair<Song, com.gomusicdl.android.model.ResolvedStream>? = null
            var activeUrlIndex = 0
            var forceRefreshUrl = false
            var reusedFromCache = false
            var warningParts = mutableListOf<String>()

            var attempt = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val curSettings = repository.settings.value
                val transport = NetworkQualityPolicy.detectTransport(context)
                if (!DownloadRetryPolicy.canDownloadOnTransport(transport, curSettings.wifiOnlyDownload)) {
                    keepPartOnExit = true
                    parkWaitingForNetwork(taskId, transport, curSettings.wifiOnlyDownload)
                    return
                }

                try {
                    if (resolvedPair == null || forceRefreshUrl) {
                        updateTask(taskId) {
                            it.copy(
                                status = DownloadStatus.RESOLVING,
                                message = if (forceRefreshUrl) "链接已过期，正在刷新音质链接..." else "正在解析音质链接...",
                            )
                        }
                        var fresh = aggregator.resolveStream(
                            song = song,
                            quality = quality,
                            allowCrossSourceFallback = curSettings.autoSwitchSource && song.source != com.gomusicdl.android.model.MusicSource.PODCAST.id,
                            forceRefresh = forceRefreshUrl,
                        )
                        // Single-file download cannot save an HLS (.m3u8) playlist directly:
                        // re-resolve with forceRefresh=true so TED / HLS podcasts return their direct MP3 URL.
                        if (fresh != null && (fresh.second.ext.equals("m3u8", ignoreCase = true) ||
                                fresh.second.url.contains(".m3u8", ignoreCase = true))
                        ) {
                            val directFallback = aggregator.resolveStream(
                                song = song,
                                quality = quality,
                                allowCrossSourceFallback = false,
                                forceRefresh = true,
                            )
                            if (directFallback != null && !directFallback.second.ext.equals("m3u8", ignoreCase = true)) {
                                fresh = directFallback
                            }
                        }
                        if (fresh == null) {
                            val postTransport = NetworkQualityPolicy.detectTransport(context)
                            if (!DownloadRetryPolicy.canDownloadOnTransport(postTransport, curSettings.wifiOnlyDownload)) {
                                keepPartOnExit = true
                                parkWaitingForNetwork(taskId, postTransport, curSettings.wifiOnlyDownload)
                                return
                            }
                            if (attempt < DownloadRetryPolicy.MAX_TRANSIENT_RETRIES) {
                                attempt++
                                val waitMs = DownloadRetryPolicy.retryDelayMs(attempt - 1)
                                updateTask(taskId) {
                                    it.copy(
                                        status = DownloadStatus.RESOLVING,
                                        message = "解析失败，${waitMs / 1000}s 后自动重试（第 $attempt/${DownloadRetryPolicy.MAX_TRANSIENT_RETRIES} 次）...",
                                    )
                                }
                                forceRefreshUrl = true
                                delay(waitMs)
                                continue
                            }
                            updateTask(taskId, persist = true) {
                                it.copy(status = DownloadStatus.FAILED, message = "未能获取可用音频链接（可能需要登录或 VIP）")
                            }
                            return
                        }
                        resolvedPair = fresh
                        activeUrlIndex = 0
                        forceRefreshUrl = false
                    }

                    val (actualSong, stream) = resolvedPair!!
                    if (stream.isPreview && !curSettings.allowPreviewDownload) {
                        updateTask(taskId, persist = true) {
                            it.copy(
                                status = DownloadStatus.FAILED,
                                ext = stream.ext,
                                resolvedBitrate = stream.bitrate,
                                resolvedSource = actualSong.source,
                                message = "全网仅找到试听片段，已拦截未保存（可登录 VIP 账号或在设置开启「允许下载试听片段」）",
                            )
                        }
                        return
                    }
                    warningParts = mutableListOf<String>().apply {
                        if (actualSong.source != song.source) add("已自动换源至 ${actualSong.sourceEnum().shortName}")
                        if (stream.isPreview) add("当前为试听片段")
                    }
                    updateTask(taskId) {
                        it.copy(
                            ext = stream.ext.ifBlank { it.ext },
                            resolvedBitrate = stream.bitrate,
                            resolvedSource = actualSong.source,
                        )
                    }

                    // 3. Try reusing ExoPlayer disk cache when starting fresh (play-and-save zero re-download)
                    val cacheKey = AudioCacheManager.buildCacheKey(actualSong, stream.ext, stream.bitrate)
                    if (!tempPart.exists() && stream.encryptedMode.isEmpty() &&
                        AudioCacheManager.copyCompleteCachedToFile(context, cacheKey, tempPart)
                    ) {
                        reusedFromCache = true
                        val sz = tempPart.length()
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
                        break
                    }

                    // 4. Streaming network download directly to .part with HTTP Range resume
                    val existingBytes = if (tempPart.exists()) tempPart.length().coerceAtLeast(0L) else 0L
                    val reqHeaders = LinkedHashMap<String, String>(stream.headers)
                    if (existingBytes > 0L) {
                        reqHeaders["Range"] = "bytes=$existingBytes-"
                    }
                    updateTask(taskId) {
                        it.copy(
                            status = DownloadStatus.DOWNLOADING,
                            message = if (existingBytes > 0L) {
                                val mb = String.format(java.util.Locale.ROOT, "%.1f MB", existingBytes / (1024.0 * 1024.0))
                                "正在断点续传（已下 $mb）..."
                            } else {
                                "正在流式下载音频..."
                            },
                            warning = warningParts.joinToString("；"),
                        )
                    }

                    val candidateUrls = buildList {
                        add(stream.url)
                        addAll(stream.backupUrls)
                    }
                    val currentUrl = candidateUrls.getOrElse(activeUrlIndex) { stream.url }
                    var shouldRetryNext = false
                    HttpClientFactory.getResponse(
                        url = currentUrl,
                        headers = reqHeaders,
                        okHttp = HttpClientFactory.downloadClient,
                    ).use { resp ->
                        if (resp.code !in 200..299) {
                            if (resp.code == 416) {
                                runCatching { tempPart.delete() }
                            }
                            if (activeUrlIndex + 1 < candidateUrls.size && resp.code in listOf(403, 404, 410, 429, 500, 502, 503, 504)) {
                                activeUrlIndex++
                                updateTask(taskId) {
                                    it.copy(
                                        status = DownloadStatus.DOWNLOADING,
                                        message = "节点返回 HTTP ${resp.code}，切换备用 CDN（${activeUrlIndex + 1}/${candidateUrls.size}）...",
                                    )
                                }
                                shouldRetryNext = true
                                return@use
                            }
                            val action = DownloadRetryPolicy.classifyHttpStatus(resp.code, hasPartialFile = existingBytes > 0L)
                            if (action == DownloadFailureAction.RETRY_WITH_REFRESH || action == DownloadFailureAction.RETRY_SAME_URL) {
                                if (attempt < DownloadRetryPolicy.MAX_TRANSIENT_RETRIES) {
                                    attempt++
                                    if (action == DownloadFailureAction.RETRY_WITH_REFRESH) forceRefreshUrl = true
                                    val waitMs = DownloadRetryPolicy.retryDelayMs(attempt - 1)
                                    updateTask(taskId) {
                                        it.copy(
                                            status = DownloadStatus.DOWNLOADING,
                                            message = "HTTP ${resp.code}，${waitMs / 1000}s 后自动重试（第 $attempt/${DownloadRetryPolicy.MAX_TRANSIENT_RETRIES} 次）...",
                                        )
                                    }
                                    delay(waitMs)
                                    shouldRetryNext = true
                                    return@use
                                }
                            }
                            keepPartOnExit = tempPart.exists() && tempPart.length() > 0L && resp.code != 416
                            updateTask(taskId, persist = true) {
                                it.copy(status = DownloadStatus.FAILED, message = "下载失败: HTTP ${resp.code}")
                            }
                            return
                        }

                        val body = resp.body ?: throw EOFException("空响应体")
                        val decision = DownloadRetryPolicy.validateRangeResponse(
                            statusCode = resp.code,
                            expectedStart = existingBytes,
                            contentRangeHeader = resp.header("Content-Range"),
                            contentLength = body.contentLength(),
                        )
                        if (decision.mode == RangeResumeMode.INVALID_TRUNCATED) {
                            runCatching { tempPart.delete() }
                            if (attempt < DownloadRetryPolicy.MAX_TRANSIENT_RETRIES) {
                                attempt++
                                forceRefreshUrl = true
                                delay(DownloadRetryPolicy.retryDelayMs(attempt - 1))
                                shouldRetryNext = true
                                return@use
                            }
                            updateTask(taskId, persist = true) {
                                it.copy(status = DownloadStatus.FAILED, message = "断点校验失败，请点击重试")
                            }
                            return
                        }

                        val append = decision.mode == RangeResumeMode.APPEND
                        var downloaded = if (append) existingBytes else 0L
                        val expectedTotal = when {
                            decision.expectedTotalBytes > 0L -> decision.expectedTotalBytes
                            stream.size > 0L -> stream.size
                            else -> -1L
                        }
                        val input = body.byteStream()
                        FileOutputStream(tempPart, append).use { out ->
                            val buf = ByteArray(32 * 1024)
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
                                    val prog = if (expectedTotal > 0L) {
                                        (downloaded.toFloat() / expectedTotal.toFloat()).coerceIn(0f, 0.88f)
                                    } else 0.45f
                                    val mbText = String.format(java.util.Locale.ROOT, "%.1f MB", downloaded / (1024.0 * 1024.0))
                                    updateTask(taskId) {
                                        it.copy(
                                            progress = prog,
                                            bytesDownloaded = downloaded,
                                            totalBytes = expectedTotal.coerceAtLeast(0L),
                                            message = if (append) "断点续传中 ($mbText)" else "正在下载 ($mbText)",
                                        )
                                    }
                                }
                            }
                            out.flush()
                        }

                        val bytesOnDisk = tempPart.length()
                        if (!DownloadRetryPolicy.isDownloadComplete(bytesOnDisk, expectedTotal)) {
                            throw EOFException("连接提前断开，已保存 ${bytesOnDisk / 1024}KB 断点")
                        }
                        if (stream.encryptedMode.isEmpty() &&
                            isSuspiciouslySmallFile(bytesOnDisk, stream.ext, song.duration, stream.isPreview)
                        ) {
                            runCatching { tempPart.delete() }
                            if (attempt < DownloadRetryPolicy.MAX_TRANSIENT_RETRIES) {
                                attempt++
                                forceRefreshUrl = true
                                val waitMs = DownloadRetryPolicy.retryDelayMs(attempt - 1)
                                updateTask(taskId) {
                                    it.copy(
                                        status = DownloadStatus.RESOLVING,
                                        message = "检测到音频体积异常（${bytesOnDisk / 1024}KB），正在重新寻源（第 $attempt/${DownloadRetryPolicy.MAX_TRANSIENT_RETRIES} 次）...",
                                    )
                                }
                                delay(waitMs)
                                shouldRetryNext = true
                                return@use
                            }
                            if (!curSettings.allowPreviewDownload) {
                                updateTask(taskId, persist = true) {
                                    it.copy(
                                        status = DownloadStatus.FAILED,
                                        message = "音频体积异常偏小（${bytesOnDisk / 1024}KB），疑似试听或残缺片段，已拦截未保存",
                                    )
                                }
                                return
                            }
                            warningParts.add("文件体积偏小（${bytesOnDisk / 1024}KB）")
                        }
                    }

                    if (!shouldRetryNext) {
                        break
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val curStream = resolvedPair?.second
                    val totalCandidates = if (curStream != null) 1 + curStream.backupUrls.size else 1
                    if (activeUrlIndex + 1 < totalCandidates) {
                        activeUrlIndex++
                        updateTask(taskId) {
                            it.copy(
                                status = DownloadStatus.DOWNLOADING,
                                bytesDownloaded = tempPart.length(),
                                message = "节点连接异常，切换备用 CDN（${activeUrlIndex + 1}/$totalCandidates）...",
                            )
                        }
                        continue
                    }
                    val curTransport = NetworkQualityPolicy.detectTransport(context)
                    val action = DownloadRetryPolicy.classifyException(e, curTransport, curSettings.wifiOnlyDownload)
                    if (action == DownloadFailureAction.WAIT_NETWORK) {
                        keepPartOnExit = true
                        parkWaitingForNetwork(taskId, curTransport, curSettings.wifiOnlyDownload)
                        return
                    }
                    if ((action == DownloadFailureAction.RETRY_SAME_URL || action == DownloadFailureAction.RETRY_WITH_REFRESH) &&
                        attempt < DownloadRetryPolicy.MAX_TRANSIENT_RETRIES
                    ) {
                        attempt++
                        if (action == DownloadFailureAction.RETRY_WITH_REFRESH) forceRefreshUrl = true
                        val waitMs = DownloadRetryPolicy.retryDelayMs(attempt - 1)
                        DiagnosticLogger.warn(
                            "DownloadMgr",
                            "Transient error on task $taskId (attempt $attempt/${DownloadRetryPolicy.MAX_TRANSIENT_RETRIES}): ${e.message}",
                        )
                        updateTask(taskId) {
                            it.copy(
                                status = DownloadStatus.DOWNLOADING,
                                bytesDownloaded = tempPart.length(),
                                message = "网络波动，${waitMs / 1000}s 后断点重试（第 $attempt/${DownloadRetryPolicy.MAX_TRANSIENT_RETRIES} 次）...",
                            )
                        }
                        delay(waitMs)
                        continue
                    }
                    keepPartOnExit = tempPart.exists() && tempPart.length() > 0L
                    val partNote = if (keepPartOnExit) "（已保留断点，点击可续传）" else ""
                    updateTask(taskId, persist = true) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            bytesDownloaded = tempPart.length(),
                            message = "${e.message ?: "网络异常"}$partNote",
                        )
                    }
                    return
                }
            }

            val (actualSong, stream) = resolvedPair ?: return
            if (!tempPart.exists() || tempPart.length() == 0L) {
                updateTask(taskId, persist = true) {
                    it.copy(status = DownloadStatus.FAILED, message = "下载内容为空")
                }
                return
            }

            // 5. Decrypt if needed (Streaming for Migu Z3D)
            var audioFile = tempPart
            if (stream.encryptedMode.isNotEmpty() && stream.decryptKey.isNotEmpty()) {
                updateTask(taskId) { it.copy(status = DownloadStatus.DECRYPTING, progress = 0.90f, message = "正在解密音频...") }
                when (stream.encryptedMode) {
                    "migu_z3d" -> {
                        CryptoUtils.decryptMiguZ3DFile(tempPart, tempDec, stream.decryptKey)
                        audioFile = tempDec
                        tempPart.delete()
                    }
                    "soda_cenc" -> {
                        val ok = CryptoUtils.decryptSodaMp4File(tempPart, tempDec, stream.decryptKey)
                        if (!ok) {
                            runCatching { tempDec.delete() }
                            updateTask(taskId, persist = true) {
                                it.copy(
                                    status = DownloadStatus.FAILED,
                                    bytesDownloaded = tempPart.length(),
                                    message = "汽水音频解密失败（缺少 CENC 元数据或密钥不匹配），已拦截未保存加密文件",
                                )
                            }
                            return
                        }
                        audioFile = tempDec
                        tempPart.delete()
                    }
                }
            }

            val ext = CryptoUtils.detectAudioExt(audioFile, stream.ext.ifBlank { "mp3" })
            val finalFileName = "$baseName.$ext"

            // 6. Fetch lyrics once (shared between embedded audio metadata and .lrc sidecar)
            var lrcText = ""
            if (settings.exportLyricsLrc || settings.embedMetadata) {
                runCatching {
                    val rawLyrics = aggregator.getLyrics(actualSong)
                    val lyrics = if (com.gomusicdl.android.engine.BilingualLyricTranslator.needsChineseTranslation(rawLyrics.lines)) {
                        com.gomusicdl.android.engine.BilingualLyricTranslator.ensureChineseTranslation(
                            lyrics = rawLyrics,
                            cacheId = actualSong.uniqueKey,
                        )
                    } else {
                        rawLyrics
                    }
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
                    resolvedBitrate = stream.bitrate,
                    resolvedSource = actualSong.source,
                    warning = finalWarning,
                    message = finalMsg,
                )
            }
        } catch (_: CancellationException) {
            keepPartOnExit = false
            updateTask(taskId, persist = true) { it.copy(status = DownloadStatus.CANCELLED, message = "已取消") }
        } catch (e: Exception) {
            keepPartOnExit = tempPart.exists() && tempPart.length() > 0L
            updateTask(taskId, persist = true) { it.copy(status = DownloadStatus.FAILED, message = e.message ?: "下载出错") }
        } finally {
            if (!keepPartOnExit) {
                runCatching { tempPart.delete() }
            }
            runCatching { tempDec.delete() }
            runCatching { tempTagged.delete() }
            unregisterNetworkCallbackIfIdle()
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

    companion object {
        private val LOSSLESS_EXTS = setOf("flac", "wav", "alac", "ape")

        /**
         * Flags corrupt error payloads (< 16KB) and truncated / disguised preview files whose
         * size is implausibly small for the claimed format and track duration.
         */
        internal fun isSuspiciouslySmallFile(
            fileBytes: Long,
            ext: String,
            expectedDurationSec: Int,
            isPreview: Boolean,
        ): Boolean {
            if (fileBytes < 16 * 1024L) return true
            if (isPreview || expectedDurationSec < 60) return false
            val normExt = ext.trim().lowercase(java.util.Locale.ROOT)
            val minBytesPerSec = if (normExt in LOSSLESS_EXTS) 25_000L else 5_000L
            return fileBytes < expectedDurationSec.toLong() * minBytesPerSec
        }
    }
}
