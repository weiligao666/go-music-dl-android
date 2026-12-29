package com.gomusicdl.android.ui.components

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewModelScope
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.AppViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Composable
internal fun SaveAudioCopyButton(song: Song, vm: AppViewModel) {
    if (!song.isLocal) return
    val context = LocalContext.current.applicationContext
    val ui by vm.ui.collectAsState()
    val source = remember(song, ui.localSongs) { scannedCopySource(song, ui.localSongs) }
    val mime = source?.extra?.get("mime_type")?.takeIf { it.matches(Regex("audio/[a-zA-Z0-9.+_-]+")) }
        ?: when (source?.ext?.lowercase()) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "aac" -> "audio/aac"
            else -> "application/octet-stream"
        }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var copying by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(remember(mime) { ActivityResultContracts.CreateDocument(mime) }) { target ->
        val requested = pending
        pending = null
        val current = scannedCopySource(song, vm.ui.value.localSongs)
        when {
            target == null -> vm.showToast("已取消另存")
            current == null || current.localUri != requested -> vm.showToast("本地音频已变化，请重新扫描后再试")
            else -> {
                copying = true
                vm.viewModelScope.launch {
                    try {
                        withContext(Dispatchers.IO) { saveAudioCopy(context, current, target) }
                        vm.showToast("已另存音频副本")
                        vm.scanLocalMusic()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: SecurityException) {
                        vm.showToast("无法读写所选文件，请检查音频和存储权限")
                    } catch (_: IllegalArgumentException) {
                        vm.showToast("请选择与原音频不同的新建空文件")
                    } catch (_: Exception) {
                        vm.showToast("另存失败，请检查原文件、保存位置和剩余空间")
                    } finally {
                        copying = false
                    }
                }
            }
        }
    }
    TextButton(
        enabled = !copying && pending == null && !ui.isScanningLocal,
        onClick = {
            if (source == null) {
                vm.showToast("未在本地扫描结果中确认该音频，请重新扫描后再试")
            } else {
                pending = source.localUri
                try {
                    picker.launch(audioCopyName(source.extra.getValue("display_name")))
                } catch (_: Exception) {
                    pending = null
                    vm.showToast("无法打开系统文件选择器")
                }
            }
        },
    ) { Text(if (copying) "正在另存…" else "另存副本") }
}

private val mediaAudio = Regex("""content://media/external/audio/media/([1-9]\d{0,18})""")
private val privateExtensions = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg")

/** UI items can originate from imported playlists. Only trust data from the current device scan. */
internal fun scannedCopySource(song: Song, scanned: List<Song>): Song? {
    if (!song.isLocal || song.source != MusicSource.LOCAL.id) return null
    val local = scanned.firstOrNull {
        it.isLocal && it.uniqueKey == song.uniqueKey && it.localUri == song.localUri
    } ?: return null
    val name = local.extra["display_name"] ?: return null
    if (name.isBlank() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() }) return null
    val id = mediaAudio.matchEntire(local.localUri)?.groupValues?.get(1)?.toLongOrNull()
    if (id != null) return local.takeIf { it.id == "ms_$id" }
    if (!local.localUri.startsWith("file:///") || name.substringAfterLast('.').lowercase() !in privateExtensions) return null
    return local.takeIf { it.id == "file_$name" || it.id == "file_Download/$name" }
}

internal fun audioCopyName(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.take(dot) + " - 副本" + name.drop(dot) else "$name - 副本"
}

private fun openScannedAudio(context: Context, song: Song): ParcelFileDescriptor {
    val id = mediaAudio.matchEntire(song.localUri)?.groupValues?.get(1)?.toLongOrNull()
    if (id != null) {
        val uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
        return context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException()
    }
    // Build paths only from known app directories and the scanned leaf name, never from file_path.
    val name = song.extra.getValue("display_name")
    for (directory in listOf(Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS)) {
        val root = context.getExternalFilesDir(directory) ?: continue
        val folder = File(root, "GoMusicDL")
        val file = File(folder, name)
        if (Uri.fromFile(file).toString() != song.localUri) continue
        val allowed = File(root.canonicalFile, "GoMusicDL")
        if (file.canonicalFile != File(allowed, name) || !file.isFile) throw IOException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    throw IOException()
}

private suspend fun saveAudioCopy(context: Context, source: Song, target: Uri) {
    require(target.scheme == "content" && target.toString() != source.localUri && DocumentsContract.isDocumentUri(context, target))
    openScannedAudio(context, source).use { input ->
        val src = Os.fstat(input.fileDescriptor)
        if (!OsConstants.S_ISREG(src.st_mode) || src.st_size <= 0L) throw IOException()
        // "rw" opens without truncation. Different provider URIs can refer to the same file.
        val destination = context.contentResolver.openFileDescriptor(target, "rw") ?: throw IOException()
        destination.use { output ->
            val dst = Os.fstat(output.fileDescriptor)
            require(OsConstants.S_ISREG(dst.st_mode) && dst.st_size == 0L)
            require(src.st_dev != dst.st_dev || src.st_ino != dst.st_ino)
            try {
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = Os.read(input.fileDescriptor, buffer, 0, buffer.size)
                    if (count <= 0) break
                    var offset = 0
                    while (offset < count) {
                        val written = Os.write(output.fileDescriptor, buffer, offset, count - offset)
                        if (written <= 0) throw IOException()
                        offset += written
                    }
                    copied += count
                }
                if (copied != src.st_size) throw IOException()
            } catch (error: Exception) {
                // Roll back only this verified, initially empty destination. Never delete a source.
                runCatching { Os.ftruncate(output.fileDescriptor, 0L) }
                throw error
            }
        }
    }
}
