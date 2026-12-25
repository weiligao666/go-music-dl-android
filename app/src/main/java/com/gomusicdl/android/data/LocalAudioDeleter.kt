package com.gomusicdl.android.data

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class PendingLocalDeleteRequest(
    val intentSender: IntentSender,
    val pendingSongs: List<Song>,
    val alreadyDeletedSongs: List<Song> = emptyList(),
    val failedSongs: List<Song> = emptyList(),
    /**
     * API 30+ [MediaStore.createDeleteRequest] deletes the files automatically once the user approves.
     * API 29 [RecoverableSecurityException] only grants write consent, requiring a retry delete call.
     */
    val requiresManualRetryAfterGrant: Boolean = false,
    val remainingQueueAfterGrant: List<Song> = emptyList(),
)

data class LocalDeleteOutcome(
    val deletedSongs: List<Song> = emptyList(),
    val failedSongs: List<Song> = emptyList(),
    val pendingRequest: PendingLocalDeleteRequest? = null,
)

object LocalAudioDeleter {

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun buildDeleteConfirmMessage(songs: List<Song>): String {
        if (songs.isEmpty()) return ""
        val totalSize = formatFileSize(songs.sumOf { it.size.coerceAtLeast(0L) })
        return if (songs.size == 1) {
            val song = songs.first()
            val fileLabel = song.extra["display_name"]?.takeIf { it.isNotBlank() }
            val meta = listOfNotNull(
                fileLabel?.takeIf { it != song.name },
                totalSize.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                "将从设备存储中永久删除「${song.name}」（$meta），同时移出本地列表与播放队列，删除后无法恢复。"
            } else {
                "将从设备存储中永久删除「${song.name}」，同时移出本地列表与播放队列，删除后无法恢复。"
            }
        } else {
            val sizeHint = if (totalSize.isNotBlank()) "（共 $totalSize）" else ""
            "将从设备存储中永久删除选中的 ${songs.size} 个本地音频文件$sizeHint，同时移出本地列表与播放队列，删除后无法恢复。"
        }
    }

    fun buildDeleteResultToast(
        deletedSongs: List<Song>,
        failedCount: Int = 0,
        cancelledCount: Int = 0,
    ): String {
        val deletedCount = deletedSongs.size
        return when {
            deletedCount == 0 && cancelledCount > 0 -> "已取消删除"
            deletedCount == 0 && failedCount > 0 -> "删除本地音频失败，请检查文件权限"
            deletedCount == 0 -> "未找到可删除的本地音频"
            deletedCount == 1 && failedCount == 0 && cancelledCount == 0 ->
                "已删除「${deletedSongs.first().name}」"
            failedCount == 0 && cancelledCount == 0 ->
                "已删除 $deletedCount 个本地音频"
            cancelledCount > 0 && failedCount == 0 ->
                "已删除 $deletedCount 个，其余 $cancelledCount 个已取消"
            cancelledCount == 0 ->
                "已删除 $deletedCount 个，$failedCount 个删除失败"
            else ->
                "已删除 $deletedCount 个，$failedCount 个失败，$cancelledCount 个已取消"
        }
    }

