package com.gomusicdl.android.engine

import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.Song
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** Only accept public catalogue identifiers. Never use a pasted URL as the HTTP destination. */
internal data class CollectionRef(val source: MusicSource, val id: String, val album: Boolean = false) {
    fun page(): String? = when (source) {
        MusicSource.APPLE -> if (if (album) appleAlbum.matches(id) else apple.matches(id)) {
            val kind = if (album) "album" else "playlist"
            "https://music.apple.com/${id.substringBefore('|')}/$kind/${id.substringAfter('|')}"
        } else null
        MusicSource.FIVESING -> if (five.matches(id)) {
            val kind = if (album) "zj" else "dj"
            "https://5sing.kugou.com/${id.substringBefore('|')}/$kind/${id.substringAfter('|')}.html"
        } else null
        MusicSource.JOOX -> if (joox.matches(id)) {
            val kind = if (album) "album" else "playlist"
            "https://www.joox.com/${id.substringBefore('|')}/$kind/${HttpClientFactory.urlEncode(id.substringAfter('|'))}"
        } else null
        MusicSource.JAMENDO -> if (id.toLongOrNull()?.takeIf { it > 0 }?.toString() == id) {
            "https://www.jamendo.com/${if (album) "album" else "playlist"}/$id"
        } else null
        else -> null
    }

    companion object {
        private val apple = Regex("""[a-z]{2}\|pl\.[A-Za-z0-9_-]{4,128}""")
        private val appleAlbum = Regex("""[a-z]{2}\|[1-9][0-9]{0,17}""")
        private val five = Regex("""[A-Za-z0-9_-]{1,48}\|[a-fA-F0-9]{24}""")
        private val joox = Regex("""[a-z]{2,5}\|[A-Za-z0-9_+=-]{1,128}""")

        fun parse(link: String): CollectionRef? {
            val url = link.toHttpUrlOrNull() ?: return null
            val p = url.pathSegments.filter(String::isNotBlank)
            val last = p.lastOrNull() ?: return null
            val ref = when (url.host) {
                "music.apple.com" -> {
                    if (p.size !in 3..4 || p[1] !in setOf("playlist", "album") || "i" in url.queryParameterNames) return null
                    CollectionRef(MusicSource.APPLE, "${p[0].lowercase()}|$last", p[1] == "album")
                }
                "www.joox.com", "joox.com" -> {
                    if (p.size != 3 || p[1] !in setOf("album", "playlist")) return null
                    CollectionRef(MusicSource.JOOX, "${p[0].lowercase()}|$last", p[1] == "album")
                }
                "5sing.kugou.com" -> {
                    val mobile = p.size == 4 && p[0] == "m" && p[1] == "space"
                    if (!mobile && p.size != 3) return null
                    val kind = p[p.lastIndex - 1]
                    if (kind != "dj" && kind != "zj") return null
                    val key = last.removeSuffix(".html")
                    val owner = if (mobile) key.substringBeforeLast('-', "") else p[0]
                    val id = if (mobile) key.substringAfterLast('-') else key
                    CollectionRef(MusicSource.FIVESING, "$owner|$id", kind == "zj")
                }
                "www.jamendo.com", "jamendo.com" -> {
                    val i = if (p[0].matches(Regex("[a-zA-Z]{2}"))) 1 else 0
                    if (p.size !in (i+2)..(i+3) || p[i] !in listOf("playlist", "album")) return null
                    CollectionRef(MusicSource.JAMENDO, p.getOrNull(i+1) ?: return null, p[i] == "album")
                }
                else -> return null
            }
            return ref.takeIf { it.page() != null }
        }
    }
}

internal object PublicCollections {
    private val anchors = Regex("""(?is)<a\b[^>]*?\bhref\s*=\s*["']([^"']+)["'][^>]*>([^<]{1,400})</a>""")
    private val scripts = Regex("""(?is)<script\b([^>]{1,500})>(.*?)</script>""")
    private val title = Regex("""(?is)<title>([^<]+)</title>""")

    /** The catalogue lists are bounded public pages, not a full-text index. */
    fun list(html: String, source: MusicSource, query: String, limit: Int, offset: Int = 0): List<Playlist> =
        anchors.findAll(html).mapNotNull { match ->
            val link = match.groupValues[1]
            val absolute = when {
                link.startsWith("//") -> "https:$link"
                link.startsWith("/") && source == MusicSource.FIVESING -> "https://5sing.kugou.com$link"
                link.startsWith("/") && source == MusicSource.APPLE -> "https://music.apple.com$link"
                else -> link
            }
            val ref = CollectionRef.parse(absolute) ?: return@mapNotNull null
            if (ref.source != source || ref.album) return@mapNotNull null
            val name = HttpClientFactory.htmlUnescape(match.groupValues[2]).trim()
            if (name.isEmpty() || !name.contains(query.trim(), ignoreCase = true)) return@mapNotNull null
            Playlist(ref.id, name, source = source.id, link = ref.page().orEmpty())
        }.distinctBy { it.id }.drop(offset.coerceAtLeast(0)).take(limit.coerceIn(0, 30)).toList()

