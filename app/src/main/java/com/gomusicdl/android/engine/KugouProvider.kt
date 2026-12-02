package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.QRLoginResult
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.TopList
import org.json.JSONObject
import java.util.UUID

class KugouProvider(initialCookie: String = "") : MusicProvider {
    override val source: MusicSource = MusicSource.KUGOU

    @Volatile
    private var cookie: String = initialCookie.trim()

    override fun updateCookie(cookie: String) {
        this.cookie = cookie.trim()
    }

    private fun mobileHeaders(): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_MOBILE_KUGOU)
        put("Referer", "http://m.kugou.com")
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private fun pcHeaders(): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_CHROME)
        put("Referer", "https://www.kugou.com/")
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val q = HttpClientFactory.urlEncode(keyword)
        val p = page.coerceAtLeast(1)
        val url = "http://songsearch.kugou.com/song_search_v2?keyword=$q&platform=WebFilter&format=json&page=$p&pagesize=${limit.coerceIn(1, 30)}&userid=-1&clientver=&tag=em&filter=2&iscorrection=1&privilege_filter=0&_=${System.currentTimeMillis()}"
        val text = HttpClientFactory.getString(
            url,
            headers = mapOf("User-Agent" to HttpClientFactory.UA_ANDROID_SEARCH),
            randomIp = true,
        )
        val lists = JSONObject(text).optJSONObject("data")?.optJSONArray("lists") ?: return emptyList()
        val songs = mutableListOf<Song>()
        lists.forEachObject { item ->
            val fileHash = item.str("FileHash")
            val hqHash = item.str("HQFileHash")
            val sqHash = item.str("SQFileHash")
            val resHash = item.str("ResFileHash")
            val bestHash = listOf(sqHash, hqHash, fileHash, resHash).firstOrNull { it.length == 32 } ?: return@forEachObject
            val duration = item.optInt("Duration")
            val sqSize = item.optLong("SQFileSize")
            val hqSize = item.optLong("HQFileSize")
            val fileSize = item.optLong("FileSize")
            val (size, bitrate, ext) = when {
                sqSize > 0 && sqHash.isNotEmpty() -> Triple(sqSize, if (duration > 0) ((sqSize * 8) / 1000 / duration).toInt() else 900, "flac")
                hqSize > 0 && hqHash.isNotEmpty() -> Triple(hqSize, 320, "mp3")
                else -> Triple(fileSize, 128, "mp3")
            }
            val cover = item.str("Image").replace("{size}", "240").ensureHttps()
            val albumAudioId = item.firstStr("MixSongID", "ID")
            val audioId = item.str("Audioid")
            val albumId = item.str("AlbumID")
            val priv = item.optInt("Privilege")
            songs.add(
                Song(
                    id = bestHash,
                    name = HttpClientFactory.stripHtmlTags(item.str("SongName")),
                    artist = HttpClientFactory.stripHtmlTags(item.str("SingerName")),
                    album = HttpClientFactory.stripHtmlTags(item.str("AlbumName")),
                    albumId = albumId,
                    duration = duration,
                    size = size,
                    bitrate = bitrate,
                    source = source.id,
                    ext = ext,
                    cover = cover,
                    link = "https://www.kugou.com/song/#hash=$bestHash",
                    extra = buildMap {
                        put("hash", bestHash)
                        if (fileHash.isNotEmpty()) put("file_hash", fileHash)
                        if (hqHash.isNotEmpty()) put("hq_hash", hqHash)
                        if (sqHash.isNotEmpty()) put("sq_hash", sqHash)
                        if (resHash.isNotEmpty()) put("res_hash", resHash)
                        if (albumAudioId.isNotEmpty()) put("album_audio_id", albumAudioId)
                        if (audioId.isNotEmpty()) put("audio_id", audioId)
                        if (albumId.isNotEmpty()) put("album_id", albumId)
                        put("privilege", priv.toString())
                    },
                    isVip = priv == 10 || priv == 8,
                )
            )
        }
        return songs
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        val q = HttpClientFactory.urlEncode(keyword)
        val url = "http://mobilecdn.kugou.com/api/v3/search/special?format=json&keyword=$q&page=${page.coerceAtLeast(1)}&pagesize=${limit.coerceIn(1, 20)}"
        val text = HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true)
        val arr = JSONObject(text).optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        arr.forEachObject { item ->
            val id = item.optLong("specialid").takeIf { it > 0 }?.toString() ?: return@forEachObject
            out.add(
                Playlist(
                    id = id,
                    name = HttpClientFactory.stripHtmlTags(item.str("specialname")),
                    cover = item.str("imgurl").replace("{size}", "400").ensureHttps(),
                    trackCount = item.optInt("songcount"),
                    playCount = item.optLong("playcount"),
                    creator = item.str("nickname"),
                    description = item.str("intro"),
                    source = source.id,
                    link = "https://www.kugou.com/yy/special/single/$id.html",
                )
            )
        }
        return out
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> {
        val q = HttpClientFactory.urlEncode(keyword)
        val url = "http://mobilecdn.kugou.com/api/v3/search/album?format=json&keyword=$q&page=${page.coerceAtLeast(1)}&pagesize=${limit.coerceIn(1, 20)}"
        val text = HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true)
        val arr = JSONObject(text).optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        arr.forEachObject { item ->
            val id = item.optLong("albumid").takeIf { it > 0 }?.toString() ?: return@forEachObject
            out.add(
                Playlist(
                    id = id,
                    name = HttpClientFactory.stripHtmlTags(item.str("albumname")),
                    cover = item.str("imgurl").replace("{size}", "400").ensureHttps(),
                    trackCount = item.optInt("songcount"),
                    creator = item.str("singername"),
                    description = item.str("intro"),
                    source = source.id,
                    link = "https://www.kugou.com/album/$id.html",
                    isAlbum = true,
                )
            )
        }
        return out
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val cookieMap = HttpClientFactory.parseCookieMap(cookie)
        val hashes = candidateHashes(song, quality)

        // 1. Try Android Lite v5 API if logged in with token + userid + KUGOU_API_MID
        val hasAppCookie = !cookieMap["token"].isNullOrBlank() &&
            !cookieMap["userid"].isNullOrBlank() &&
            cookieMap["userid"] != "0" &&
            !cookieMap["KUGOU_API_MID"].isNullOrBlank()
        if (hasAppCookie) {
            val v5Qualities = when (quality) {
                AudioQuality.AUTO, AudioQuality.MASTER, AudioQuality.HIRES -> listOf("high", "flac", "320", "128")
                AudioQuality.LOSSLESS -> listOf("flac", "320", "128")
                AudioQuality.HIGH -> listOf("320", "128")
                else -> listOf("128")
            }
            for (h in hashes) {
                for (qStr in v5Qualities) {
                    val stream = tryFetchV5Url(song, h, qStr, cookieMap)
                    if (stream != null) return stream
                }
            }
        }

        // 2. Try tracker CDN v2 endpoints (works for many tracks & VIP cookies)
        for (h in hashes) {
            val stream = tryFetchTrackerUrl(h)
            if (stream != null) return stream
        }

        // 3. Fallback: mobile getSongInfo.php (free tracks / standard quality)
        val fallbackHashes = listOfNotNull(
            song.extra["file_hash"]?.ifBlank { null },
            song.extra["hq_hash"]?.ifBlank { null },
            song.extra["hash"]?.ifBlank { null },
            song.id.ifBlank { null },
        ).distinct()
        for (h in fallbackHashes) {
            val stream = tryFetchMobilePlayInfo(h)
            if (stream != null) return stream
        }
        return null
    }

    private fun candidateHashes(song: Song, quality: AudioQuality): List<String> {
        val res = song.extra["res_hash"]?.ifBlank { null }
        val sq = song.extra["sq_hash"]?.ifBlank { null }
        val hq = song.extra["hq_hash"]?.ifBlank { null }
        val std = song.extra["file_hash"]?.ifBlank { null }
        val primary = song.extra["hash"]?.ifBlank { null } ?: song.id.ifBlank { null }
        val ordered = when (quality) {
            AudioQuality.AUTO, AudioQuality.MASTER, AudioQuality.HIRES -> listOfNotNull(res, sq, hq, primary, std)
            AudioQuality.LOSSLESS -> listOfNotNull(sq, hq, primary, std)
            AudioQuality.HIGH -> listOfNotNull(hq, primary, std)
            else -> listOfNotNull(std, primary, hq)
        }
        return ordered.map { it.lowercase() }.filter { it.length == 32 }.distinct()
    }

    private fun tryFetchV5Url(song: Song, hash: String, quality: String, cookieMap: Map<String, String>): ResolvedStream? {
        return try {
            val token = cookieMap["token"] ?: return null
            val userId = cookieMap["userid"] ?: return null
            val mid = cookieMap["KUGOU_API_MID"] ?: return null
            val dfid = cookieMap["dfid"]?.ifBlank { "-" } ?: "-"
            val clientTime = (System.currentTimeMillis() / 1000L).toString()
            val albumId = song.extra["album_id"]?.ifBlank { null } ?: song.albumId.ifBlank { "0" }
            val albumAudioId = song.extra["album_audio_id"]?.ifBlank { null }
                ?: song.extra["audio_id"]?.ifBlank { null } ?: "0"
            val params = linkedMapOf(
                "dfid" to dfid,
                "mid" to mid,
                "uuid" to "-",
                "appid" to LITE_APP_ID,
                "clientver" to LITE_VER,
                "clienttime" to clientTime,
                "token" to token,
                "userid" to userId,
                "album_id" to albumId,
                "area_code" to "1",
                "hash" to hash,
                "ssa_flag" to "is_fromtrack",
                "version" to "11436",
                "page_id" to "967177915",
                "quality" to quality,
                "album_audio_id" to albumAudioId,
                "behavior" to "play",
                "pid" to "411",
                "cmd" to "26",
                "pidversion" to "3001",
                "IsFreePart" to "0",
                "ppage_id" to "356753938,823673182,967485191",
                "cdnBackup" to "1",
                "kcard" to "0",
                "module" to "",
                "key" to CryptoUtils.md5Hex(hash + CryptoUtils.KUGOU_LITE_KEY + LITE_APP_ID + mid + userId),
            )
            params["signature"] = CryptoUtils.kugouSignAndroid(params)
            val query = params.entries.joinToString("&") { "${it.key}=${HttpClientFactory.urlEncode(it.value)}" }
            val text = HttpClientFactory.getString(
                "https://gateway.kugou.com/v5/url?$query",
                headers = mapOf(
                    "User-Agent" to ANDROID_LITE_UA,
                    "x-router" to "trackercdn.kugou.com",
                    "dfid" to dfid,
                    "clienttime" to clientTime,
                    "mid" to mid,
                    "kg-rc" to "1",
                    "kg-thash" to "5d816a0",
                    "kg-rec" to "1",
                    "kg-rf" to "B9EDA08A64250DEFFBCADDEE00F8F25F",
                    "Cookie" to cookie,
                ),
                randomIp = true,
            )
            val obj = JSONObject(text)
            val urlArr = obj.optJSONArray("url")
            val url = urlArr?.optString(0)?.takeIf { it.startsWith("http") }
                ?: obj.str("url").takeIf { it.startsWith("http") }
                ?: return null
            val ext = obj.firstStr("extName", "extname", "fileType").lowercase().ifEmpty { inferExtFromUrl(url, "mp3") }
            val br = obj.optInt("bitRate").takeIf { it > 0 } ?: obj.optInt("bitrate")
            ResolvedStream(
                url = url,
                ext = ext,
                bitrate = if (br > 10000) br / 1000 else br,
                size = obj.optLong("fileSize").takeIf { it > 0 } ?: obj.optLong("filesize"),
                headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun tryFetchTrackerUrl(hash: String): ResolvedStream? {
        val urls = listOf(
            "https://trackercdn.kugou.com/i/v2/?cdnBackup=1&behavior=download&pid=1&cmd=21&appid=1001&hash=$hash&key=${CryptoUtils.md5Hex(hash + "kgcloudv2")}",
            "http://trackercdn.kugou.com/i/?cmd=4&pid=1&forceDown=0&vip=1&hash=$hash&key=${CryptoUtils.md5Hex(hash + "kgcloud")}",
        )
        for (u in urls) {
            try {
                val text = HttpClientFactory.getString(u, headers = pcHeaders(), randomIp = true)
                val obj = JSONObject(text)
                val urlArr = obj.optJSONArray("url")
                val audioUrl = urlArr?.optString(0)?.takeIf { it.startsWith("http") }
                    ?: obj.str("url").takeIf { it.startsWith("http") }
                    ?: continue
                val ext = obj.firstStr("extName", "extname").lowercase().ifEmpty { inferExtFromUrl(audioUrl, "mp3") }
                val br = obj.optInt("bitRate").takeIf { it > 0 } ?: obj.optInt("bitrate")
                return ResolvedStream(
                    url = audioUrl,
                    ext = ext,
                    bitrate = if (br > 10000) br / 1000 else br,
                    size = obj.optLong("fileSize"),
                    headers = pcHeaders(),
                )
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun tryFetchMobilePlayInfo(hash: String): ResolvedStream? {
        return try {
            val text = HttpClientFactory.getString(
                "http://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=$hash",
                headers = mobileHeaders(),
                randomIp = true,
            )
            val obj = JSONObject(text)
            val url = obj.str("url")
            if (obj.optInt("errcode") != 0 || url.isEmpty()) return null
            val ext = obj.str("extName").lowercase().ifEmpty { inferExtFromUrl(url, "mp3") }
            val br = obj.optInt("bitRate")
            ResolvedStream(
                url = url,
                ext = ext,
                bitrate = if (br > 10000) br / 1000 else br,
                size = obj.optLong("fileSize"),
                headers = mobileHeaders(),
            )
        } catch (_: Exception) {
            null
        }
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val hash = song.extra["hash"]?.ifBlank { null } ?: song.id
        if (hash.isBlank()) return ParsedLyrics()
        val searchUrl = "http://krcs.kugou.com/search?ver=1&client=mobi&duration=${song.duration * 1000}&hash=$hash&album_audio_id="
        val searchText = HttpClientFactory.getString(searchUrl, headers = mobileHeaders(), randomIp = true)
        val cand = JSONObject(searchText).optJSONArray("candidates")?.optJSONObject(0) ?: return ParsedLyrics()
        val id = cand.str("id")
        val accessKey = cand.str("accesskey")
        if (id.isEmpty() || accessKey.isEmpty()) return ParsedLyrics()
        val dlUrl = "http://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=krc&charset=utf8"
        val dlObj = JSONObject(HttpClientFactory.getString(dlUrl, headers = mobileHeaders(), randomIp = true))
        val content = dlObj.str("content")
        if (content.isEmpty()) return ParsedLyrics()
        return if (dlObj.optInt("contenttype") == 2 || dlObj.str("fmt") == "lrc") {
            val lrc = String(CryptoUtils.base64Decode(content), Charsets.UTF_8)
            LyricParser.parseAuto(lrc)
        } else {
            val krc = CryptoUtils.decryptKrcBase64(content)
            LyricParser.parseKrc(krc)
        }
    }

    override fun getSongById(songId: String): Song? {
        val text = HttpClientFactory.getString(
            "http://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=$songId",
            headers = mobileHeaders(),
            randomIp = true,
        )
        val obj = JSONObject(text)
        val name = obj.str("songName")
        if (name.isEmpty()) return null
        return Song(
            id = songId,
            name = name,
            artist = obj.str("author_name"),
            duration = obj.optInt("timeLength"),
            size = obj.optLong("fileSize"),
            bitrate = obj.optInt("bitRate"),
            source = source.id,
            url = obj.str("url"),
            ext = obj.str("extName").lowercase().ifEmpty { "mp3" },
            cover = obj.str("album_img").replace("{size}", "240").ensureHttps(),
            link = "https://www.kugou.com/song/#hash=$songId",
            extra = mapOf("hash" to songId),
        )
    }

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val url = "http://mobilecdn.kugou.com/api/v3/special/song?specialid=$playlistId&page=1&pagesize=200&version=9108&area_code=1"
        val root = JSONObject(HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true))
        val arr = root.optJSONObject("data")?.optJSONArray("info") ?: return null
        val songs = parseMobileTrackArray(arr)
        val infoUrl = "http://mobilecdn.kugou.com/api/v3/special/info?specialid=$playlistId&version=9108&area_code=1"
        val infoData = runCatching { JSONObject(HttpClientFactory.getString(infoUrl, headers = mobileHeaders(), randomIp = true)).optJSONObject("data") }.getOrNull()
        val pl = Playlist(
            id = playlistId,
            name = infoData?.str("specialname")?.ifBlank { "酷狗歌单 $playlistId" } ?: "酷狗歌单 $playlistId",
            cover = infoData?.str("imgurl")?.replace("{size}", "400")?.ensureHttps().orEmpty().ifBlank { songs.firstOrNull()?.cover.orEmpty() },
            trackCount = infoData?.optInt("songcount")?.takeIf { it > 0 } ?: songs.size,
            playCount = infoData?.optLong("playcount") ?: 0L,
            creator = infoData?.str("nickname").orEmpty(),
            description = infoData?.str("intro").orEmpty(),
            source = source.id,
            link = "https://www.kugou.com/yy/special/single/$playlistId.html",
        )
        return pl to songs
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? {
        val infoUrl = "http://mobilecdn.kugou.com/api/v3/album/info?albumid=$albumId&version=9108&area_code=1"
        val infoData = JSONObject(HttpClientFactory.getString(infoUrl, headers = mobileHeaders(), randomIp = true)).optJSONObject("data") ?: return null
        val songUrl = "http://mobilecdn.kugou.com/api/v3/album/song?albumid=$albumId&page=1&pagesize=200&version=9108&area_code=1"
        val arr = JSONObject(HttpClientFactory.getString(songUrl, headers = mobileHeaders(), randomIp = true))
            .optJSONObject("data")?.optJSONArray("info") ?: return null
        val albumCover = infoData.str("imgurl").replace("{size}", "400").ensureHttps()
        val albumName = infoData.str("albumname")
        val songs = parseMobileTrackArray(arr, fallbackAlbum = albumName, fallbackCover = albumCover)
        val album = Playlist(
            id = albumId,
            name = albumName,
            cover = albumCover,
            trackCount = infoData.optInt("songcount").takeIf { it > 0 } ?: songs.size,
            playCount = infoData.optLong("play_count"),
            creator = infoData.str("singername"),
            description = infoData.str("intro"),
            source = source.id,
            link = "https://www.kugou.com/album/$albumId.html",
            isAlbum = true,
        )
        return album to songs
    }

    override fun getTopLists(): List<TopList> {
        val url = "http://mobilecdn.kugou.com/api/v3/rank/list?version=9108&plat=0&showtype=2&parentid=0&apiver=2&area_code=1&withsong=1&with_res_tag=0&page=1&pagesize=100"
        val arr = JSONObject(HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true))
            .optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val out = mutableListOf<TopList>()
        arr.forEachObject { item ->
            val rankId = item.optInt("rankid")
            val name = item.str("rankname")
            if (rankId <= 0 || name.isEmpty()) return@forEachObject
            val cover = item.firstStr("imgurl", "img_9", "album_img_9", "img_cover").replace("{size}", "400").ensureHttps()
            val group = when (item.optInt("classify")) {
                1 -> "热门榜"
                2 -> "地区榜"
                3 -> "特色榜"
                4 -> "全球榜"
                5 -> "曲风榜"
                else -> "其他"
            }
            out.add(
                TopList(
                    id = rankId.toString(),
                    name = name,
                    cover = cover,
                    description = item.str("intro").replace(Regex("\\s+"), " "),
                    updateFrequency = item.str("update_frequency"),
                    trackCount = item.optJSONObject("extra")?.optJSONObject("resp")?.optInt("all_total") ?: 0,
                    playCount = item.optLong("play_times"),
                    source = source.id,
                    link = "https://www.kugou.com/yy/rank/home/1-$rankId.html",
                    group = group,
                )
            )
        }
        return out
    }

    override fun getTopListSongs(topListId: String, limit: Int): List<Song> {
        val pageSize = limit.coerceIn(1, 200)
        val url = "http://mobilecdn.kugou.com/api/v3/rank/song?version=9108&ranktype=1&plat=0&pagesize=$pageSize&area_code=1&page=1&rankid=$topListId&with_res_tag=0"
        val arr = JSONObject(HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true))
            .optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        return parseMobileTrackArray(arr).mapIndexed { idx, s ->
            s.copy(extra = s.extra + ("rank" to (idx + 1).toString()))
        }
    }

    override fun getPlaylistCategories(): List<PlaylistCategory> {
        val url = "http://mobilecdn.kugou.com/api/v3/tag/list?pid=0&apiver=2&plat=0"
        val arr = runCatching {
            JSONObject(HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true))
                .optJSONObject("data")?.optJSONArray("info")
        }.getOrNull()
        val out = mutableListOf(PlaylistCategory(id = "0", name = "全部", group = "全部", source = source.id, hot = true))
        arr?.forEachObject { group ->
            val groupName = group.str("name")
            group.optJSONArray("children")?.forEachObject { child ->
                val cid = child.optInt("id")
                val name = child.str("name")
                if (cid > 0 && name.isNotEmpty()) {
                    out.add(PlaylistCategory(id = cid.toString(), name = name, group = groupName, source = source.id))
                }
            }
        }
        return out
    }

    override fun getCategoryPlaylists(categoryId: String, page: Int, limit: Int): List<Playlist> {
        val cid = categoryId.trim().ifEmpty { "0" }
        val url = "http://mobilecdn.kugou.com/api/v3/tag/specialList?plat=0&page=${page.coerceAtLeast(1)}&tagid=$cid&pagesize=${limit.coerceIn(1, 30)}&ugc=1&id=$cid&sort=3"
        val arr = JSONObject(HttpClientFactory.getString(url, headers = mobileHeaders(), randomIp = true))
            .optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        arr.forEachObject { item ->
            val id = item.optLong("specialid").takeIf { it > 0 }?.toString() ?: return@forEachObject
            out.add(
                Playlist(
                    id = id,
                    name = item.str("specialname"),
                    cover = item.str("imgurl").replace("{size}", "400").ensureHttps(),
                    trackCount = item.optInt("songcount"),
                    playCount = item.optLong("playcount"),
                    creator = item.str("nickname"),
                    description = item.str("intro"),
                    source = source.id,
                    link = "https://www.kugou.com/yy/special/single/$id.html",
                )
            )
        }
        return out
    }

    // --- Kugou QR Login ---
    private var qrDeviceCookies: MutableMap<String, String> = linkedMapOf()

    override fun createQrLogin(): QRLoginSession? {
        val guid = UUID.randomUUID().toString()
        val mid = CryptoUtils.kugouCalculateMid(guid)
        qrDeviceCookies = linkedMapOf(
            "KUGOU_API_GUID" to guid,
            "KUGOU_API_MID" to mid,
            "KUGOU_API_MAC" to guid.replace("-", "").take(12),
            "KUGOU_API_DEV" to guid.replace("-", "").take(16),
        )
        val params = linkedMapOf(
            "dfid" to "-",
            "mid" to mid,
            "uuid" to "-",
            "appid" to "1001",
            "clientver" to LITE_VER,
            "clienttime" to (System.currentTimeMillis() / 1000L).toString(),
            "type" to "1",
            "plat" to "4",
            "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=$LITE_APP_ID&",
            "srcappid" to "2919",
        )
        params["signature"] = CryptoUtils.kugouSignWeb(params)
        val query = params.entries.joinToString("&") { "${it.key}=${HttpClientFactory.urlEncode(it.value)}" }
        val text = HttpClientFactory.getString(
            "https://login-user.kugou.com/v2/qrcode?$query",
            headers = mapOf("User-Agent" to ANDROID_LITE_UA, "dfid" to "-", "mid" to mid),
            randomIp = true,
        )
        val qrKey = JSONObject(text).optJSONObject("data")?.str("qrcode").orEmpty()
        if (qrKey.isEmpty()) return null
        return QRLoginSession(
            source = source.id,
            key = qrKey,
            qrContentUrl = "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=${HttpClientFactory.urlEncode(qrKey)}",
            expiresAtSec = System.currentTimeMillis() / 1000L + 300L,
        )
    }

    override fun checkQrLogin(key: String): QRLoginResult? {
        val mid = qrDeviceCookies["KUGOU_API_MID"] ?: CryptoUtils.kugouCalculateMid(UUID.randomUUID().toString())
        val clientTime = (System.currentTimeMillis() / 1000L).toString()
        val params = linkedMapOf(
            "dfid" to "-",
            "mid" to mid,
            "uuid" to "-",
            "appid" to LITE_APP_ID,
            "clientver" to LITE_VER,
            "clienttime" to clientTime,
            "plat" to "4",
            "srcappid" to "2919",
            "qrcode" to key.trim(),
        )
        params["signature"] = CryptoUtils.kugouSignWeb(params)
        val query = params.entries.joinToString("&") { "${it.key}=${HttpClientFactory.urlEncode(it.value)}" }
        val text = HttpClientFactory.getString(
            "https://login-user.kugou.com/v2/get_userinfo_qrcode?$query",
            headers = mapOf("User-Agent" to ANDROID_LITE_UA, "dfid" to "-", "mid" to mid),
            randomIp = true,
        )
        val obj = JSONObject(text)
        val data = obj.optJSONObject("data") ?: JSONObject()
        val st = data.optInt("status", -1)
        val status = when (st) {
            0 -> QRLoginStatus.EXPIRED
            1 -> QRLoginStatus.WAITING
            2 -> QRLoginStatus.SCANNED
            4 -> QRLoginStatus.SUCCESS
            else -> QRLoginStatus.FAILED
        }
        var finalCookie = ""
        if (status == QRLoginStatus.SUCCESS) {
            val token = data.str("token")
            val userId = data.str("userid")
            if (token.isNotEmpty() && userId.isNotEmpty() && userId != "0") {
                qrDeviceCookies["token"] = token
                qrDeviceCookies["userid"] = userId
                finalCookie = HttpClientFactory.joinCookieMap(qrDeviceCookies)
                updateCookie(finalCookie)
            }
        }
        return QRLoginResult(source.id, key, status, status.label, finalCookie)
    }

    private fun parseMobileTrackArray(
        arr: org.json.JSONArray,
        fallbackAlbum: String = "",
        fallbackCover: String = "",
    ): List<Song> {
        val out = mutableListOf<Song>()
        arr.forEachObject { item ->
            val h = item.firstStr("hash", "sqhash", "320hash", "SQFileHash", "HQFileHash", "FileHash")
            if (h.length != 32) return@forEachObject
            var name = item.firstStr("songname", "SongName")
            var artist = item.firstStr("singername", "SingerName")
            if (name.isEmpty() || artist.isEmpty()) {
                val fn = item.str("filename")
                val parts = fn.split(" - ", limit = 2)
                if (parts.size == 2) {
                    if (artist.isEmpty()) artist = parts[0].trim()
                    if (name.isEmpty()) name = parts[1].trim()
                } else if (name.isEmpty()) {
                    name = fn.trim()
                }
            }
            val duration = item.optInt("duration")
            val sqHash = item.firstStr("sqhash", "SQFileHash")
            val hqHash = item.firstStr("320hash", "HQFileHash")
            val fileHash = item.firstStr("hash", "origin_hash", "FileHash")
            val sqSize = item.optLong("sqfilesize").takeIf { it > 0 } ?: item.optLong("SQFileSize")
            val hqSize = item.optLong("320filesize").takeIf { it > 0 } ?: item.optLong("HQFileSize")
            val size = sqSize.takeIf { it > 0 } ?: hqSize.takeIf { it > 0 } ?: item.optLong("filesize")
            val cover = item.optJSONObject("trans_param")?.str("union_cover").orEmpty()
                .replace("{size}", "240").ensureHttps().ifBlank { fallbackCover }
            out.add(
                Song(
                    id = h,
                    name = name,
                    artist = artist,
                    album = item.firstStr("album_name", "remark").ifEmpty { fallbackAlbum },
                    albumId = item.firstStr("album_id", "AlbumID"),
                    duration = duration,
                    size = size,
                    bitrate = if (sqSize > 0) 900 else if (hqSize > 0) 320 else 128,
                    source = source.id,
                    ext = if (sqSize > 0) "flac" else "mp3",
                    cover = cover,
                    link = "https://www.kugou.com/song/#hash=$h",
                    extra = buildMap {
                        put("hash", h)
                        if (sqHash.isNotEmpty()) put("sq_hash", sqHash)
                        if (hqHash.isNotEmpty()) put("hq_hash", hqHash)
                        if (fileHash.isNotEmpty()) put("file_hash", fileHash)
                        val audioId = item.firstStr("audio_id", "Audioid")
                        if (audioId.isNotEmpty()) put("audio_id", audioId)
                    },
                    isVip = item.optInt("privilege") == 10 || item.optInt("Privilege") == 10,
                )
            )
        }
        return out
    }

    companion object {
        private const val LITE_APP_ID = "3116"
        private const val LITE_VER = "11440"
        private const val ANDROID_LITE_UA = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
    }
}
