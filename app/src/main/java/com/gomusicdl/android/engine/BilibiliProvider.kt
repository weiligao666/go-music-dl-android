package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.QRLoginResult
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import org.json.JSONArray
import org.json.JSONObject

class BilibiliProvider(initialCookie: String = "") : MusicProvider {
    override val source: MusicSource = MusicSource.BILIBILI

    @Volatile
    private var userCookie: String = initialCookie.trim()

    @Volatile
    private var dynamicGuestCookie: String = ""

    // The same public metadata can be requested by both collection tabs and the detail view.
    private val views = TimedLruCache<String, JSONObject>(maxEntries = 8, ttlMs = 60_000L)
    @Volatile private var viewGeneration = 0L

    override fun updateCookie(cookie: String) {
        this.userCookie = cookie.trim()
        viewGeneration++
        views.clear()
    }

    private fun hasSessData(): Boolean =
        userCookie.contains("SESSDATA=") && !userCookie.contains("SESSDATA=your_sessdata")

    private fun guestSearchCookie(): String {
        if (dynamicGuestCookie.isNotBlank()) return dynamicGuestCookie
        val fresh = runCatching {
            val raw = HttpClientFactory.getString(
                "https://api.bilibili.com/x/frontend/finger/spi",
                headers = mapOf(
                    "User-Agent" to HttpClientFactory.UA_CHROME,
                    "Referer" to "https://www.bilibili.com/",
                ),
            )
            val data = JSONObject(raw).optJSONObject("data")
            val b3 = data?.str("b_3").orEmpty()
            val b4 = data?.str("b_4").orEmpty()
            when {
                b3.isNotEmpty() && b4.isNotEmpty() -> "buvid3=$b3; buvid4=$b4;"
                b3.isNotEmpty() -> "buvid3=$b3;"
                else -> ""
            }
        }.getOrDefault("")
        if (fresh.isNotBlank()) {
            dynamicGuestCookie = fresh
            return fresh
        }
        return FALLBACK_SEARCH_COOKIE
    }

    private fun searchHeaders(): Map<String, String> = mapOf(
        "User-Agent" to HttpClientFactory.UA_CHROME,
        "Referer" to "https://www.bilibili.com/",
        "Cookie" to userCookie.ifBlank { guestSearchCookie() },
    )