    private val fiveCurrentPage = Regex("""(?i)<a\b[^>]*class=["']curr["'][^>]*data-page=["'](\d+)["']""")

    fun fiveSingList(html: String, query: String, limit: Int, page: Int): List<Playlist> {
        val current = fiveCurrentPage.find(html)?.groupValues?.get(1)?.toIntOrNull()
        if ((current ?: 1) != page) return emptyList()
        return list(html, MusicSource.FIVESING, query, limit)
    }

    fun detail(ref: CollectionRef): Pair<Playlist, List<Song>>? {
        val url = ref.page() ?: return null
        val html = HttpClientFactory.getString(url)
        return when (ref.source) {
            MusicSource.APPLE -> applePlaylist(ref, html)
            MusicSource.FIVESING -> fiveSing(ref, html)
            MusicSource.JOOX -> joox(ref, html)
            else -> null
        }
    }

    fun applePlaylist(ref: CollectionRef, html: String): Pair<Playlist, List<Song>>? {
        val country = ref.id.substringBefore('|')
        val playlistId = ref.id.substringAfter('|')
        val data = scripts.findAll(html).firstOrNull { "serialized-server-data" in it.groupValues[1] }
            ?.groupValues?.get(2)?.let(::parseJsonObjectOrNull)?.optJSONArray("data")?.optJSONObject(0) ?: return null
        val pageId = data.optJSONObject("intent")?.optJSONObject("contentDescriptor")
            ?.optJSONObject("identifiers")?.str("storeAdamID")
        if (pageId != playlistId) return null
        val schema = scripts.findAll(html).firstOrNull { "schema:music-playlist" in it.groupValues[1] }
            ?.groupValues?.get(2)?.let(::parseJsonObjectOrNull)
        val covers = mutableMapOf<String, String>()
        schema?.optJSONArray("track")?.forEachObject {
            val key = it.str("url").substringAfterLast('/').substringBefore('?')
            covers[key] = it.optJSONObject("audio")?.str("thumbnailUrl").orEmpty().ensureHttps()
        }
        val songs = mutableListOf<Song>()
        data.optJSONObject("data")?.optJSONArray("sections")?.forEachObject { section ->
            if (section.str("itemKind") != "trackLockup") return@forEachObject
            val parentId = section.optJSONObject("containerContentDescriptor")
                ?.optJSONObject("identifiers")?.str("storeAdamID").orEmpty()
            if (parentId.isNotEmpty() && parentId != playlistId) return@forEachObject
            section.optJSONArray("items")?.forEachObject item@{ track ->
                val descriptor = track.optJSONObject("contentDescriptor") ?: return@item
                val id = descriptor.optJSONObject("identifiers")?.str("storeAdamID") ?: return@item
                val name = track.str("title")
                if ((id.toLongOrNull() ?: 0) <= 0 || name.isBlank() || descriptor.str("kind", "song") != "song" ||
                    track.optBoolean("isDisabled")
                ) return@item
                val album = track.optJSONArray("tertiaryLinks")?.optJSONObject(0)
                val albumId = album?.optJSONObject("segue")?.optJSONObject("destination")
                    ?.optJSONObject("contentDescriptor")?.optJSONObject("identifiers")?.str("storeAdamID").orEmpty()
                songs += Song(
                    id, name, track.str("artistName").ifBlank {
                        track.optJSONArray("subtitleLinks")?.optJSONObject(0)?.str("title").orEmpty()
                    }, album = album?.str("title").orEmpty(), albumId = albumId,
                    duration = track.optInt("duration") / 1000, source = MusicSource.APPLE.id,
                    ext = "m4a", cover = covers[id].orEmpty(),
                    link = "https://music.apple.com/$country/song/$id", extra = mapOf("country" to country),
                )
            }
        }
        if (songs.isEmpty()) return null
        val name = schema?.str("name").orEmpty().ifBlank { pageTitle(html).substringBefore(" - ") }
        return Playlist(
            ref.id, name, trackCount = schema?.optInt("numTracks")?.takeIf { it > 0 } ?: songs.size,
            creator = schema?.optJSONObject("author")?.str("name").orEmpty(),
            cover = songs.first().cover, source = ref.source.id, link = ref.page().orEmpty(),
        ) to songs
    }