    suspend fun deleteLocalSongs(
        context: Context,
        songs: List<Song>,
    ): LocalDeleteOutcome = withContext(Dispatchers.IO) {
        val uniqueSongs = songs
            .filter { it.isLocal }
            .distinctBy { it.uniqueKey }
        if (uniqueSongs.isEmpty()) return@withContext LocalDeleteOutcome()

        val deleted = mutableListOf<Song>()
        val failed = mutableListOf<Song>()
        val needsBatchConsentR = mutableListOf<Pair<Song, Uri>>()

        for (index in uniqueSongs.indices) {
            val song = uniqueSongs[index]
            val localUriStr = song.localUri.trim()
            val explicitPath = song.extra["file_path"].orEmpty().trim()

            if (!localUriStr.startsWith("content://", ignoreCase = true)) {
                if (deleteDirectFileAndAdjacentLrc(localUriStr, explicitPath)) {
                    cleanupSidecarLyrics(context, song)
                    deleted.add(song)
                } else {
                    failed.add(song)
                }
                continue
            }

            val uri = Uri.parse(localUriStr)
            when (val attempt = tryDirectMediaStoreDelete(context, uri)) {
                DirectDeleteResult.Deleted -> {
                    cleanupSidecarLyrics(context, song)
                    deleted.add(song)
                }
                DirectDeleteResult.NeedsBatchConsent -> {
                    needsBatchConsentR.add(song to uri)
                }
                is DirectDeleteResult.NeedsLegacyConsent -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        needsBatchConsentR.add(song to uri)
                    } else {
                        val remaining = uniqueSongs.subList(index + 1, uniqueSongs.size)
                        return@withContext LocalDeleteOutcome(
                            deletedSongs = deleted,
                            failedSongs = failed,
                            pendingRequest = PendingLocalDeleteRequest(
                                intentSender = attempt.intentSender,
                                pendingSongs = listOf(song),
                                alreadyDeletedSongs = deleted.toList(),
                                failedSongs = failed.toList(),
                                requiresManualRetryAfterGrant = true,
                                remainingQueueAfterGrant = remaining,
                            ),
                        )
                    }
                }
                DirectDeleteResult.Failed -> {
                    failed.add(song)
                }
            }
        }

        if (needsBatchConsentR.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val uris = needsBatchConsentR.map { it.second }
            val pendingIntent = runCatching {
                MediaStore.createDeleteRequest(context.contentResolver, uris)
            }.getOrNull()
            if (pendingIntent != null) {
                return@withContext LocalDeleteOutcome(
                    deletedSongs = deleted,
                    failedSongs = failed,
                    pendingRequest = PendingLocalDeleteRequest(
                        intentSender = pendingIntent.intentSender,
                        pendingSongs = needsBatchConsentR.map { it.first },
                        alreadyDeletedSongs = deleted.toList(),
                        failedSongs = failed.toList(),
                        requiresManualRetryAfterGrant = false,
                    ),
                )
            } else {
                failed.addAll(needsBatchConsentR.map { it.first })
            }
        } else if (needsBatchConsentR.isNotEmpty()) {
            failed.addAll(needsBatchConsentR.map { it.first })
        }

        LocalDeleteOutcome(deletedSongs = deleted, failedSongs = failed)
    }

    suspend fun retryDeleteAfterLegacyGrant(
        context: Context,
        songs: List<Song>,
    ): Pair<List<Song>, List<Song>> = withContext(Dispatchers.IO) {
        val deleted = mutableListOf<Song>()
        val failed = mutableListOf<Song>()
        for (song in songs) {
            val uriStr = song.localUri.trim()
            if (!uriStr.startsWith("content://", ignoreCase = true)) {
                failed.add(song)
                continue
            }
            val uri = Uri.parse(uriStr)
            val rows = runCatching { context.contentResolver.delete(uri, null, null) }.getOrDefault(0)
            if (rows > 0 || !mediaStoreUriExists(context, uri)) {
                cleanupSidecarLyrics(context, song)
                deleted.add(song)
            } else {
                failed.add(song)
            }
        }
        deleted to failed
    }

    suspend fun cleanupSidecarLyricsForSongs(context: Context, songs: List<Song>) = withContext(Dispatchers.IO) {
        songs.forEach { cleanupSidecarLyrics(context, it) }
    }

    private sealed interface DirectDeleteResult {
        data object Deleted : DirectDeleteResult
        data object NeedsBatchConsent : DirectDeleteResult
        data class NeedsLegacyConsent(val intentSender: IntentSender) : DirectDeleteResult
        data object Failed : DirectDeleteResult
    }

    private fun tryDirectMediaStoreDelete(context: Context, uri: Uri): DirectDeleteResult {
        try {
            val rows = context.contentResolver.delete(uri, null, null)
            if (rows > 0 || !mediaStoreUriExists(context, uri)) {
                return DirectDeleteResult.Deleted
            }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                DirectDeleteResult.NeedsBatchConsent
            } else {
                if (tryDeleteLegacyDataFile(context, uri)) DirectDeleteResult.Deleted else DirectDeleteResult.Failed
            }
        } catch (se: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return DirectDeleteResult.NeedsBatchConsent
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && se is RecoverableSecurityException) {
                return DirectDeleteResult.NeedsLegacyConsent(se.userAction.actionIntent.intentSender)
            }
            return if (tryDeleteLegacyDataFile(context, uri)) DirectDeleteResult.Deleted else DirectDeleteResult.Failed
        } catch (_: Exception) {
            return if (!mediaStoreUriExists(context, uri)) DirectDeleteResult.Deleted else DirectDeleteResult.Failed
        }
    }

    private fun mediaStoreUriExists(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media._ID),
                null,
                null,
                null,
            )?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun tryDeleteLegacyDataFile(context: Context, uri: Uri): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return false
        val path = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media.DATA),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull().orEmpty()
        if (path.isBlank()) return false
        val file = File(path)
        val removed = !file.exists() || runCatching { file.delete() }.getOrDefault(false)
        if (removed) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
        return removed
    }

    internal fun resolveDirectFile(localUri: String, explicitFilePath: String): File? {
        if (explicitFilePath.isNotBlank()) return File(explicitFilePath)
        if (localUri.startsWith("file://", ignoreCase = true)) {
            val androidPath = runCatching { Uri.parse(localUri)?.path }.getOrNull()
            if (!androidPath.isNullOrBlank()) return File(androidPath)
            val jvmPath = runCatching { java.net.URI(localUri).path }.getOrNull()
            if (!jvmPath.isNullOrBlank()) return File(jvmPath)
        }
        if (localUri.startsWith("/")) return File(localUri)
        return null
    }

    internal fun deleteDirectFileAndAdjacentLrc(localUri: String, explicitFilePath: String): Boolean {
        val file = resolveDirectFile(localUri, explicitFilePath) ?: return false
        val removed = !file.exists() || runCatching { file.delete() }.getOrDefault(false)
        if (removed) {
            val stem = file.absolutePath.substringBeforeLast('.')
            if (stem.isNotBlank()) {
                runCatching { File("$stem.lrc").takeIf { it.isFile }?.delete() }
            }
        }
        return removed
    }

    private fun cleanupSidecarLyrics(context: Context, song: Song) {
        val filePath = song.extra["file_path"].orEmpty().trim()
        if (filePath.isNotBlank()) {
            val stem = filePath.substringBeforeLast('.')
            if (stem.isNotBlank()) {
                runCatching { File("$stem.lrc").takeIf { it.isFile }?.delete() }
            }
        }
        val displayName = song.extra["display_name"].orEmpty().trim()
        if (displayName.isNotBlank()) {
            val stem = displayName.substringBeforeLast('.')
            if (stem.isNotBlank()) {
                val appDirs = listOfNotNull(
                    context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { File(it, "GoMusicDL") },
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { File(it, "GoMusicDL") },
                )
                appDirs.forEach { dir ->
                    runCatching { File(dir, "$stem.lrc").takeIf { it.isFile }?.delete() }
                }
            }
        }
    }
}
