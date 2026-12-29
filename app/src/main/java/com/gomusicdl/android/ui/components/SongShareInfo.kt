package com.gomusicdl.android.ui.components

import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song

/** Only these display fields and a rebuilt public page may leave the app. */
internal data class SongShareInfo(
    val title: String,
    val artist: String,
    val platform: String,
    val url: String?,
    val duration: String,
) {
    val text: String get() = listOfNotNull("《$title》 · $artist", url).joinToString("\n")

    companion object {
        // A playlist can put a private feed URL or local file path into a title field.
        private val privateData = Regex(
            """(?i)(?:[a-z][a-z0-9+.-]*://|www\.|(?:^|[\s(])[/\\]\S|[a-z]:[/\\]|(?:token|cookie|secret|password|authorization|session|key|auth|sign)\s*[:=])""",
        )
        private val spaces = Regex("""[\p{Cc}\s\u2028\u2029\u202a-\u202e\u2066-\u2069]+""")

        private fun clean(value: String, fallback: String): String {
            if (value.length > 1024) return fallback
            val line = value.replace(spaces, " ").trim()
            if (line.isEmpty() || privateData.containsMatchIn(line)) return fallback
            return if (line.codePointCount(0, line.length) > 100)
                line.substring(0, line.offsetByCodePoints(0, 99)) + "…" else line
        }

        fun from(song: Song): SongShareInfo {
            val source = if (song.isLocal) MusicSource.LOCAL else MusicSource.fromId(song.source)
            return SongShareInfo(
                title = clean(song.name, "未命名歌曲"),
                artist = clean(song.artist, "未知歌手"),
                platform = source?.displayName ?: "Go Music",
                url = OfficialSongPage.from(song)?.url,
                duration = if (song.duration > 0) song.formatDuration() else "",
            )
        }
    }
}

internal enum class SongShareTarget(val label: String, val packages: List<String>, val feed: Boolean = false) {
    WECHAT("微信好友", listOf("com.tencent.mm")),
    QQ("QQ 好友", listOf("com.tencent.mobileqq", "com.tencent.tim")),
    MOMENTS("朋友圈", listOf("com.tencent.mm"), true),
    QZONE("QQ 动态", listOf("com.tencent.mobileqq", "com.qzone"), true);

    fun needsImage(info: SongShareInfo) = feed || info.url == null

    // Inspect the public SEND handlers provided by the installed app. Never guess a
    // private component or route a request for a public post to a private chat.
    fun matches(packageName: String, activity: String, displayName: String): Boolean {
        if (packageName !in packages) return false
        val name = "$activity $displayName".lowercase()
        val moments = listOf("timeline", "moments", "朋友圈", "動態時報").any(name::contains)
        val space = packageName == "com.qzone" ||
            listOf("qzone", "qq空间", "qq空間", "qq动态", "qq動態", "说说", "說說").any(name::contains)
        return when (this) {
            MOMENTS -> moments
            QZONE -> space
            WECHAT, QQ -> !moments && !space && listOf(
                "shareimgui", "jumpactivity", "发送给朋友", "傳送給朋友",
                "发送给好友", "傳送給好友", "send to chat", "send to friends",
            ).any(name::contains) && !name.contains("computer")
        }
    }
}
