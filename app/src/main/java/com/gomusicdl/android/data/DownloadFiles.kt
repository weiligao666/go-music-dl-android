package com.gomusicdl.android.data

import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import java.io.File
import java.io.IOException
import java.util.UUID

/** Keep samples separate even after a retry, account change, or clearing download history. */
internal object DownloadFiles {
    const val PREVIEW_WARNING = "当前为试听片段"
    private const val PREVIEW_SUFFIX = " [试听]"
    private const val FULL_SUFFIX = " [完整版]"
    private val previewStem = Regex("""\[试听\](?:\s*\(\d+\))?$""")

    fun isPreviewStem(stem: String): Boolean = previewStem.containsMatchIn(stem)

    fun partName(taskId: String, preview: Boolean): String =
        if (preview) "$taskId.preview.part" else "$taskId.full.part"

    fun markerFor(part: File): File = File(part.path + ".source")

    /** The same task may now resolve to a different recording or encoding after login/retry. */
    fun preparePart(part: File, song: Song, stream: ResolvedStream) {
        val identity = listOf(
            song.uniqueKey, stream.ext.lowercase(), stream.bitrate, stream.size,
            stream.isPreview, stream.encryptedMode,
        ).joinToString("\u0000")
        // Never persist expiring URLs, request headers or credentials in the checkpoint.
        val expected = UUID.nameUUIDFromBytes(identity.toByteArray()).toString()
        val marker = markerFor(part)
        if (marker.isFile && marker.readText() == expected) return
        // Unmarked checkpoints predate source validation. Only restart the selected partial file.
        if (part.exists() && !part.delete()) throw IOException("无法重置旧下载断点")
        marker.writeText(expected)
    }

    fun outputStem(base: String, preview: Boolean, tasks: List<DownloadTask>): String {
        if (preview) return base + PREVIEW_SUFFIX
        // Older versions wrote a sample under the ordinary file name. Never overwrite that file.
        val hasLegacySample = tasks.any {
            it.isPreview && it.status.isPlayable &&
                it.savedPath.substringAfterLast('/').substringBeforeLast('.').equals(base, ignoreCase = true)
        }
        return if (hasLegacySample || isPreviewStem(base)) base + FULL_SUFFIX else base
    }

    fun fullStems(base: String): List<String> = buildList {
        add(base + FULL_SUFFIX)
        if (!isPreviewStem(base)) add(base)
    }

    // MediaStore may return the same primary storage row through either collection alias.
    private fun identity(uri: String): String =
        uri.replace("content://media/external_primary/", "content://media/external/")

    fun previewUris(tasks: List<DownloadTask>): Set<String> = tasks.asSequence()
        .filter { it.isPreview && it.status.isPlayable && it.savedUri.isNotBlank() }
        .mapTo(hashSetOf()) { identity(it.savedUri) }

    fun isPreviewUri(uri: String, previewUris: Set<String>): Boolean = identity(uri) in previewUris

    /** Older SKIPPED rows can point at a previously saved sample without carrying its warning. */
    fun markPreviewAliases(tasks: List<DownloadTask>): List<DownloadTask> {
        val uris = previewUris(tasks)
        if (uris.isEmpty()) return tasks
        return tasks.map {
            if (!it.isPreview && it.status.isPlayable && isPreviewUri(it.savedUri, uris)) {
                it.copy(isPreview = true)
            } else it
        }
    }
}