    private fun playHeaders(includeCookie: Boolean): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_CHROME)
        put("Referer", "https://www.bilibili.com/")
        if (includeCookie && userCookie.isNotBlank()) {
            put("Cookie", userCookie)
        }
    }

    private fun searchVideos(keyword: String, limit: Int, page: Int): JSONArray {
        if (keyword.isBlank() || limit <= 0) return JSONArray()
        val q = HttpClientFactory.urlEncode(keyword)
        val url = "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=$q&page=${page.coerceAtLeast(1)}&page_size=${limit.coerceIn(1, 20)}"
        val text = try {
            HttpClientFactory.getString(url, headers = searchHeaders())
        } catch (e: Exception) {
            // Reset guest buvid once on anti-bot 412 and retry
            dynamicGuestCookie = ""
            HttpClientFactory.getString(url, headers = searchHeaders())
        }
        return JSONObject(text).optJSONObject("data")?.optJSONArray("result") ?: JSONArray()
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val arr = searchVideos(keyword, limit, page)
        val songs = mutableListOf<Song>()
        arr.forEachObject { item ->
            val bvid = item.str("bvid")
            if (bvid.isEmpty()) return@forEachObject
            val title = HttpClientFactory.stripHtmlTags(item.str("title"))
            val author = item.str("author")
            val cover = item.str("pic").ensureHttps()
            val duration = parseBiliDuration(item.str("duration"))
            songs.add(
                Song(
                    id = bvid,
                    name = title,
                    artist = author,
                    album = bvid,
                    duration = duration,
                    bitrate = 192,
                    source = source.id,
                    ext = "m4a",
                    cover = cover,
                    link = "https://www.bilibili.com/video/$bvid?p=1",
                    extra = mapOf("bvid" to bvid, "page" to "1"),
                )
            )
        }
        return songs
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> =
        collectionsFromSearch(searchVideos(keyword, limit, page), limit, ::metadataFor)

    // Both entry points lead to real video collections, never fabricated music albums.
    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> =
        searchPlaylists(keyword, limit, page)

    internal fun collectionsFromSearch(
        results: JSONArray,
        limit: Int,
        inspect: (String) -> JSONObject?,
    ): List<Playlist> {
        if (limit <= 0) return emptyList()
        // Hints only affect probe order. A title or a count alone never proves a collection.
        val candidates = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .filter { BVID.matches(it.str("bvid")) }
            .sortedByDescending { item ->
                when {
                    item.optLong("season_id") > 0 || item.optJSONObject("ugc_season") != null ||
                        item.optInt("videos") > 1 || item.optInt("page_count") > 1 -> 2
                    COLLECTION_HINT.containsMatchIn(item.str("title")) -> 1
                    else -> 0
                }
            }
            .map { it.str("bvid") }.distinct().take(MAX_VIEW_PROBES)
        val found = linkedMapOf<String, Playlist>()
        for (id in candidates) {
            if (Thread.currentThread().isInterrupted || found.size >= limit) break
            val data = inspect(id) ?: continue
            val result = collectionFromView(id, data)?.first ?: continue
            val key = result.extra["season_id"]?.let { "season:$it" } ?: id
            found.putIfAbsent(key, result)
        }
        return found.values.toList()
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val bvid = song.extra["bvid"]?.ifBlank { null } ?: song.id.substringBefore('|')
        if (bvid.isBlank()) return null
        var cid = song.extra["cid"]?.ifBlank { null }
            ?: song.id.substringAfter('|', "").ifBlank { null }
        if (cid.isNullOrBlank()) {
            cid = fetchFirstCid(bvid) ?: return null
        }

        val hasSess = hasSessData()
        val data = fetchPlayUrlData(bvid, cid, useLoginCookie = hasSess)
            ?: (if (hasSess) fetchPlayUrlData(bvid, cid, useLoginCookie = false) else null)
            ?: return null
        val dash = data.optJSONObject("dash")
        val candidates = mutableListOf<Triple<Int, String, List<String>>>() // (bitrateKbps, ext, urls)
        if (dash != null) {
            dash.optJSONObject("flac")?.optJSONObject("audio")?.let { flacAudio ->
                val urls = extractCandidateUrls(flacAudio)
                if (urls.isNotEmpty()) candidates.add(Triple(1500, "flac", urls))
            }

            dash.optJSONObject("dolby")?.optJSONArray("audio")?.forEachObject { a ->
                val urls = extractCandidateUrls(a)
                if (urls.isNotEmpty()) candidates.add(Triple(640, "m4a", urls))
            }
            dash.optJSONArray("audio")?.forEachObject { a ->
                val urls = extractCandidateUrls(a)
                if (urls.isEmpty()) return@forEachObject
                val id = a.optInt("id")
                val br = when (id) {
                    30280 -> 192
                    30232 -> 132
                    30216 -> 64
                    else -> (a.optInt("bandwidth") / 1000).coerceAtLeast(64)
                }
                candidates.add(Triple(br, "m4a", urls))
            }
        }
        val picked = when (quality) {
            AudioQuality.LOW -> candidates.minByOrNull { it.first }
            AudioQuality.STANDARD -> candidates.filter { it.first <= 140 }.maxByOrNull { it.first } ?: candidates.minByOrNull { it.first }
            else -> candidates.maxByOrNull { it.first }
        }
        if (picked != null) {
            return ResolvedStream(
                url = picked.third.first(),
                ext = picked.second,
                bitrate = picked.first,
                headers = mapOf("Referer" to "https://www.bilibili.com/", "User-Agent" to HttpClientFactory.UA_CHROME),
                backupUrls = picked.third.drop(1),
            )
        }
        val durlObj = data.optJSONArray("durl")?.optJSONObject(0)
        val durlList = durlObj?.let { extractDurlUrls(it) }.orEmpty()
        if (durlList.isNotEmpty()) {
            return ResolvedStream(
                url = durlList.first(),
                ext = "mp4",
                bitrate = 128,
                headers = mapOf("Referer" to "https://www.bilibili.com/", "User-Agent" to HttpClientFactory.UA_CHROME),
                backupUrls = durlList.drop(1),
            )
        }
        return null
    }

    internal fun extractCandidateUrls(obj: JSONObject): List<String> = buildList {
        val base = obj.firstStr("baseUrl", "base_url")
        if (base.startsWith("http")) add(base)
        for (key in listOf("backupUrl", "backup_url")) {
            val arr = obj.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val u = arr.optString(i).trim()
                if (u.startsWith("http") && u !in this) add(u)
            }
        }
    }

    private fun extractDurlUrls(obj: JSONObject): List<String> = buildList {
        val primary = obj.str("url")
        if (primary.startsWith("http")) add(primary)
        val backups = obj.optJSONArray("backup_url")
        if (backups != null) {
            for (i in 0 until backups.length()) {
                val u = backups.optString(i).trim()
                if (u.startsWith("http") && u !in this) add(u)
            }
        }
    }

    private fun metadataFor(bvid: String): JSONObject? {
        if (!BVID.matches(bvid)) return null
        val key = "$viewGeneration:$bvid"
        views.get(key)?.let { return it }
        val data = fetchViewData(bvid) ?: return null
        if (data.str("bvid", bvid) != bvid) return null
        views.put(key, data)
        return data
    }

    override fun getSongById(songId: String): Song? {
        val bvid = songId.substringBefore('?').substringBefore('|')
        return songFromView(songId, metadataFor(bvid) ?: return null)
    }

    internal fun songFromView(songId: String, data: JSONObject): Song? {
        val id = songId.substringBefore('?')
        val bvid = id.substringBefore('|')
        if (!BVID.matches(bvid) || data.str("bvid", bvid) != bvid) return null
        val cid = if ('|' in id) {
            id.substringAfter('|').toLongOrNull()?.takeIf { it > 0 } ?: return null
        } else null
        val part = PAGE_PARAM.find(songId)?.groupValues?.get(1)
        val page = part?.let { it.toIntOrNull()?.takeIf { number -> number > 0 } ?: return null }
        // Never substitute P1 when a requested CID or page has disappeared.
        return pageSongs(bvid, data).firstOrNull {
            (cid == null || it.extra["cid"] == cid.toString()) &&
                (page == null || it.extra["page"] == page.toString())
        }
    }

    private fun pageSongs(bvid: String, data: JSONObject): List<Song> {
        val pages = data.optJSONArray("pages")
        val count = pages?.length() ?: 0
        val title = data.str("title")
        val owner = data.optJSONObject("owner")?.str("name").orEmpty()
        val cover = data.str("pic").ensureHttps()
        val season = data.optJSONObject("ugc_season")
        return (0 until count.coerceAtLeast(1)).mapNotNull { index ->
            val record = (if (count == 0) data else pages?.optJSONObject(index)) ?: return@mapNotNull null
            val cid = record.optLong("cid").takeIf { it > 0 } ?: return@mapNotNull null
            val page = record.optInt("page").takeIf { it > 0 } ?: (index + 1)
            val part = record.str("part")
            val name = if (count > 1 && part.isNotBlank() && part != title) "$title - $part" else title
            videoSong(
                bvid, cid, page, name, owner, cover,
                duration = record.optInt("duration", if (count <= 1) data.optInt("duration") else 0),
                album = season?.str("title").orEmpty().ifBlank { title },
                albumId = if (count > 1 || season != null) bvid else "",
            )
        }.distinctBy { it.uniqueKey }
    }

    private fun videoSong(
        bvid: String, cid: Long, page: Int, title: String, owner: String, cover: String,
        duration: Int, album: String, albumId: String,
    ) = Song(
        id = "$bvid|$cid",
        name = title,
        artist = owner,
        album = album,
        albumId = albumId,
        duration = duration.coerceAtLeast(0),
        source = source.id,
        ext = "m4a",
        cover = cover,
        link = "https://www.bilibili.com/video/$bvid?p=$page",
        extra = mapOf("bvid" to bvid, "cid" to cid.toString(), "page" to page.toString()),
    )

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val bvid = playlistId.substringBefore('?').substringBefore('|')
        return collectionFromView(bvid, metadataFor(bvid) ?: return null)
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? = getPlaylistDetail(albumId)

    internal fun collectionFromView(bvid: String, data: JSONObject): Pair<Playlist, List<Song>>? {
        if (!BVID.matches(bvid) || data.str("bvid", bvid) != bvid) return null
        val owner = data.optJSONObject("owner")?.str("name").orEmpty()
        val rootTitle = data.str("title")
        val rootCover = data.str("pic").ensureHttps()
        val season = data.optJSONObject("ugc_season")
        val seasonTitle = season?.str("title").orEmpty().ifBlank { rootTitle }
        val seasonCover = season?.str("cover").orEmpty().ensureHttps().ifBlank { rootCover }
        val pages = pageSongs(bvid, data)
        val episodes = linkedMapOf<String, Song>()
        season?.optJSONArray("sections")?.forEachObject { section ->
            section.optJSONArray("episodes")?.forEachObject episode@{ ep ->
                val arc = ep.optJSONObject("arc")
                val video = ep.str("bvid").ifBlank { arc?.str("bvid").orEmpty() }
                if (!BVID.matches(video)) return@episode
                val part = ep.optJSONObject("page")
                val cid = ep.optLong("cid").takeIf { it > 0 }
                    ?: part?.optLong("cid")?.takeIf { it > 0 }
                    ?: arc?.optLong("cid")?.takeIf { it > 0 }
                    ?: return@episode
                val title = ep.str("title").ifBlank { arc?.str("title").orEmpty() }
                if (title.isBlank()) return@episode
                val page = part?.optInt("page")?.takeIf { it > 0 }
                    ?: ep.optInt("page").takeIf { it > 0 }
                    ?: pages.firstOrNull { it.id == "$video|$cid" }?.extra?.get("page")?.toIntOrNull()
                    ?: 1
                val track = videoSong(
                    video, cid, page, title, owner,
                    cover = ep.str("cover").ifBlank { arc?.str("pic").orEmpty() }.ensureHttps().ifBlank { seasonCover },
                    duration = part?.optInt("duration")?.takeIf { it > 0 }
                        ?: ep.optInt("duration").takeIf { it > 0 } ?: arc?.optInt("duration") ?: 0,
                    album = seasonTitle, albumId = bvid,
                )
                episodes.putIfAbsent(track.uniqueKey, track)
            }
        }
        val isSeason = episodes.size > 1
        val songs = if (isSeason) episodes.values.toList() else pages
        if (songs.size < 2) return null
        return Playlist(
            id = bvid,
            name = if (isSeason) "视频合集 · $seasonTitle" else "分 P · $rootTitle",
            cover = if (isSeason) seasonCover else rootCover,
            trackCount = songs.size,
            creator = owner,
            description = if (isSeason) season?.str("intro").orEmpty() else data.str("desc"),
            source = source.id,
            link = "https://www.bilibili.com/video/$bvid",
            extra = buildMap {
                put("collection_kind", if (isSeason) "season" else "pages")
                if (isSeason) season?.optLong("id")?.takeIf { it > 0 }?.let { put("season_id", it.toString()) }
            },
        ) to songs
    }

    override fun createQrLogin(): QRLoginSession? {
        val text = HttpClientFactory.getString(
            "https://passport.bilibili.com/x/passport-login/web/qrcode/generate",
            headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME, "Referer" to "https://www.bilibili.com/"),
            randomIp = true,
        )
        val data = JSONObject(text).optJSONObject("data") ?: return null
        val key = data.str("qrcode_key")
        val url = data.str("url")
        if (key.isEmpty() || url.isEmpty()) return null
        return QRLoginSession(
            source = source.id,
            key = key,
            qrContentUrl = url,
            expiresAtSec = System.currentTimeMillis() / 1000L + 180L,
        )
    }

    override fun checkQrLogin(key: String): QRLoginResult? {
        val resp = HttpClientFactory.getResponse(
            "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=${HttpClientFactory.urlEncode(key.trim())}",
            headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME, "Referer" to "https://www.bilibili.com/"),
        )
        resp.use { r ->
            val bodyStr = r.body?.string().orEmpty()
            val data = JSONObject(bodyStr).optJSONObject("data") ?: JSONObject()
            val code = data.optInt("code", -1)
            val status = when (code) {
                0 -> QRLoginStatus.SUCCESS
                86038 -> QRLoginStatus.EXPIRED
                86090 -> QRLoginStatus.SCANNED
                86101 -> QRLoginStatus.WAITING
                else -> QRLoginStatus.FAILED
            }
            var rawCookie = ""
            if (status == QRLoginStatus.SUCCESS) {
                val cookies = HttpClientFactory.parseSetCookieHeaders(r.headers("Set-Cookie"))
                rawCookie = HttpClientFactory.joinCookieMap(cookies)
                if (rawCookie.isNotBlank()) updateCookie(rawCookie)
            }
            return QRLoginResult(source.id, key, status, data.str("message").ifBlank { status.label }, rawCookie)
        }
    }

    private fun fetchPlayUrlData(bvid: String, cid: String, useLoginCookie: Boolean): JSONObject? {
        return try {
            val playUrl = "https://api.bilibili.com/x/player/playurl?fnval=4048&qn=127&fourk=1&bvid=$bvid&cid=$cid"
            JSONObject(HttpClientFactory.getString(playUrl, headers = playHeaders(includeCookie = useLoginCookie)))
                .optJSONObject("data")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchViewData(bvid: String): JSONObject? {
        return try {
            val text = HttpClientFactory.getString(
                "https://api.bilibili.com/x/web-interface/view?bvid=$bvid",
                headers = playHeaders(includeCookie = hasSessData()),
            )
            JSONObject(text).optJSONObject("data")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFirstCid(bvid: String): String? {
        val data = fetchViewData(bvid) ?: return null
        val cid = data.optJSONArray("pages")?.optJSONObject(0)?.optLong("cid") ?: data.optLong("cid")
        return cid.takeIf { it > 0 }?.toString()
    }

    private fun parseBiliDuration(raw: String): Int {
        val parts = raw.split(":")
        return when (parts.size) {
            2 -> (parts[0].toIntOrNull() ?: 0) * 60 + (parts[1].toIntOrNull() ?: 0)
            3 -> (parts[0].toIntOrNull() ?: 0) * 3600 + (parts[1].toIntOrNull() ?: 0) * 60 + (parts[2].toIntOrNull() ?: 0)
            else -> raw.toIntOrNull() ?: 0
        }
    }

    companion object {
        private const val MAX_VIEW_PROBES = 2
        private val BVID = Regex("BV[A-Za-z0-9]{10}")
        private val PAGE_PARAM = Regex("""[?&]p=([^&#]*)""")
        private val COLLECTION_HINT = Regex("""合集|分\s*P|多\s*P|全\s*\d+\s*[集P]""", RegexOption.IGNORE_CASE)
        private const val FALLBACK_SEARCH_COOKIE = "buvid3=2E109C72-251F-3827-FA8E-921FA0D7EC5291319infoc;"
    }
}
