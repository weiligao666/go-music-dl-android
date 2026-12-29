package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.QRLoginResult
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.TopList
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class NeteaseProvider(initialCookie: String = "") : MusicProvider {
    override val source: MusicSource = MusicSource.NETEASE

    @Volatile
    private var cookie: String = enhanceCookie(initialCookie)

    override fun updateCookie(cookie: String) {
        this.cookie = enhanceCookie(cookie)
    }

    private fun enhanceCookie(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val map = HttpClientFactory.parseCookieMap(trimmed)
        if (map["os"].isNullOrBlank()) map["os"] = "pc"
        if (map["appver"].isNullOrBlank()) map["appver"] = "8.9.70"
        return HttpClientFactory.joinCookieMap(map)
    }

    private fun baseHeaders(): Map<String, String> = buildMap {
        put("Referer", REFERER)
        put("User-Agent", HttpClientFactory.UA_CHROME)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private fun hasMusicSession(): Boolean {
        val value = HttpClientFactory.parseCookieMap(cookie)["MUSIC_U"].orEmpty()
        return value.isNotBlank() && !value.equals("null", ignoreCase = true)
    }

    private fun postWeApi(url: String, payload: JSONObject, deadlineNs: Long? = null): JSONObject {
        val (params, encSecKey) = CryptoUtils.neteaseEncryptWeApi(payload.toString())
        return postApiForm(url, mapOf("params" to params, "encSecKey" to encSecKey), deadlineNs)
    }

    private fun postEApi(url: String, payload: JSONObject, deadlineNs: Long? = null): JSONObject {
        val encrypted = CryptoUtils.neteaseEncryptEApi(url, payload.toString())
        return postApiForm(url, mapOf("params" to encrypted), deadlineNs)
    }

    private fun postApiForm(url: String, fields: Map<String, String>, deadlineNs: Long?): JSONObject {
        val (text, _) = HttpClientFactory.postForm(
            url = url,
            formParams = fields,
            headers = baseHeaders(),
            randomIp = url != DOWNLOAD_EAPI && url != DOWNLOAD_WEAPI,
            deadlineNs = deadlineNs,
        )
        return JSONObject(text)
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val lim = limit.coerceIn(1, 50)
        val payload = JSONObject().apply {
            put("s", keyword)
            put("type", 1)
            put("offset", ((page - 1).coerceAtLeast(0)) * lim)
            put("limit", lim)
        }
        val resp = postEApi(SEARCH_API, payload)
        if (resp.optInt("code") != 200) return emptyList()
        val songsArr = resp.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val list = mutableListOf<Song>()
        songsArr.forEachObject { item ->
            parseTrackObject(item)?.let { list.add(it) }
        }
        return list
    }

    override suspend fun getSimilarSongs(songId: String, limit: Int): List<Song> {
        val id = songId.toLongOrNull()?.takeIf { it > 0 } ?: return emptyList()
        if (limit <= 0) return emptyList()
        val count = limit.coerceAtMost(50)
        val payload = JSONObject().put("songid", id).put("limit", count).put("offset", 0)
        val (params, encSecKey) = CryptoUtils.neteaseEncryptWeApi(payload.toString())
        val request = Request.Builder().url(SIMILAR_SONGS_API).apply {
            baseHeaders().forEach { (name, value) -> header(name, value) }
        }.post(FormBody.Builder().add("params", params).add("encSecKey", encSecKey).build()).build()
        return suspendCancellableCoroutine { continuation ->
            val call = similarSongsClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) return@use emptyList()
                            val body = JSONObject(it.body?.string().orEmpty())
                            if (body.optInt("code") != 200) return@use emptyList()
                            val songs = body.optJSONArray("songs") ?: return@use emptyList()
                            buildList {
                                for (i in 0 until minOf(songs.length(), count)) {
                                    val item = songs.optJSONObject(i) ?: continue
                                    if (!allowsSimilarTrack(item)) continue
                                    parseTrackObject(item)?.let(::add)
                                }
                            }
                        }
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    internal fun allowsSimilarTrack(item: JSONObject): Boolean {
        val privilege = item.optJSONObject("privilege")
        val fee = item.optInt("fee")
        val privilegeFee = privilege?.optInt("fee") ?: 0
        if (fee == 4 || privilegeFee == 4 || item.optInt("st") < 0 || (privilege?.optInt("st") ?: 0) < 0 ||
            item.optJSONObject("noCopyrightRcmd") != null
        ) return false
        // A session only admits a candidate. Playback still needs a full stream from the provider.
        return (fee != 1 && privilegeFee != 1) || hasMusicSession()
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        val lim = limit.coerceIn(1, 30)
        val payload = JSONObject().apply {
            put("s", keyword)
            put("type", 1000)
            put("offset", ((page - 1).coerceAtLeast(0)) * lim)
            put("limit", lim)
        }
        val resp = postEApi(SEARCH_API, payload)
        if (resp.optInt("code") != 200) return emptyList()
        val arr = resp.optJSONObject("result")?.optJSONArray("playlists") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        arr.forEachObject { item ->
            val id = item.optLong("id").takeIf { it > 0 }?.toString() ?: return@forEachObject
            out.add(
                Playlist(
                    id = id,
                    name = item.str("name"),
                    cover = item.str("coverImgUrl").ensureHttps(),
                    trackCount = item.optInt("trackCount"),
                    playCount = item.optLong("playCount"),
                    creator = item.optJSONObject("creator")?.str("nickname").orEmpty(),
                    description = item.str("description"),
                    source = source.id,
                    link = "https://music.163.com/#/playlist?id=$id",
                )
            )
        }
        return out
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> {
        val lim = limit.coerceIn(1, 30)
        val payload = JSONObject().apply {
            put("s", keyword)
            put("type", 10)
            put("offset", ((page - 1).coerceAtLeast(0)) * lim)
            put("limit", lim)
        }
        val resp = postEApi(SEARCH_API, payload)
        if (resp.optInt("code") != 200) return emptyList()
        val arr = resp.optJSONObject("result")?.optJSONArray("albums") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        arr.forEachObject { item ->
            val id = item.optLong("id").takeIf { it > 0 }?.toString() ?: return@forEachObject
            val artist = item.optJSONObject("artist")?.str("name").orEmpty()
            out.add(
                Playlist(
                    id = id,
                    name = item.str("name"),
                    cover = item.str("picUrl").ensureHttps(),
                    trackCount = item.optInt("size"),
                    creator = artist,
                    description = item.str("company"),
                    source = source.id,
                    link = "https://music.163.com/#/album?id=$id",
                    isAlbum = true,
                )
            )
        }
        return out
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val songId = song.extra["song_id"]?.ifBlank { null } ?: song.id
        val idNum = songId.toLongOrNull() ?: return null
        return selectStreamForQuality(
            quality,
            fetch = { level, deadline -> tryEApiUrl(idNum, level, deadline) },
            fallback = { deadline -> tryWeApiUrl(songId, quality, deadline) },
        )
    }

    internal fun selectStreamForQuality(
        quality: AudioQuality,
        nowNs: () -> Long = System::nanoTime,
        fetch: (level: String, deadlineNs: Long) -> ResolvedStream?,
        fallback: (deadlineNs: Long) -> ResolvedStream?,
    ): ResolvedStream? {
        val deadline = nowNs() + TimeUnit.MILLISECONDS.toNanos(MusicAggregator.RESOLVE_PROVIDER_TIMEOUT_MS - 500L)
        val checkIntermediate = quality == AudioQuality.AUTO && hasMusicSession()
        var previewFallback: ResolvedStream? = null
        for (level in levelsForQuality(quality)) {
            if (Thread.currentThread().isInterrupted || deadline - nowNs() <= 0L) return previewFallback
            if (previewFallback != null && !checkIntermediate && level != "standard") continue
            // Leave time for a standard-quality response when premium tiers only offer previews.
            val tierDeadline = if (checkIntermediate && level != "standard") {
                deadline - TimeUnit.SECONDS.toNanos(1)
            } else deadline
            if (tierDeadline - nowNs() <= 0L) continue
            val stream = fetch(level, tierDeadline) ?: continue
            if (!stream.isPreview) return stream
            if (previewFallback == null) previewFallback = stream
        }
        if (Thread.currentThread().isInterrupted || deadline - nowNs() <= 0L) return previewFallback
        val weApi = fallback(deadline)
        if (weApi != null && !weApi.isPreview) return weApi
        return previewFallback ?: weApi
    }

    private fun levelsForQuality(quality: AudioQuality): List<String> = when (quality) {
        AudioQuality.AUTO -> listOf("jymaster", "sky", "jyeffect", "hires", "lossless", "exhigh", "higher", "standard")
        AudioQuality.MASTER -> listOf("jymaster", "hires", "lossless", "exhigh", "standard")
        AudioQuality.SPATIAL -> listOf("sky", "jyeffect", "lossless", "exhigh", "standard")
        AudioQuality.ATMOS, AudioQuality.ATMOS_51 -> listOf("dolby", "lossless", "exhigh", "standard")
        AudioQuality.VIVID -> listOf("vivid", "lossless", "exhigh", "standard")
        AudioQuality.HIRES -> listOf("hires", "lossless", "exhigh", "standard")
        AudioQuality.LOSSLESS, AudioQuality.ULTRA -> listOf("lossless", "exhigh", "standard")
        AudioQuality.HIGH -> listOf("exhigh", "higher", "standard")
        AudioQuality.HIGHER -> listOf("higher", "standard")
        AudioQuality.STANDARD, AudioQuality.LOW, AudioQuality.PREVIEW -> listOf("standard")
    }

    private fun tryEApiUrl(songId: Long, level: String, deadlineNs: Long): ResolvedStream? {
        return try {
            val headerJson = if (level == "vivid") {
                """{"os":"android","appver":"9.5.61","osver":"","deviceId":"pyncm!","requestId":"12345678"}"""
            } else {
                """{"os":"pc","appver":"","osver":"","deviceId":"pyncm!","requestId":"12345678"}"""
            }
            val payload = JSONObject().apply {
                put("ids", JSONArray().put(songId))
                put("level", level)
                put("encodeType", if (level == "vivid") "mp3" else "flac")
                put("header", headerJson)
            }
            val resp = postEApi(DOWNLOAD_EAPI, payload, deadlineNs)
            val data = resp.optJSONArray("data")?.optJSONObject(0) ?: return null
            val url = data.str("url").ensureHttps()
            if (url.isEmpty()) return null
            val br = data.optInt("br")
            val size = data.optLong("size")
            val type = data.firstStr("type", "encodeType").lowercase()
            val ext = when {
                type in setOf("flac", "mp3", "m4a", "wav") -> type
                else -> inferExtFromUrl(url, if (br >= 700_000) "flac" else "mp3")
            }
            val freeTrial = data.optJSONObject("freeTrialInfo") != null
            ResolvedStream(
                url = url,
                ext = ext,
                bitrate = if (br > 1000) br / 1000 else br,
                size = size,
                headers = mapOf("Referer" to REFERER, "User-Agent" to HttpClientFactory.UA_CHROME),
                isPreview = freeTrial,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun tryWeApiUrl(songId: String, quality: AudioQuality, deadlineNs: Long): ResolvedStream? {
        return try {
            val br = when (quality) {
                AudioQuality.STANDARD, AudioQuality.LOW -> 128_000
                AudioQuality.HIGHER -> 192_000
                else -> 320_000
            }
            val payload = JSONObject().apply {
                put("ids", JSONArray().put(songId))
                put("br", br)
            }
            val resp = postWeApi(DOWNLOAD_WEAPI, payload, deadlineNs)
            val data = resp.optJSONArray("data")?.optJSONObject(0) ?: return null
            val url = data.str("url").ensureHttps()
            if (url.isEmpty()) return null
            val actualBr = data.optInt("br")
            val ext = inferExtFromUrl(url, "mp3")
            val freeTrial = data.optJSONObject("freeTrialInfo") != null
            ResolvedStream(
                url = url,
                ext = ext,
                bitrate = if (actualBr > 1000) actualBr / 1000 else actualBr,
                size = data.optLong("size"),
                headers = mapOf("Referer" to REFERER, "User-Agent" to HttpClientFactory.UA_CHROME),
                isPreview = freeTrial,
            )
        } catch (_: Exception) {
            null
        }
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val songId = song.extra["song_id"]?.ifBlank { null } ?: song.id
        val payload = JSONObject().apply {
            put("csrf_token", "")
            put("id", songId)
            put("lv", -1)
            put("tv", -1)
            put("rv", -1)
            put("yv", -1)
            put("ytv", -1)
            put("yrv", -1)
        }
        return parseLyrics(postWeApi(LYRIC_API, payload))
    }

    override fun getSongById(songId: String): Song? {
        return fetchSongsBatch(listOf(songId)).firstOrNull()
    }

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val payload = JSONObject().apply {
            put("id", playlistId)
            put("n", 0)
            put("csrf_token", "")
        }
        val resp = postWeApi(PLAYLIST_DETAIL_API, payload)
        if (resp.optInt("code") != 200) return null
        val pl = resp.optJSONObject("playlist") ?: return null
        val id = pl.optLong("id").toString()
        val playlist = Playlist(
            id = id,
            name = pl.str("name"),
            cover = pl.str("coverImgUrl").ensureHttps(),
            trackCount = pl.optInt("trackCount"),
            playCount = pl.optLong("playCount"),
            creator = pl.optJSONObject("creator")?.str("nickname").orEmpty(),
            description = pl.str("description"),
            source = source.id,
            link = "https://music.163.com/#/playlist?id=$id",
        )
        val trackIds = mutableListOf<String>()
        pl.optJSONArray("trackIds")?.forEachObject { t ->
            val tid = t.optLong("id")
            if (tid > 0) trackIds.add(tid.toString())
        }
        val songs = mutableListOf<Song>()
        val cappedIds = trackIds.take(500)
        for (chunk in cappedIds.chunked(200)) {
            songs.addAll(fetchSongsBatch(chunk))
        }
        return playlist to songs
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? {
        val resp = postWeApi("https://music.163.com/weapi/v1/album/$albumId", JSONObject().put("csrf_token", ""))
        if (resp.optInt("code") != 200) return null
        val al = resp.optJSONObject("album") ?: return null
        val id = al.optLong("id").toString()
        val artist = al.optJSONObject("artist")?.str("name").orEmpty().ifBlank {
            buildArtistNames(al.optJSONArray("artists"))
        }
        val album = Playlist(
            id = id,
            name = al.str("name"),
            cover = al.str("picUrl").ensureHttps(),
            trackCount = al.optInt("size"),
            creator = artist,
            description = al.firstStr("description", "briefDesc"),
            source = source.id,
            link = "https://music.163.com/#/album?id=$id",
            isAlbum = true,
        )
        val songs = mutableListOf<Song>()
        resp.optJSONArray("songs")?.forEachObject { item ->
            parseTrackObject(item)?.let { songs.add(it) }
        }
        return album to songs
    }

    private fun fetchSongsBatch(ids: List<String>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        val cArr = JSONArray()
        val idArr = JSONArray()
        ids.forEach { id ->
            cArr.put(JSONObject().put("id", id))
            idArr.put(id)
        }
        val payload = JSONObject().apply {
            put("c", cArr.toString())
            put("ids", idArr.toString())
        }
        val resp = postWeApi(SONG_DETAIL_API, payload)
        val songsArr = resp.optJSONArray("songs") ?: return emptyList()
        val privArr = resp.optJSONArray("privileges")
        val out = mutableListOf<Song>()
        for (i in 0 until songsArr.length()) {
            val item = songsArr.optJSONObject(i) ?: continue
            val priv = privArr?.optJSONObject(i)
            parseTrackObject(item, priv)?.let { out.add(it) }
        }
        return out
    }

    override fun getTopLists(): List<TopList> {
        val (text, _) = HttpClientFactory.postForm(
            url = TOPLIST_API,
            formParams = emptyMap(),
            headers = baseHeaders(),
            randomIp = true,
        )
        val resp = JSONObject(text)
        if (resp.optInt("code") != 200) return emptyList()
        val out = mutableListOf<TopList>()
        resp.optJSONArray("list")?.forEachObject { item ->
            val id = item.optLong("id").takeIf { it > 0 }?.toString() ?: return@forEachObject
            val name = item.str("name")
            if (name.isEmpty()) return@forEachObject
            out.add(
                TopList(
                    id = id,
                    name = name,
                    cover = item.str("coverImgUrl").ensureHttps(),
                    description = item.str("description"),
                    updateFrequency = item.str("updateFrequency"),
                    trackCount = item.optInt("trackCount"),
                    playCount = item.optLong("playCount"),
                    source = source.id,
                    link = "https://music.163.com/#/discover/toplist?id=$id",
                    group = if (item.str("ToplistType").isNotEmpty()) "官方榜" else "全球精选榜",
                )
            )
        }
        return out
    }

    override fun getTopListSongs(topListId: String, limit: Int): List<Song> {
        val detail = getPlaylistDetail(topListId) ?: return emptyList()
        return detail.second.take(limit).mapIndexed { idx, s ->
            s.copy(extra = s.extra + ("rank" to (idx + 1).toString()))
        }
    }

    override fun getPlaylistCategories(): List<PlaylistCategory> {
        val resp = postWeApi(CATEGORY_API, JSONObject().put("csrf_token", ""))
        if (resp.optInt("code") != 200) return emptyList()
        val groups = resp.optJSONObject("categories") ?: JSONObject()
        val out = mutableListOf(
            PlaylistCategory(id = "全部", name = "全部", group = "全部", source = source.id, hot = true)
        )
        resp.optJSONArray("sub")?.forEachObject { item ->
            val name = item.str("name")
            if (name.isEmpty()) return@forEachObject
            val catNum = item.optInt("category").toString()
            out.add(
                PlaylistCategory(
                    id = name,
                    name = name,
                    group = groups.str(catNum, "其他"),
                    source = source.id,
                    count = item.optInt("resourceCount"),
                    hot = item.optBoolean("hot"),
                )
            )
        }
        return out
    }

    override fun getCategoryPlaylists(categoryId: String, page: Int, limit: Int): List<Playlist> {
        val cat = categoryId.trim().ifEmpty { "全部" }
        val payload = JSONObject().apply {
            put("cat", cat)
            put("order", "hot")
            put("limit", limit.coerceIn(1, 50))
            put("offset", ((page.coerceAtLeast(1) - 1) * limit))
            put("total", page <= 1)
            put("csrf_token", "")
        }
        val resp = postWeApi(CATEGORY_PLAYLIST_API, payload)
        if (resp.optInt("code") != 200) return emptyList()
        val out = mutableListOf<Playlist>()
        resp.optJSONArray("playlists")?.forEachObject { item ->
            val id = item.optLong("id").takeIf { it > 0 }?.toString() ?: return@forEachObject
            out.add(
                Playlist(
                    id = id,
                    name = item.str("name"),
                    cover = item.str("coverImgUrl").ensureHttps(),
                    trackCount = item.optInt("trackCount"),
                    playCount = item.optLong("playCount"),
                    creator = item.optJSONObject("creator")?.str("nickname").orEmpty(),
                    description = item.str("description"),
                    source = source.id,
                    link = "https://music.163.com/#/playlist?id=$id",
                )
            )
        }
        return out
    }

    override fun getUserPlaylists(page: Int, limit: Int): List<Playlist> {
        if (cookie.isBlank()) return emptyList()
        val acct = postWeApi(USER_ACCOUNT_API, JSONObject().put("csrf_token", ""))
        val uid = acct.optJSONObject("profile")?.optLong("userId") ?: 0L
        if (uid <= 0L) return emptyList()
        val nickname = acct.optJSONObject("profile")?.str("nickname").orEmpty()
        val payload = JSONObject().apply {
            put("uid", uid)
            put("limit", limit.coerceIn(1, 100))
            put("offset", (page.coerceAtLeast(1) - 1) * limit)
            put("includeVideo", true)
            put("csrf_token", "")
        }
        val resp = postWeApi(USER_PLAYLIST_API, payload)
        if (resp.optInt("code") != 200) return emptyList()
        val out = mutableListOf<Playlist>()
        resp.optJSONArray("playlist")?.forEachObject { item ->
            val id = item.optLong("id").takeIf { it > 0 }?.toString() ?: return@forEachObject
            out.add(
                Playlist(
                    id = id,
                    name = item.str("name"),
                    cover = item.str("coverImgUrl").ensureHttps(),
                    trackCount = item.optInt("trackCount"),
                    playCount = item.optLong("playCount"),
                    creator = item.optJSONObject("creator")?.str("nickname")?.ifBlank { nickname } ?: nickname,
                    description = item.str("description"),
                    source = source.id,
                    link = "https://music.163.com/#/playlist?id=$id",
                )
            )
        }
        return out
    }

    override fun getUserListenStat(): PlatformListenStat {
        val nowMs = System.currentTimeMillis()
        if (cookie.isBlank() || HttpClientFactory.parseCookieMap(cookie)["MUSIC_U"].isNullOrBlank()) {
            return PlatformListenStat(
                sourceId = source.id,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.NEED_LOGIN,
                message = "未登录网易云账号，登录后可同步云端累计听歌时长",
            )
        }
        val acct = runCatching { postWeApi(USER_ACCOUNT_API, JSONObject().put("csrf_token", "")) }.getOrNull()
        val profile = acct?.optJSONObject("profile")
        val uid = profile?.optLong("userId") ?: 0L
        val nickname = profile?.str("nickname").orEmpty()
        if (uid <= 0L) {
            return PlatformListenStat(
                sourceId = source.id,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.NEED_LOGIN,
                message = "网易云登录态已失效，请重新登录后同步",
            )
        }
        val totalJson = runCatching { postWeApi(LISTEN_DATA_TOTAL_API, JSONObject().put("csrf_token", "")) }.getOrNull()
        val detailJson = runCatching { postWeApi("$USER_DETAIL_API/$uid", JSONObject().put("csrf_token", "")) }.getOrNull()
        val initialDuration = totalJson?.takeIf { it.optInt("code") == 200 }
            ?.optJSONObject("data")?.optLong("totalDuration", 0L) ?: 0L
        val yearReportJson = if (initialDuration <= 0L) {
            runCatching { postWeApi(LISTEN_DATA_YEAR_REPORT_API, JSONObject().put("csrf_token", "")) }.getOrNull()
        } else {
            null
        }
        return parseNeteaseListenStatJson(
            totalJson = totalJson,
            yearReportJson = yearReportJson,
            userDetailJson = detailJson,
            fallbackNickname = nickname,
            nowMs = nowMs,
        )
    }

    internal fun parseNeteaseListenStatJson(
        totalJson: JSONObject?,
        yearReportJson: JSONObject?,
        userDetailJson: JSONObject?,
        fallbackNickname: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): PlatformListenStat {
        val totalFromTotalApi = totalJson?.takeIf { it.optInt("code") == 200 }
            ?.optJSONObject("data")
            ?.optLong("totalDuration", 0L)
            ?.coerceAtLeast(0L)
            ?: 0L

        var totalFromYearApi = 0L
        if (yearReportJson != null && yearReportJson.optInt("code") == 200) {
            yearReportJson.optJSONObject("data")?.optJSONArray("yearItems")?.forEachObject { item ->
                totalFromYearApi += item.optLong("playDuration", 0L).coerceAtLeast(0L)
            }
        }

        val effectiveSyncedSec = if (totalFromTotalApi > 0L) totalFromTotalApi else totalFromYearApi
        val detailOk = userDetailJson != null && userDetailJson.optInt("code") == 200
        val listenSongs = if (detailOk) userDetailJson!!.optLong("listenSongs", 0L).coerceAtLeast(0L) else 0L
        val level = if (detailOk) userDetailJson!!.optInt("level", 0) else 0
        val nickname = (if (detailOk) userDetailJson!!.optJSONObject("profile")?.str("nickname").orEmpty() else "")
            .ifBlank { fallbackNickname }
        val levelText = if (level > 0) "Lv.$level" else ""

        return when {
            effectiveSyncedSec > 0L -> PlatformListenStat(
                sourceId = source.id,
                syncedSeconds = effectiveSyncedSec,
                listenSongsCount = listenSongs,
                levelText = levelText,
                accountName = nickname,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.SYNCED,
                message = if (totalFromTotalApi > 0L) "已同步网易云云端累计听歌时长" else "已按网易云历年听歌汇总同步时长",
            )
            detailOk && (listenSongs > 0L || level > 0) -> PlatformListenStat(
                sourceId = source.id,
                syncedSeconds = 0L,
                listenSongsCount = listenSongs,
                levelText = levelText,
                accountName = nickname,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.PARTIAL,
                message = "已识别账号（累计听歌 $listenSongs 首），但听歌足迹总时长接口未返回数据，可手动校准",
            )
            else -> PlatformListenStat(
                sourceId = source.id,
                accountName = nickname,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.ERROR,
                message = "网易云听歌时长拉取失败，请检查网络或重新登录后重试",
            )
        }
    }

    override fun createQrLogin(): QRLoginSession? {
        val (text, _) = HttpClientFactory.postForm(
            url = QR_KEY_API,
            formParams = mapOf("type" to "3"),
            headers = mapOf(
                "User-Agent" to QR_DESKTOP_UA,
                "Referer" to REFERER,
            ),
            randomIp = true,
        )
        val resp = JSONObject(text)
        val key = resp.str("unikey")
        if (resp.optInt("code") != 200 || key.isEmpty()) return null
        return QRLoginSession(
            source = source.id,
            key = key,
            qrContentUrl = "https://music.163.com/login?codekey=${HttpClientFactory.urlEncode(key)}",
            expiresAtSec = System.currentTimeMillis() / 1000L + 300L,
        )
    }

    override fun checkQrLogin(key: String): QRLoginResult? {
        val (text, setCookies) = HttpClientFactory.postForm(
            url = QR_CHECK_API,
            formParams = mapOf("key" to key.trim(), "type" to "3"),
            headers = mapOf(
                "User-Agent" to QR_DESKTOP_UA,
                "Referer" to REFERER,
            ),
            randomIp = true,
        )
        val resp = JSONObject(text)
        val code = resp.optInt("code")
        val status = when (code) {
            800 -> QRLoginStatus.EXPIRED
            801 -> QRLoginStatus.WAITING
            802 -> QRLoginStatus.SCANNED
            803 -> QRLoginStatus.SUCCESS
            else -> QRLoginStatus.FAILED
        }
        var rawCookie = ""
        if (status == QRLoginStatus.SUCCESS) {
            rawCookie = resp.str("cookie").ifBlank {
                HttpClientFactory.joinCookieMap(HttpClientFactory.parseSetCookieHeaders(setCookies))
            }
            if (rawCookie.isNotBlank()) updateCookie(rawCookie)
        }
        return QRLoginResult(
            source = source.id,
            key = key,
            status = status,
            message = resp.str("message").ifBlank { status.label },
            cookie = rawCookie,
        )
    }

    private fun parseTrackObject(item: JSONObject, externalPriv: JSONObject? = null): Song? {
        val id = item.optLong("id").takeIf { it > 0 }?.toString() ?: return null
        val name = item.str("name")
        if (name.isEmpty()) return null
        val artist = buildArtistNames(item.optJSONArray("ar") ?: item.optJSONArray("artists"))
        val alObj = item.optJSONObject("al") ?: item.optJSONObject("album")
        val album = alObj?.str("name").orEmpty()
        val albumId = alObj?.optLong("id")?.takeIf { it > 0 }?.toString().orEmpty()
        val cover = alObj?.str("picUrl").orEmpty().ensureHttps()
        val dt = item.optInt("dt").takeIf { it > 0 } ?: item.optInt("duration")
        val duration = dt / 1000
        val priv = externalPriv ?: item.optJSONObject("privilege")
        val fee = item.optInt("fee", priv?.optInt("fee") ?: 0)
        val sqSize = item.optJSONObject("sq")?.optLong("size") ?: 0L
        val hSize = item.optJSONObject("h")?.optLong("size") ?: 0L
        val mSize = item.optJSONObject("m")?.optLong("size") ?: 0L
        val lSize = item.optJSONObject("l")?.optLong("size") ?: 0L
        val (size, bitrate, ext) = when {
            sqSize > 0 -> Triple(sqSize, if (duration > 0) ((sqSize * 8) / 1000 / duration).toInt() else 900, "flac")
            hSize > 0 -> Triple(hSize, 320, "mp3")
            mSize > 0 -> Triple(mSize, 192, "mp3")
            else -> Triple(lSize, 128, "mp3")
        }
        return Song(
            id = id,
            name = name,
            artist = artist,
            album = album,
            albumId = albumId,
            duration = duration,
            size = size,
            bitrate = bitrate,
            source = source.id,
            ext = ext,
            cover = cover,
            link = "https://music.163.com/#/song?id=$id",
            extra = mapOf("song_id" to id, "album_id" to albumId),
            isVip = fee == 1,
        )
    }

    private fun buildArtistNames(arr: JSONArray?): String {
        if (arr == null) return ""
        val names = mutableListOf<String>()
        arr.forEachObject { ar ->
            val n = ar.str("name")
            if (n.isNotEmpty()) names.add(n)
        }
        return names.joinToString(" / ")
    }

    companion object {
        internal fun parseLyrics(response: JSONObject): ParsedLyrics {
            if (response.optInt("code") != 200) return ParsedLyrics()
            fun raw(name: String) = response.optJSONObject(name)?.str("lyric").orEmpty()
            fun captions(name: String) = LyricParser.parseAuto(raw(name)).lines
            val lrc = LyricParser.parseMusic(raw("lrc"))
            val plain = lrc.lines.takeIf { lrc.isTimed }.orEmpty()
            val words = LyricParser.parseAuto(raw("yrc")).lines
            if (plain.isEmpty() && words.isEmpty()) return lrc
            val combined = LyricAlignment.combine(
                words, plain, captions("tlyric"), captions("romalrc"), captions("ytlrc"), captions("yromalrc"),
            )
            return LyricParser.mergeTracks(combined)
        }

        private const val REFERER = "https://music.163.com/"
        private const val SEARCH_API = "https://interface3.music.163.com/eapi/cloudsearch/pc"
        private const val SIMILAR_SONGS_API = "https://music.163.com/weapi/v1/discovery/simiSong"
        private val similarSongsClient by lazy {
            HttpClientFactory.client.newBuilder()
                .callTimeout(6, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .build()
        }
        private const val DOWNLOAD_EAPI = "https://interface3.music.163.com/eapi/song/enhance/player/url/v1"
        private const val DOWNLOAD_WEAPI = "https://music.163.com/weapi/song/enhance/player/url"
        private const val SONG_DETAIL_API = "https://music.163.com/weapi/v3/song/detail"
        private const val PLAYLIST_DETAIL_API = "https://music.163.com/weapi/v3/playlist/detail"
        private const val LYRIC_API = "https://music.163.com/weapi/song/lyric"
        private const val TOPLIST_API = "https://music.163.com/api/toplist"
        private const val CATEGORY_API = "https://music.163.com/weapi/playlist/catalogue"
        private const val CATEGORY_PLAYLIST_API = "https://music.163.com/weapi/playlist/list"
        private const val USER_ACCOUNT_API = "https://music.163.com/weapi/nuser/account/get"
        private const val USER_DETAIL_API = "https://music.163.com/weapi/v1/user/detail"
        private const val LISTEN_DATA_TOTAL_API = "https://music.163.com/weapi/content/activity/listen/data/total"
        private const val LISTEN_DATA_YEAR_REPORT_API = "https://music.163.com/weapi/content/activity/listen/data/year/report"
        private const val USER_PLAYLIST_API = "https://music.163.com/weapi/user/playlist"
        private const val QR_KEY_API = "https://interface.music.163.com/api/login/qrcode/unikey"
        private const val QR_CHECK_API = "https://interface.music.163.com/api/login/qrcode/client/login"
        private const val QR_DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Safari/537.36 Chrome/91.0.4472.164 NeteaseMusicDesktop/3.0.18.203152"
    }
}