    private val fiveSong = Regex("""(?i)(?:(?:https?:)?//5sing\.kugou\.com)?/(yc|fc|bz)/(\d+)\.html""")
    private val fiveBody = Regex("""(?is)<ul\b[^>]*\bdj_songitems\b[^>]*>(.*?)</ul>""")
    private val fivePlaylistId = Regex("""(?i)\bvar\s+GdID\s*=\s*["']([^"']+)["']""")
    private val fiveAlbumId = Regex("""(?is)\bvar\s+pageData\s*=\s*\{\s*id\s*:\s*["']([^"']+)["']""")

    fun fiveSing(ref: CollectionRef, html: String): Pair<Playlist, List<Song>>? {
        val playlistId = fivePlaylistId.find(html)?.groupValues?.get(1)
        val albumId = fiveAlbumId.find(html)?.groupValues?.get(1)
        val expected = ref.id.substringAfter('|')
        if (playlistId != null && (ref.album || !playlistId.equals(expected, true))) return null
        if (albumId != null && (!ref.album || !albumId.equals(expected, true))) return null
        val body = fiveBody.find(html)?.groupValues?.get(1) ?: if (playlistId == null) html else return null
        val songs = mutableListOf<Song>()
        val metadata = pageTitle(html).substringBefore(" - 5sing")
        val creator = metadata.substringAfterLast(" - ", "").removeSuffix("的歌单").removeSuffix("的专辑")
        val rows = anchors.findAll(body).toList()
        rows.forEachIndexed { i, a ->
            val (kind, number) = fiveSong.matchEntire(a.groupValues[1])?.destructured ?: return@forEachIndexed
            if ((number.toLongOrNull() ?: 0) <= 0) return@forEachIndexed
            val type = kind.lowercase()
            val name = HttpClientFactory.htmlUnescape(a.groupValues[2]).trim()
            val next = rows.getOrNull(i+1)
            val artist = next?.takeIf { "s_soner" in body.substring(a.range.last, it.range.first).take(400) }
                ?.let { HttpClientFactory.htmlUnescape(it.groupValues[2]).trim() }.orEmpty()
            if (name.isNotBlank() && (artist.isNotBlank() || ref.album)) {
                songs += Song("$number|$type", name, artist.ifBlank { creator }, source = MusicSource.FIVESING.id,
                    link = "https://5sing.kugou.com/$type/$number.html", ext = "mp3",
                    extra = mapOf("songid" to number, "songtype" to type))
            }
        }
        val distinct = songs.distinctBy { it.id }.ifEmpty { return null }
        return Playlist(ref.id, metadata.substringBefore(" - "), creator = creator, trackCount = distinct.size,
            source = ref.source.id, isAlbum = ref.album, link = ref.page().orEmpty()) to distinct
    }

    private fun pageTitle(html: String) = HttpClientFactory.htmlUnescape(title.find(html)?.groupValues?.get(1).orEmpty()).trim()

    fun joox(ref: CollectionRef, html: String): Pair<Playlist, List<Song>>? {
        val songs = mutableListOf<Song>()
        val ld = scripts.findAll(html).filter { "application/ld+json" in it.groupValues[1] }
            .mapNotNull { parseJsonObjectOrNull(it.groupValues[2]) }
            .firstOrNull {
                it.str("@type") == (if (ref.album) "MusicAlbum" else "MusicPlaylist") &&
                    CollectionRef.parse(it.str("url")) == ref
            } ?: return null
        val tracks = ld.optJSONArray("track") ?: ld.optJSONObject("track")?.optJSONArray("itemListElement") ?: return null
        tracks.forEachObject { entry ->
            val song = entry.optJSONObject("item") ?: entry
            val id = jooxSongId(song.str("url")) ?: return@forEachObject
            if (song.str("name").isBlank() || song.str("@type", "MusicRecording") != "MusicRecording") return@forEachObject
            songs += Song(id, song.str("name"), song.optJSONObject("byArtist")?.str("name").orEmpty(),
                album = if (ref.album) ld.str("name") else "", albumId = if (ref.album) ref.id.substringAfter('|') else "",
                source = ref.source.id, link = song.str("url"), extra = mapOf("songid" to id))
        }
        if (songs.isEmpty()) return null
        val distinct = songs.distinctBy { it.id }
        return Playlist(ref.id, ld.str("name"), source = ref.source.id, isAlbum = ref.album,
            trackCount = distinct.size, link = ref.page().orEmpty()) to distinct
    }

    private val jooxId = Regex("[A-Za-z0-9_+=-]{1,128}")
    fun validJooxId(id: String) = jooxId.matches(id)

    fun jooxSongId(link: String): String? {
        val url = link.toHttpUrlOrNull() ?: return null
        if (url.host !in setOf("joox.com", "www.joox.com")) return null
        val p = url.pathSegments
        if (p.size !in 2..3 || p[p.lastIndex-1] !in listOf("single", "song")) return null
        return p.last().takeIf(::validJooxId)
    }
}
