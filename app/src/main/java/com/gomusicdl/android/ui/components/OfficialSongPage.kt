package com.gomusicdl.android.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.AppViewModel
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder

/** Public pages are rebuilt from identifiers. Never forward stream URLs or imported parameters. */
internal class OfficialSongPage private constructor(val source: MusicSource, val url: String) {
    val label: String get() = "在${if (source == MusicSource.PODCAST) "Apple 播客" else source.displayName}打开"

    fun open(context: Context, vm: AppViewModel) {
        val opened = launch { packageName ->
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(packageName)
            try {
                context.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        if (opened) {
            vm.pauseForExternalPlayback(source.id)
        } else {
            Toast.makeText(context, "无法打开歌曲详情页，请检查浏览器或平台应用", Toast.LENGTH_SHORT).show()
        }
    }

    /** A successful handoff says nothing about playback or credit on the destination platform. */
    internal fun launch(tryOpen: (String?) -> Boolean): Boolean {
        val packages = when (source) {
            MusicSource.NETEASE -> listOf("com.netease.cloudmusic")
            MusicSource.QQ -> listOf("com.tencent.qqmusic")
            MusicSource.KUGOU -> listOf("com.kugou.android", "com.kugou.android.lite")
            MusicSource.BILIBILI -> listOf("tv.danmaku.bili")
            else -> emptyList()
        }
        return packages.any(tryOpen) || tryOpen(null)
    }

    companion object {
        private val numeric = Regex("[1-9][0-9]{0,19}")
        private val token = Regex("[A-Za-z0-9_-]{1,64}")
        private val hash = Regex("[A-Fa-f0-9]{32}")
        private val video = Regex("""(BV[A-Za-z0-9]{10})(?:\|[0-9]{1,20})?""")
        private val migu = Regex("""([A-Za-z0-9]{1,32})(?:\|2\|[A-Za-z0-9_-]{1,16})?""")
        private val fiveSing = Regex("""([1-9][0-9]{0,19})\|(yc|fc|bz)""")
        private val joox = Regex("""[A-Za-z0-9_+$=-]{1,128}""")
        private val region = Regex("[a-z]{2}")
        private val jooxRegions = setOf("hk", "mo", "th", "my", "id", "sg")

        private fun jooxRegion(song: Song): String {
            song.extra["country"]?.lowercase()?.takeIf { it in jooxRegions }?.let { return it }
            val page = song.link.toHttpUrlOrNull() ?: return "hk"
            val parts = page.pathSegments
            return if (page.host in setOf("www.joox.com", "joox.com") && parts.size == 3 &&
                parts[0] in jooxRegions && parts[1] in setOf("single", "song") && parts[2] == song.id
            ) parts[0] else "hk"
        }
        private val episodePage = Regex(
            """https://podcasts\.apple\.com/([a-z]{2})/podcast/(?:[^/?#]+/)?id([1-9][0-9]{0,19})\?([^#]+)""",
        )

        fun from(song: Song): OfficialSongPage? {
            if (song.isLocal || song.id.isBlank()) return null
            val source = MusicSource.fromId(song.source) ?: return null
            val id = song.id
            val url = when (source) {
                MusicSource.NETEASE -> id.takeIf(numeric::matches)?.let { "https://music.163.com/#/song?id=$it" }
                MusicSource.QQ -> id.takeIf(token::matches)?.let { "https://y.qq.com/n/ryqq/songDetail/$it" }
                MusicSource.KUGOU -> id.takeIf(hash::matches)?.let { "https://www.kugou.com/song/#hash=$it" }
                MusicSource.KUWO -> id.takeIf(numeric::matches)?.let { "https://www.kuwo.cn/play_detail/$it" }
                MusicSource.MIGU -> migu.matchEntire(id)?.let { "https://music.migu.cn/v3/music/song/${it.groupValues[1]}" }
                MusicSource.BILIBILI -> video.matchEntire(id)?.let {
                    val page = song.extra["page"]?.toIntOrNull()?.takeIf { p -> p > 0 }
                    "https://www.bilibili.com/video/${it.groupValues[1]}" + (page?.let { p -> "?p=$p" } ?: "")
                }
                MusicSource.SODA -> id.takeIf(numeric::matches)?.let { "https://www.qishui.com/track/$it" }
                MusicSource.FIVESING -> fiveSing.matchEntire(id)?.let {
                    val (number, type) = it.destructured
                    "https://5sing.kugou.com/$type/$number.html"
                }
                MusicSource.QIANQIAN -> id.takeIf(token::matches)?.let { "https://music.91q.com/song/$it" }
                MusicSource.JAMENDO -> id.takeIf(numeric::matches)?.let { "https://www.jamendo.com/track/$it" }
                MusicSource.JOOX -> id.takeIf(joox::matches)?.let {
                    "https://www.joox.com/${jooxRegion(song)}/single/${URLEncoder.encode(it, "UTF-8")}"
                }
                MusicSource.APPLE -> {
                    val country = song.extra["country"]?.lowercase()?.takeIf(region::matches) ?: return null
                    if (!numeric.matches(id)) return null
                    if (numeric.matches(song.albumId)) "https://music.apple.com/$country/album/${song.albumId}?i=$id"
                    else "https://music.apple.com/$country/song/$id"
                }
                MusicSource.PODCAST -> {
                    if (!numeric.matches(id)) return null
                    val (country, showId, query) = episodePage.matchEntire(song.link)?.destructured ?: return null
                    if ("i=$id" !in query.split('&')) return null
                    "https://podcasts.apple.com/$country/podcast/id$showId?i=$id"
                }
                MusicSource.LOCAL -> null
            } ?: return null
            return OfficialSongPage(source, url)
        }
    }
}
