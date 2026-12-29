package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.TopList
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

private val ParsedLyrics.timedLines get() = lines.takeIf { isTimed }.orEmpty()

// Only merge timed tracks from the same payload. Untimed text is a fallback, not a cue at 0 ms.
private fun combineExtraLyrics(
    primary: ParsedLyrics, alternate: ParsedLyrics,
    translation: List<LyricLine> = emptyList(), romaji: List<LyricLine> = emptyList(),
): ParsedLyrics {
    val a = primary.timedLines
    val b = alternate.timedLines
    if (a.isEmpty() && b.isEmpty()) return if (primary.isEmpty) alternate else primary
    if (a.isEmpty() || b.isEmpty()) {
        val timed = if (a.isEmpty()) alternate else primary
        if (translation.isEmpty() && romaji.isEmpty()) return timed
        return LyricParser.mergeTracks(timed.lines, translation, romaji)
    }
    val preferB = a.none { it.words.isNotEmpty() } && b.any { it.words.isNotEmpty() }
    return LyricParser.mergeTracks(LyricAlignment.combine(
        if (preferB) b else a, if (preferB) a else b, translation, romaji, emptyList(), emptyList(),
    ))
}

private fun JSONObject.lyricText(key: String): String = (opt(key) as? String).orEmpty().trim()

// --- 1. Soda (汽水音乐) ---

class SodaProvider(initialCookie: String = "") : MusicProvider {
    override val source: MusicSource = MusicSource.SODA

    @Volatile
    private var cookie: String = initialCookie.trim()

    @Volatile
    private var signerUrl: String = ""

    @Volatile
    private var signerToken: String = ""

    override fun updateCookie(cookie: String) {
        this.cookie = cookie.trim()
    }

    fun updateSigner(url: String, token: String) {
        this.signerUrl = url.trim()
        this.signerToken = token.trim()
    }

    private fun headers(referer: String = "https://music.douyin.com/qishui/"): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_CHROME)
        put("Accept", "application/json")
        put("Referer", referer)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private fun maybeSignUrl(targetUrl: String): String {
        val base = signerUrl.trimEnd('/')
        if (!base.startsWith("http")) return targetUrl
        return runCatching {
            val payload = JSONObject().put("url", targetUrl).put("user_agent", HttpClientFactory.UA_CHROME)
            val hdrs = buildMap {
                put("User-Agent", HttpClientFactory.UA_CHROME)
                if (signerToken.isNotBlank()) put("Authorization", "Bearer $signerToken")
            }
            val resp = parseJsonObjectOrNull(HttpClientFactory.postJson(base, payload.toString(), headers = hdrs))
            resp?.firstStr("signed_url", "url")?.takeIf { it.startsWith("http") } ?: targetUrl
        }.getOrDefault(targetUrl)
    }

    private fun getJsonOrNull(url: String): JSONObject? {
        return runCatching {
            val finalUrl = maybeSignUrl(url)
            val text = HttpClientFactory.getString(finalUrl, headers = headers())
            parseJsonObjectOrNull(text)
        }.getOrNull()
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val searchId = UUID.randomUUID().toString()
        val q = HttpClientFactory.urlEncode(keyword)
        val count = limit.coerceIn(1, 20)
        val cursor = ((page - 1).coerceAtLeast(0)) * count
        val songs = mutableListOf<Song>()
        val seenIds = HashSet<String>()

        // 1. Try dedicated /search/track (works when remote signer or accepted session is active)
        val trackUrl = "https://api.qishui.com/luna/pc/search/track?q=$q&cursor=$cursor&count=$count&search_id=$searchId&search_method=input&aid=386088&device_platform=web&channel=pc_web"
        getJsonOrNull(trackUrl)?.optJSONArray("result_groups")?.forEachObject { group ->
            group.optJSONArray("data")?.forEachObject { entry ->
                val track = entry.optJSONObject("entity")?.optJSONObject("track") ?: return@forEachObject
                parseSodaTrack(track)?.let { if (seenIds.add(it.id)) songs.add(it) }
            }
        }
        if (songs.isNotEmpty()) return songs.take(count)

        // 2. Fallback: /luna/pc/search/all returns track entities without requiring a_bogus
        val allUrl = "https://api.qishui.com/luna/pc/search/all?q=$q&cursor=$cursor&count=$count&search_id=$searchId&search_method=input&aid=386088&device_platform=web&channel=pc_web"
        val allObj = getJsonOrNull(allUrl)
        var firstPlaylistId = ""
        allObj?.optJSONArray("result_groups")?.forEachObject { group ->
            group.optJSONArray("data")?.forEachObject { entry ->
                val entity = entry.optJSONObject("entity") ?: return@forEachObject
                entity.optJSONObject("track")?.let { tr ->
                    parseSodaTrack(tr)?.let { if (seenIds.add(it.id)) songs.add(it) }
                }
                if (firstPlaylistId.isEmpty()) {
                    firstPlaylistId = entity.optJSONObject("playlist")?.str("id").orEmpty()
                }
            }
        }

        // 3. On page 1, if composite search returned fewer tracks than requested, supplement from top matching playlist
        if (page == 1 && songs.size < minOf(count, 10) && firstPlaylistId.isNotEmpty()) {
            runCatching {
                getPlaylistDetail(firstPlaylistId)?.second?.forEach { s ->
                    if (songs.size < count && seenIds.add(s.id)) {
                        if (matchesSupplement(s, keyword)) songs.add(s)
                    }
                }
            }
        }
        return songs.take(count)
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        val searchId = UUID.randomUUID().toString()
        val q = HttpClientFactory.urlEncode(keyword)
        val count = limit.coerceIn(1, 20)
        val cursor = ((page - 1).coerceAtLeast(0)) * count
        val url = "https://api.qishui.com/luna/pc/search/playlist?q=$q&cursor=$cursor&count=$count&search_id=$searchId&search_method=input&aid=386088&device_platform=web&channel=pc_web"
        val obj = getJsonOrNull(url)
            ?: getJsonOrNull("https://api.qishui.com/luna/pc/search/all?q=$q&cursor=$cursor&count=$count&search_id=$searchId&search_method=input&aid=386088&device_platform=web&channel=pc_web")
            ?: return emptyList()
        val groups = obj.optJSONArray("result_groups") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        groups.forEachObject { group ->
            group.optJSONArray("data")?.forEachObject { entry ->
                val pl = entry.optJSONObject("entity")?.optJSONObject("playlist") ?: return@forEachObject
                val id = pl.str("id")
                if (id.isEmpty()) return@forEachObject
                out.add(
                    Playlist(
                        id = id,
                        name = pl.firstStr("title", "public_title"),
                        cover = buildSodaImage(pl.optJSONObject("url_cover")),
                        trackCount = pl.optInt("count_tracks"),
                        playCount = pl.optLong("play_count"),
                        creator = pl.optJSONObject("owner")?.firstStr("nickname", "public_name").orEmpty(),
                        description = pl.str("desc"),
                        source = source.id,
                        link = "https://www.qishui.com/playlist/$id",
                    )
                )
            }
        }
        return out
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> {
        val searchId = UUID.randomUUID().toString()
        val q = HttpClientFactory.urlEncode(keyword)
        val count = limit.coerceIn(1, 20)
        val cursor = ((page - 1).coerceAtLeast(0)) * count
        val url = "https://api.qishui.com/luna/pc/search/album?q=$q&cursor=$cursor&count=$count&search_id=$searchId&search_method=input&aid=386088&device_platform=web&channel=pc_web"
        val obj = getJsonOrNull(url)
            ?: getJsonOrNull("https://api.qishui.com/luna/pc/search/all?q=$q&cursor=$cursor&count=$count&search_id=$searchId&search_method=input&aid=386088&device_platform=web&channel=pc_web")
            ?: return emptyList()
        val groups = obj.optJSONArray("result_groups") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        val seen = HashSet<String>()
        groups.forEachObject { group ->
            group.optJSONArray("data")?.forEachObject { entry ->
                val al = entry.optJSONObject("entity")?.optJSONObject("album") ?: return@forEachObject
                val id = al.str("id")
                if (id.isEmpty() || !seen.add(id)) return@forEachObject
                val artists = mutableListOf<String>()
                al.optJSONArray("artists")?.forEachObject { a ->
                    val n = a.str("name")
                    if (n.isNotEmpty()) artists.add(n)
                }
                out.add(
                    Playlist(
                        id = id,
                        name = al.str("name"),
                        cover = buildSodaImage(al.optJSONObject("url_cover")),
                        trackCount = al.optInt("count_tracks"),
                        creator = artists.joinToString(" / "),
                        description = al.str("desc"),
                        source = source.id,
                        link = "https://music.douyin.com/qishui/share/album?album_id=$id",
                        isAlbum = true,
                    )
                )
            }
        }
        return out.take(count)
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val trackId = song.extra["track_id"]?.ifBlank { null } ?: song.id
        if (trackId.isBlank()) return null

        // 1. Try PC track_v2 API (returns multi-bitrate streams when signed or permitted)
        val v2Url = "https://api.qishui.com/luna/pc/track_v2?track_id=$trackId&aid=386088&device_platform=web&channel=pc_web"
        val resp = getJsonOrNull(v2Url)
        val player = resp?.optJSONObject("track_player")
        if (player != null) {
            val videoModelStr = player.str("video_model")
            if (videoModelStr.isNotEmpty()) {
                parseVideoModel(videoModelStr)?.let { return it }
            }
            val playerInfoUrl = player.str("url_player_info")
            if (playerInfoUrl.startsWith("http")) {
                val piObj = getJsonOrNull(playerInfoUrl)
                val playList = piObj?.optJSONObject("Result")?.optJSONObject("Data")?.optJSONArray("PlayInfoList")
                    ?: piObj?.optJSONArray("play_info_list")
                var best: ResolvedStream? = null
                playList?.forEachObject { item ->
                    val mainU = item.firstStr("MainPlayUrl", "main_play_url")
                    val backupU = item.firstStr("BackupPlayUrl", "backup_play_url")
                    val u = mainU.ifEmpty { backupU }
                    if (!u.startsWith("http")) return@forEachObject
                    val backups = if (mainU.startsWith("http") && backupU.startsWith("http") && backupU != mainU) {
                        listOf(backupU)
                    } else emptyList()
                    val br = item.optInt("Bitrate").takeIf { it > 0 } ?: item.optInt("bitrate")
                    val auth = item.firstStr("PlayAuth", "play_auth")
                    val fmt = item.firstStr("Format", "format").lowercase().ifEmpty { inferExtFromUrl(u, "m4a") }
                    val candidate = ResolvedStream(
                        url = u,
                        ext = if (fmt == "mp4") "m4a" else fmt,
                        bitrate = if (br > 10000) br / 1000 else br,
                        size = item.optLong("Size").takeIf { it > 0 } ?: item.optLong("size"),
                        headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME),
                        backupUrls = backups,
                        encryptedMode = if (auth.isNotEmpty()) "soda_cenc" else "",
                        decryptKey = auth,
                    )
                    if (best == null || candidate.bitrate > best!!.bitrate) best = candidate
                }
                if (best != null) return best
            }
        }

        // 2. Fallback: Mobile share page SSR (_ROUTER_DATA -> audioWithLyricsOption)
        // 分享页偶发抖动（证书/限流/空 SSR）时重试一次，避免搜索结果偶发无法出流。
        val opt = fetchShareTrackOption(trackId, attempts = 2) ?: return null
        return buildShareStream(opt, song)
    }

    /** 根据分享页 SSR audioWithLyricsOption 构建播放流；区分免费完整曲与 60s VIP 试听片段。 */
    internal fun buildShareStream(opt: JSONObject, song: Song): ResolvedStream? {
        val directUrl = opt.str("url").ensureHttps()
        if (!directUrl.startsWith("http")) return null
        val brRaw = opt.optInt("bitRate").takeIf { it > 0 } ?: 128_000
        val brKbps = if (brRaw > 10_000) brRaw / 1000 else brRaw
        val optDurSec = parseSodaDurationSec(opt)
        val level = opt.firstStr("group_playable_level", "playable_level").lowercase(Locale.ROOT)
        val previewStart = opt.optDouble("previewStart", opt.optDouble("preview_start", 0.0))
        val previewEnd = opt.optDouble("previewEnd", opt.optDouble("preview_end", 0.0))
        val hasPreviewWindow = previewStart > 0.05 ||
            (previewEnd > 0.0 && optDurSec > 0 && previewEnd - previewStart < optDurSec - 5.0)
        // 分享页对 pay/试听曲给出 group_playable_level=pay 与 previewStart/previewEnd 窗口；
        // VIP 完整曲的 duration 字段是秒（double），不能按毫秒规则误判为试听。
        val isVipTrial = opt.optBoolean("isPreview", false) ||
            (level.isNotEmpty() && level != "free") ||
            hasPreviewWindow ||
            (song.isVip && cookie.isBlank() && level.isEmpty())
        return ResolvedStream(
            url = directUrl,
            ext = inferExtFromUrl(directUrl, "m4a"),
            bitrate = brKbps.coerceAtLeast(128),
            headers = mapOf(
                "User-Agent" to HttpClientFactory.UA_MOBILE_IPHONE,
                "Referer" to "https://music.douyin.com/",
            ),
            isPreview = isVipTrial,
        )
    }

    internal fun fetchShareTrackOption(trackId: String, attempts: Int = 1): JSONObject? {
        repeat(attempts.coerceAtLeast(1)) {
            val opt = runCatching {
                val shareUrl = "https://music.douyin.com/qishui/share/track?track_id=${HttpClientFactory.urlEncode(trackId)}"
                val html = HttpClientFactory.getString(
                    shareUrl,
                    headers = buildMap {
                        put("User-Agent", HttpClientFactory.UA_MOBILE_IPHONE)
                        if (cookie.isNotBlank()) put("Cookie", cookie)
                    },
                )
                val routerObj = extractBalancedJsonAfter(html, "_ROUTER_DATA") ?: return@runCatching null
                routerObj.optJSONObject("loaderData")
                    ?.optJSONObject("track_page")
                    ?.optJSONObject("audioWithLyricsOption")
            }.getOrNull()
            if (opt != null) return opt
        }
        return null
    }

    private fun parseVideoModel(videoModelStr: String): ResolvedStream? {
        return try {
            val vm = JSONObject(videoModelStr)
            val list = vm.optJSONObject("video_list") ?: return null
            var best: ResolvedStream? = null
            for (k in list.keys()) {
                val item = list.optJSONObject(k) ?: continue
                val mainB64 = item.str("main_url")
                val u = decodeSodaUrl(mainB64)
                if (!u.startsWith("http")) continue
                val backupU = decodeSodaUrl(item.str("backup_url_1"))
                val backups = if (backupU.startsWith("http") && backupU != u) listOf(backupU) else emptyList()
                val br = item.optInt("bitrate")
                val auth = item.str("spade_a")
                val cand = ResolvedStream(
                    url = u,
                    ext = "m4a",
                    bitrate = if (br > 10000) br / 1000 else br,
                    size = item.optLong("size"),
                    headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME),
                    backupUrls = backups,
                    encryptedMode = if (auth.isNotEmpty()) "soda_cenc" else "",
                    decryptKey = auth,
                )
                if (best == null || cand.bitrate > best!!.bitrate) best = cand
            }
            best
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeSodaUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return if (t.startsWith("http")) t else runCatching {
            String(CryptoUtils.base64Decode(t), Charsets.UTF_8)
        }.getOrDefault("")
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val trackId = song.extra["track_id"]?.ifBlank { null } ?: song.id
        if (trackId.isBlank()) return ParsedLyrics()

        // 1. Try PC track_v2 lyric payload
        val v2Url = "https://api.qishui.com/luna/pc/track_v2?track_id=$trackId&aid=386088&device_platform=web&channel=pc_web"
        val pc = parseSodaLyrics(getJsonOrNull(v2Url)?.optJSONObject("lyric"))
        if (pc.isTimed && !pc.isEmpty) return pc

        // 2. Fallback: Share page SSR audioWithLyricsOption.lyrics
        val share = parseSodaLyrics(fetchShareTrackOption(trackId)?.optJSONObject("lyrics"))
        return if (share.isEmpty) pc else share
    }

    internal fun parseSodaLyrics(data: JSONObject?): ParsedLyrics {
        if (data == null) return ParsedLyrics()
        fun JSONObject.start() = optLong("startMs", -1L).takeIf { it >= 0 } ?: optLong("start_ms", -1L)
        fun JSONObject.end(start: Long): Long {
            val end = optLong("endMs", optLong("end_ms", -1L))
            return if (end > start) end else start + optLong("durationMs", optLong("duration_ms", 0L)).coerceAtLeast(0L)
        }
        val lines = mutableListOf<LyricLine>()
        val untimed = mutableListOf<LyricLine>()
        data.optJSONArray("sentences")?.forEachObject { sentence ->
            val words = mutableListOf<LyricWord>()
            val text = StringBuilder()
            sentence.optJSONArray("words")?.forEachObject { word ->
                // Spaces in individual word tokens are significant in the karaoke view.
                val token = (word.opt("text") as? String).orEmpty().ifEmpty { (word.opt("word") as? String).orEmpty() }
                text.append(token)
                val start = word.start()
                val end = word.end(start)
                if (token.isNotEmpty() && start >= 0 && end > start) words += LyricWord(start, end, token)
            }
            val line = sentence.lyricText("text").ifBlank { sentence.lyricText("content") }.ifBlank { text.toString().trim() }
            if (!LyricParser.isMusicText(line)) return@forEachObject
            val translation = sentence.lyricText("translation").takeIf(LyricParser::isMusicText).orEmpty()
            val romaji = sentence.lyricText("romaji").takeIf(LyricParser::isMusicText).orEmpty()
            val start = sentence.start().takeIf { it >= 0 } ?: words.firstOrNull()?.startMs
            if (start == null) {
                untimed += LyricLine(0, 0, line, translation, romaji)
                return@forEachObject
            }
            // Never replace the displayed line with just the subset of words that had valid timing.
            val timed = words.takeIf {
                it.isNotEmpty() && it.first().startMs >= start && it.joinToString("") { w -> w.text }.trim() == line &&
                    it.zipWithNext().all { (left, right) -> left.startMs <= right.startMs }
            }.orEmpty()
            val end = maxOf(sentence.end(start), timed.lastOrNull()?.endMs ?: start)
            lines += LyricLine(start, end, line, translation, romaji, timed)
        }
        val sentences = if (lines.isEmpty()) ParsedLyrics(untimed, isTimed = false) else LyricParser.mergeTracks(lines)
        return combineExtraLyrics(
            LyricParser.parseSodaLyric(data.lyricText("content")), sentences,
            LyricParser.parseSodaLyric(data.lyricText("translation")).timedLines,
            LyricParser.parseSodaLyric(data.lyricText("romaji")).timedLines,
        )
    }

    override fun getSongById(songId: String): Song? {
        val v2Url = "https://api.qishui.com/luna/pc/track_v2?track_id=$songId&aid=386088&device_platform=web&channel=pc_web"
        getJsonOrNull(v2Url)?.let { resp ->
            val track = resp.optJSONObject("track") ?: resp.optJSONObject("track_info")
            if (track != null) parseSodaTrack(track)?.let { return it }
        }
        val opt = fetchShareTrackOption(songId) ?: return null
        val name = opt.firstStr("trackName", "name")
        if (name.isEmpty()) return null
        return Song(
            id = songId,
            name = name,
            artist = opt.firstStr("artistName", "author"),
            album = opt.firstStr("albumName", "album_name"),
            albumId = opt.firstStr("album_id", "albumId"),
            duration = parseSodaDurationSec(opt),
            source = source.id,
            ext = "m4a",
            cover = opt.firstStr("coverURL", "coverUrl").ensureHttps(),
            link = "https://www.qishui.com/track/$songId",
            extra = mapOf("track_id" to songId),
        )
    }

    /** 汽水分享页/SSR 的 duration 为秒（可为小数，如 198.6）；旧接口偶发毫秒，统一归一到秒。 */
    internal fun parseSodaDurationSec(obj: JSONObject): Int {
        val d = obj.optDouble("duration", 0.0)
        if (d.isNaN() || d <= 0.0) return 0
        return if (d > 10_000.0) (d / 1000.0).toInt() else (d + 0.5).toInt()
    }

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val url = "https://api.qishui.com/luna/pc/playlist/detail?playlist_id=$playlistId&cursor=0&cnt=100&aid=386088&device_platform=web&channel=pc_web"
        val obj = getJsonOrNull(url) ?: return null
        val plObj = obj.optJSONObject("playlist") ?: return null
        val songs = mutableListOf<Song>()
        obj.optJSONArray("media_resources")?.forEachObject { mr ->
            val track = mr.optJSONObject("entity")?.optJSONObject("track_wrapper")?.optJSONObject("track")
                ?: return@forEachObject
            parseSodaTrack(track)?.let { songs.add(it) }
        }
        val pl = Playlist(
            id = playlistId,
            name = plObj.firstStr("title", "public_title").ifEmpty { "汽水歌单 $playlistId" },
            cover = buildSodaImage(plObj.optJSONObject("url_cover")),
            trackCount = plObj.optInt("count_tracks").takeIf { it > 0 } ?: songs.size,
            playCount = plObj.optLong("play_count"),
            creator = plObj.optJSONObject("owner")?.firstStr("nickname", "public_name").orEmpty(),
            description = plObj.str("desc"),
            source = source.id,
            link = "https://www.qishui.com/playlist/$playlistId",
        )
        return pl to songs
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? {
        // 现行 PC 端专辑详情：/luna/pc/albums/{id}，返回 {album_info, tracks}；
        // 旧 /luna/pc/album/detail 仅作兜底（部分旧专辑仍可用）。
        val pcUrl = "https://api.qishui.com/luna/pc/albums/$albumId?aid=386088&device_platform=web&channel=pc_web"
        val pcObj = getJsonOrNull(pcUrl)
        val info = pcObj?.optJSONObject("album_info")
        if (info != null) {
            val songs = mutableListOf<Song>()
            pcObj.optJSONArray("tracks")?.forEachObject { tr ->
                parseSodaTrack(tr)?.let { songs.add(it) }
            }
            val artists = mutableListOf<String>()
            info.optJSONArray("artists")?.forEachObject { a ->
                val n = a.str("name")
                if (n.isNotEmpty()) artists.add(n)
            }
            val stats = info.optJSONObject("stats")
            val album = Playlist(
                id = albumId,
                name = info.str("name").ifEmpty { "汽水专辑 $albumId" },
                cover = buildSodaImage(info.optJSONObject("url_cover")),
                trackCount = info.optInt("count_tracks").takeIf { it > 0 } ?: songs.size,
                playCount = stats?.optLong("play_count") ?: 0L,
                creator = artists.joinToString(" / "),
                description = info.firstStr("intro", "desc"),
                source = source.id,
                link = "https://music.douyin.com/qishui/share/album?album_id=$albumId",
                isAlbum = true,
            )
            return album to songs.distinctBy { it.id }
        }
        val url = "https://api.qishui.com/luna/pc/album/detail?album_id=$albumId&cursor=0&cnt=100&aid=386088&device_platform=web&channel=pc_web"
        val obj = getJsonOrNull(url) ?: return null
        val alObj = obj.optJSONObject("album") ?: return null
        val songs = mutableListOf<Song>()
        obj.optJSONArray("media_resources")?.forEachObject { mr ->
            val track = mr.optJSONObject("entity")?.optJSONObject("track_wrapper")?.optJSONObject("track")
                ?: mr.optJSONObject("entity")?.optJSONObject("track")
                ?: return@forEachObject
            parseSodaTrack(track)?.let { songs.add(it) }
        }
        obj.optJSONArray("tracks")?.forEachObject { tr ->
            parseSodaTrack(tr)?.let { songs.add(it) }
        }
        val artists = mutableListOf<String>()
        alObj.optJSONArray("artists")?.forEachObject { a ->
            val n = a.str("name")
            if (n.isNotEmpty()) artists.add(n)
        }
        val album = Playlist(
            id = albumId,
            name = alObj.str("name").ifEmpty { "汽水专辑 $albumId" },
            cover = buildSodaImage(alObj.optJSONObject("url_cover")),
            trackCount = alObj.optInt("count_tracks").takeIf { it > 0 } ?: songs.size,
            creator = artists.joinToString(" / "),
            description = alObj.str("desc"),
            source = source.id,
            link = "https://music.douyin.com/qishui/share/album?album_id=$albumId",
            isAlbum = true,
        )
        return album to songs.distinctBy { it.id }
    }

    internal fun matchesSupplement(song: Song, keyword: String): Boolean {
        val fields = listOf(song.name, song.artist, song.album)
        return keyword.isNotBlank() && keyword.trim().split(Regex("\\s+")).all { word ->
            fields.any { it.contains(word, ignoreCase = true) }
        }
    }

    private fun parseSodaTrack(track: JSONObject): Song? {
        val id = track.str("id")
        val name = track.str("name")
        if (id.isEmpty() || name.isEmpty()) return null
        val artists = mutableListOf<String>()
        track.optJSONArray("artists")?.forEachObject { a -> artists.add(a.str("name")) }
        val al = track.optJSONObject("album")
        val cover = buildSodaImage(al?.optJSONObject("url_cover"))
        val label = track.optJSONObject("label_info")
        // isVip 仅表示“播放需要 VIP”；仅下载受限（only_vip_download）但可免费播放的曲目不计入。
        val isVip = label?.optBoolean("only_vip_playable") == true
        return Song(
            id = id,
            name = name,
            artist = artists.joinToString(" / "),
            album = al?.str("name").orEmpty(),
            albumId = al?.str("id").orEmpty(),
            duration = parseSodaDurationSec(track).takeIf { it > 0 }
                ?: (track.optLong("duration_ms").coerceAtLeast(0L) / 1000L).toInt(),
            source = source.id,
            ext = "m4a",
            cover = cover,
            link = "https://www.qishui.com/track/$id",
            extra = mapOf("track_id" to id),
            isVip = isVip,
        )
    }

    private fun buildSodaImage(img: JSONObject?): String {
        if (img == null) return ""
        val urls = img.optJSONArray("urls")
        val first = urls?.optString(0)?.takeIf { it.startsWith("http") }
        val uri = img.str("uri")
        return when {
            !first.isNullOrBlank() && uri.isNotEmpty() -> "$first$uri~c5_300x300.jpg"
            !first.isNullOrBlank() -> first
            uri.isNotEmpty() -> "https://p3-luna.douyinpic.com/img/$uri~c5_300x300.jpg"
            else -> ""
        }
    }
}

// --- 2. 5sing ---

class FivesingProvider(initialCookie: String = "") : MusicProvider {
    override val source: MusicSource = MusicSource.FIVESING

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        if (limit <= 0 || page < 1) return emptyList()
        val html = HttpClientFactory.getString("https://5sing.kugou.com/gd/gdList?page=$page")
        return PublicCollections.fiveSingList(html, keyword, limit, page)
    }

    override fun getPlaylistDetail(playlistId: String) =
        PublicCollections.detail(CollectionRef(source, playlistId))

    override fun getAlbumDetail(albumId: String) =
        PublicCollections.detail(CollectionRef(source, albumId, album = true))

    @Volatile
    private var cookie: String = initialCookie.trim()

    override fun updateCookie(cookie: String) {
        this.cookie = cookie.trim()
    }

    private fun headers(): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_CHROME)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val q = HttpClientFactory.urlEncode(keyword)
        val url = "http://search.5sing.kugou.com/home/json?keyword=$q&sort=1&page=${page.coerceAtLeast(1)}&filter=0&type=0"
        val arr = parseJsonObjectOrNull(HttpClientFactory.getString(url, headers = headers()))
            ?.optJSONArray("list") ?: return emptyList()
        val out = mutableListOf<Song>()
        arr.forEachObject { item ->
            val songId = item.str("songId").toLongOrNull()?.takeIf { it > 0 } ?: return@forEachObject
            val type = item.str("typeEname").lowercase(Locale.ROOT)
            if (type !in setOf("yc", "fc", "bz") || HttpClientFactory.stripHtmlTags(item.str("songName")).isBlank()) {
                return@forEachObject
            }
            val sz = item.optLong("songSize")
            out.add(
                Song(
                    id = "$songId|$type",
                    name = HttpClientFactory.stripHtmlTags(item.str("songName")),
                    artist = HttpClientFactory.stripHtmlTags(item.str("singer")),
                    duration = if (sz > 0) ((sz * 8) / 320_000).toInt() else 0,
                    size = sz,
                    bitrate = 320,
                    source = source.id,
                    ext = "mp3",
                    link = "https://5sing.kugou.com/$type/$songId.html",
                    extra = mapOf("songid" to songId.toString(), "songtype" to type),
                )
            )
        }
        return out.distinctBy { it.id }.take(limit.coerceAtLeast(0))
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val songId = song.extra["songid"]?.ifBlank { null } ?: song.id.substringBefore('|')
        val songType = song.extra["songtype"]?.ifBlank { null } ?: song.id.substringAfter('|', "yc")
        val url = "http://mobileapi.5sing.kugou.com/song/getSongUrl?songid=$songId&songtype=$songType"
        val data = parseJsonObjectOrNull(HttpClientFactory.getString(url, headers = headers()))
            ?.optJSONObject("data") ?: return null
        return buildFivesingStream(data, quality)
    }

    internal fun buildFivesingStream(data: JSONObject, quality: AudioQuality): ResolvedStream? {
        val sqUrls = listOf(data.str("squrl"), data.str("squrl_backup")).filter { it.startsWith("http") }.distinct()
        val hqUrls = listOf(data.str("hqurl"), data.str("hqurl_backup")).filter { it.startsWith("http") }.distinct()
        val lqUrls = listOf(data.str("lqurl"), data.str("lqurl_backup")).filter { it.startsWith("http") }.distinct()
        val (tierUrls, defaultBr) = when (quality) {
            AudioQuality.LOW, AudioQuality.STANDARD -> when {
                lqUrls.isNotEmpty() -> lqUrls to 128
                hqUrls.isNotEmpty() -> hqUrls to 192
                else -> sqUrls to 320
            }
            AudioQuality.HIGHER -> when {
                hqUrls.isNotEmpty() -> hqUrls to 192
                lqUrls.isNotEmpty() -> lqUrls to 128
                else -> sqUrls to 320
            }
            else -> when {
                sqUrls.isNotEmpty() -> sqUrls to 320
                hqUrls.isNotEmpty() -> hqUrls to 192
                else -> lqUrls to 128
            }
        }
        val primary = tierUrls.firstOrNull() ?: return null
        val ext = inferExtFromUrl(primary, "mp3")
        val realBr = if (ext in setOf("flac", "wav", "ape")) 900 else defaultBr
        val backups = (tierUrls.drop(1) + hqUrls + lqUrls).filter { it != primary }.distinct()
        return ResolvedStream(
            url = primary,
            ext = ext,
            bitrate = realBr,
            headers = headers(),
            backupUrls = backups,
        )
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val songId = song.extra["songid"]?.ifBlank { null } ?: song.id.substringBefore('|')
        val songType = song.extra["songtype"]?.ifBlank { null } ?: song.id.substringAfter('|', "yc")
        return try {
            val data = parseJsonObjectOrNull(
                HttpClientFactory.getString(
                    "http://mobileapi.5sing.kugou.com/song/newget?songid=$songId&songtype=$songType",
                    headers = headers(),
                )
            )?.optJSONObject("data") ?: return ParsedLyrics()
            parseFivesingLyrics(data, songId)
        } catch (_: Exception) {
            ParsedLyrics()
        }
    }

    internal fun parseFivesingLyrics(data: JSONObject, songId: String): ParsedLyrics {
        val id = data.firstStr("songId", "songid")
        if (id.isNotEmpty() && id != songId) return ParsedLyrics()
        val dynamic = LyricParser.parseMusic(data.lyricText("dynamicWords"))
        val regular = LyricParser.parseMusic(data.lyricText("SW"))
        return if (!dynamic.isTimed && !regular.isEmpty) regular else combineExtraLyrics(dynamic, regular)
    }

    override fun getSongById(songId: String): Song? {
        val idPart = songId.substringBefore('|').trim().toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val supported = listOf("yc", "fc", "bz")
        val candidateTypes = if (songId.contains('|')) {
            listOf(songId.substringAfter('|').lowercase(Locale.ROOT).takeIf { it in supported } ?: return null)
        } else {
            supported
        }
        for (type in candidateTypes) {
            val data = runCatching {
                parseJsonObjectOrNull(
                    HttpClientFactory.getString(
                        "http://mobileapi.5sing.kugou.com/song/newget?songid=$idPart&songtype=$type",
                        headers = headers(),
                    )
                )?.optJSONObject("data")
            }.getOrNull() ?: continue
            if (data.firstStr("songId", "songid").let { it.isNotEmpty() && it != idPart }) continue
            val name = data.firstStr("SN", "songName")
            if (name.isEmpty()) continue
            val user = data.optJSONObject("user")
            val artist = user?.firstStr("NN", "nickname").orEmpty().ifBlank { data.str("singer") }
            val cover = user?.str("I").orEmpty().ensureHttps()
            return Song(
                id = "$idPart|$type",
                name = HttpClientFactory.stripHtmlTags(name),
                artist = HttpClientFactory.stripHtmlTags(artist),
                source = source.id,
                ext = "mp3",
                bitrate = 320,
                cover = cover,
                link = "https://5sing.kugou.com/$type/$idPart.html",
                extra = mapOf("songid" to idPart, "songtype" to type),
            )
        }
        return null
    }
}

// --- 3. Qianqian (千千音乐) ---

class QianqianProvider(initialCookie: String = "") : MusicProvider {
    override val source: MusicSource = MusicSource.QIANQIAN

    @Volatile
    private var cookie: String = initialCookie.trim()

    override fun updateCookie(cookie: String) {
        this.cookie = cookie.trim()
    }

    private fun headers(): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_CHROME)
        put("Referer", "https://music.91q.com/player")
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private fun signedGet(path: String, params: MutableMap<String, String>): JSONObject {
        CryptoUtils.qianqianSignParams(params)
        val q = params.entries.joinToString("&") { "${it.key}=${HttpClientFactory.urlEncode(it.value)}" }
        return JSONObject(HttpClientFactory.getString("https://music.91q.com$path?$q", headers = headers()))
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val resp = signedGet(
            "/v1/search",
            linkedMapOf("word" to keyword, "type" to "1", "pageNo" to page.coerceAtLeast(1).toString(), "pageSize" to limit.coerceIn(1, 20).toString())
        )
        val arr = resp.optJSONObject("data")?.optJSONArray("typeTrack") ?: return emptyList()
        val out = mutableListOf<Song>()
        arr.forEachObject { item ->
            parseQianqianTrack(item)?.let { out.add(it) }
        }
        return out
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> {
        val resp = signedGet(
            "/v1/search",
            linkedMapOf("word" to keyword, "type" to "3", "pageNo" to page.coerceAtLeast(1).toString(), "pageSize" to limit.coerceIn(1, 20).toString())
        )
        val arr = resp.optJSONObject("data")?.optJSONArray("typeAlbum") ?: return emptyList()
        val out = mutableListOf<Playlist>()
        arr.forEachObject { item ->
            val code = item.firstStr("albumAssetCode", "assetId")
            val title = item.str("title")
            if (code.isEmpty() || title.isEmpty()) return@forEachObject
            val artists = mutableListOf<String>()
            item.optJSONArray("artist")?.forEachObject { a ->
                val n = a.str("name")
                if (n.isNotEmpty()) artists.add(n)
            }
            out.add(
                Playlist(
                    id = code,
                    name = title,
                    cover = item.str("pic").ensureHttps(),
                    trackCount = item.optJSONArray("trackList")?.length() ?: 0,
                    creator = artists.joinToString(" / "),
                    description = item.firstStr("introduce", "desc"),
                    source = source.id,
                    link = "https://music.91q.com/album/$code",
                    isAlbum = true,
                )
            )
        }
        return out
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val tsid = song.extra["tsid"]?.ifBlank { null } ?: song.id
        val rates = when (quality) {
            AudioQuality.LOW -> listOf("64", "128")
            AudioQuality.STANDARD -> listOf("128", "64")
            else -> listOf("3000", "320", "128", "64")
        }
        var previewFallback: ResolvedStream? = null
        for (rate in rates) {
            try {
                val resp = signedGet("/v1/song/tracklink", linkedMapOf("TSID" to tsid, "rate" to rate))
                val data = resp.optJSONObject("data") ?: continue
                val mainPath = data.str("path")
                val trailPath = data.optJSONObject("trail_audio_info")?.str("path").orEmpty()
                val path = mainPath.ifEmpty { trailPath }
                if (!path.startsWith("http")) continue
                val isTrail = mainPath.isEmpty() && trailPath.isNotEmpty()
                val fmt = data.str("format").lowercase().ifEmpty { inferExtFromUrl(path, "mp3") }
                val actualRate = data.optInt("rate").takeIf { it > 0 }
                    ?: rate.toIntOrNull()?.coerceAtMost(1500)
                    ?: 128
                val candidate = ResolvedStream(
                    url = path,
                    ext = fmt,
                    bitrate = if (fmt == "flac" && actualRate < 700) 900 else actualRate.coerceAtMost(2000),
                    size = data.optLong("size"),
                    headers = headers(),
                    isPreview = isTrail,
                )
                if (!isTrail) return candidate
                if (previewFallback == null) previewFallback = candidate
            } catch (_: Exception) {
            }
        }
        return previewFallback
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val tsid = song.extra["tsid"]?.ifBlank { null } ?: song.id
        return try {
            val resp = signedGet("/v1/song/info", linkedMapOf("TSID" to tsid))
            parseQianqianLyrics(resp, tsid) { HttpClientFactory.getString(it, headers = headers()) }
        } catch (_: Exception) {
            ParsedLyrics()
        }
    }

    internal fun parseQianqianLyrics(resp: JSONObject, tsid: String, read: (String) -> String): ParsedLyrics {
        val rows = resp.optJSONArray("data") ?: JSONArray().put(resp.optJSONObject("data") ?: return ParsedLyrics())
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            val id = item.firstStr("TSID", "assetId")
            if (id != tsid && !(id.isBlank() && rows.length() == 1)) continue
            val value = item.lyricText("lyric")
            if (value.isEmpty()) continue
            val raw = when {
                value.startsWith("https://") || value.startsWith("http://") -> read(value)
                value.startsWith("//") -> read("https:$value")
                else -> value
            }
            return LyricParser.parseMusic(raw)
        }
        return ParsedLyrics()
    }

    override fun getSongById(songId: String): Song? {
        return runCatching {
            val resp = signedGet("/v1/song/info", linkedMapOf("TSID" to songId))
            val item = resp.optJSONArray("data")?.optJSONObject(0) ?: return null
            parseQianqianTrack(item)
        }.getOrNull()
    }

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val resp = signedGet("/v1/tracklist/info", linkedMapOf("id" to playlistId, "type" to "0"))
        val data = resp.optJSONObject("data") ?: return null
        val songs = mutableListOf<Song>()
        data.optJSONArray("trackList")?.forEachObject { item ->
            parseQianqianTrack(item)?.let { songs.add(it) }
        }
        val pl = Playlist(
            id = playlistId,
            name = data.str("title").ifEmpty { "千千歌单 $playlistId" },
            cover = data.str("pic").ensureHttps(),
            trackCount = data.optInt("trackCount").takeIf { it > 0 } ?: songs.size,
            creator = data.firstStr("creator", "author", "userName"),
            description = data.firstStr("desc", "description"),
            source = source.id,
            link = "https://music.91q.com/songlist/$playlistId",
        )
        return pl to songs
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? {
        val resp = signedGet("/v1/album/info", linkedMapOf("albumAssetCode" to albumId))
        val data = resp.optJSONObject("data") ?: return null
        val albumCover = data.str("pic").ensureHttps()
        val albumTitle = data.str("title").ifEmpty { "千千专辑 $albumId" }
        val artists = mutableListOf<String>()
        data.optJSONArray("artist")?.forEachObject { a ->
            val n = a.str("name")
            if (n.isNotEmpty()) artists.add(n)
        }
        val songs = mutableListOf<Song>()
        data.optJSONArray("trackList")?.forEachObject { item ->
            parseQianqianTrack(item, defaultAlbum = albumTitle, defaultCover = albumCover)?.let { songs.add(it) }
        }
        val album = Playlist(
            id = albumId,
            name = albumTitle,
            cover = albumCover,
            trackCount = songs.size,
            creator = artists.joinToString(" / "),
            description = data.firstStr("introduce", "desc"),
            source = source.id,
            link = "https://music.91q.com/album/$albumId",
            isAlbum = true,
        )
        return album to songs
    }

    private fun parseQianqianTrack(item: JSONObject, defaultAlbum: String = "", defaultCover: String = ""): Song? {
        val tsid = item.firstStr("TSID", "assetId")
        val title = item.str("title")
        if (tsid.isEmpty() || title.isEmpty()) return null
        val artists = mutableListOf<String>()
        item.optJSONArray("artist")?.forEachObject { a ->
            val n = a.str("name")
            if (n.isNotEmpty()) artists.add(n)
        }
        if (artists.isEmpty()) {
            val singleArtist = item.str("artist")
            if (singleArtist.isNotBlank() && !singleArtist.startsWith("[")) artists.add(singleArtist)
        }
        return Song(
            id = tsid,
            name = title,
            artist = artists.joinToString(" / "),
            album = item.str("albumTitle").ifBlank { defaultAlbum },
            albumId = item.str("albumAssetCode"),
            duration = item.optInt("duration"),
            bitrate = 320,
            source = source.id,
            ext = "mp3",
            cover = item.str("pic").ensureHttps().ifBlank { defaultCover },
            link = "https://music.91q.com/song/$tsid",
            extra = mapOf("tsid" to tsid),
            isVip = item.optInt("isVip") != 0,
        )
    }
}

// --- 4. Jamendo ---

class JamendoProvider(
    initialCookie: String = "",
    private val webSearch: ((String) -> JSONArray?)? = null,
    private val albumRequest: (String) -> JSONObject? = { parseJsonObjectOrNull(HttpClientFactory.getString(it)) },
) : SeparateDownloadProvider {
    override val source: MusicSource = MusicSource.JAMENDO

    @Volatile
    private var cookie: String = initialCookie.trim()

    @Volatile
    private var jamVersion: String = DEFAULT_JAM_VERSION

    @Volatile
    private var featuredCache: Pair<Long, JSONArray>? = null

    private val webAlbums = TimedLruCache<String, Pair<Playlist, List<Song>>>(64, 30 * 60_000L)
    private val featuredSongs = TimedLruCache<String, List<Song>>(1, 10 * 60_000L)
    private val indexBackoff = TimedLruCache<String, Boolean>(1, 30_000L)

    override fun updateCookie(cookie: String) {
        if (this.cookie == cookie.trim()) return
        this.cookie = cookie.trim()
        webAlbums.clear()
        featuredCache = null
        featuredSongs.clear()
        indexBackoff.clear()
    }

    private fun extractV3ClientId(): String {
        val raw = cookie.trim()
        if (raw.matches(Regex("^[0-9a-fA-F]{8}$"))) return raw
        val map = HttpClientFactory.parseCookieMap(raw)
        return map["client_id"].orEmpty().trim()
    }

    private fun jamHeaders(apiPath: String): Map<String, String> = buildMap {
        put("User-Agent", HttpClientFactory.UA_CHROME)
        put("Referer", "https://www.jamendo.com/start")
        put("X-Jam-Version", jamVersion)
        put("X-Jam-Call", CryptoUtils.jamendoXJamCall(apiPath))
        if (cookie.isNotBlank() && !cookie.matches(Regex("^[0-9a-fA-F]{8}$"))) {
            put("Cookie", cookie)
        }
    }

    private fun refreshJamVersionIfNeeded(): Boolean {
        return runCatching {
            val html = HttpClientFactory.getString("https://www.jamendo.com/start", headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME))
            val scriptPath = Regex("""src="([^"]*main-build\.[0-9]+\.js[^"]*)"""").find(html)?.groupValues?.get(1) ?: return false
            val scriptUrl = when {
                scriptPath.startsWith("http") -> scriptPath
                scriptPath.startsWith("//") -> "https:$scriptPath"
                else -> "https://www.jamendo.com$scriptPath"
            }
            val js = HttpClientFactory.getString(scriptUrl, headers = mapOf("User-Agent" to HttpClientFactory.UA_CHROME))
            val verNum = Regex("""currentVersion\s*:\s*parseInt\("(\d+)"\)""").find(js)?.groupValues?.get(1)?.toLongOrNull()
                ?: return false
            val nextVer = java.lang.Long.toString(verNum, 36)
            if (nextVer.isNotBlank()) {
                jamVersion = nextVer
                true
            } else false
        }.getOrDefault(false)
    }

    private fun jamGetArray(apiPath: String, query: String): JSONArray? {
        val url = "https://www.jamendo.com$apiPath?$query"
        return try {
            parseJsonArrayOrNull(HttpClientFactory.getString(url, headers = jamHeaders(apiPath)))
        } catch (_: Exception) {
            if (apiPath == "/api/search") return null
            if (refreshJamVersionIfNeeded()) {
                runCatching { parseJsonArrayOrNull(HttpClientFactory.getString(url, headers = jamHeaders(apiPath))) }.getOrNull()
            } else null
        }
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        if (keyword.isBlank() || limit <= 0) return emptyList()
        val size = limit.coerceAtMost(20)
        val offset = (page.coerceAtLeast(1) - 1L) * size
        val q = HttpClientFactory.urlEncode(keyword.trim())
        val clientId = extractV3ClientId()
        if (clientId.isNotEmpty()) {
            val result = fetchV3(clientId, "tracks", "limit=$size&offset=$offset&search=$q&audioformat=mp32")
            return result.mapNotNull { trackFromV3(it) }.distinctBy { it.id }.take(size)
        }
        val haveFallback = featuredSongs.get("public") != null
        val pageRows = if (haveFallback && indexBackoff.get("failed") == true) null else searchWebTracks(q, size, offset)
        if (pageRows != null) return matchingWebTracks(keyword, pageRows).take(size)
        // On a failed index request only, search a single bounded snapshot. Never
        // append unrelated recommendations or substitute a new page for a real empty page.
        if (webSearch != null || offset >= 24) return emptyList()
        if (Thread.currentThread().isInterrupted) return emptyList()
        if (!haveFallback || indexBackoff.get("failed") == null) indexBackoff.put("failed", true)
        val snapshot = featuredSongs.get("public") ?: run {
            val ids = linkedSetOf<Int>()
            fetchFeaturedPlaylists()?.forEachObject { playlist ->
                playlist.optJSONArray("tracks")?.forEachObject { row ->
                    if (ids.size < 24) row.optInt("id").takeIf { it > 0 }?.let(ids::add)
                }
            }
            fetchTracksByIds(ids.toList()).also { tracks ->
                if (tracks.isNotEmpty()) featuredSongs.put("public", tracks)
            }
        }
        return matchingWebTracks(keyword, snapshot).drop(offset.toInt()).take(size)
            .map { it.copy(extra = it.extra + ("partial_search" to "true")) }
    }

    internal fun matchingWebTracks(keyword: String, songs: List<Song>): List<Song> {
        if (keyword.isBlank()) return emptyList()
        val terms = keyword.trim().split(Regex("\\s+"))
        return songs.filter { song ->
            val text = "${song.name} ${song.artist} ${song.album}"
            terms.all { text.contains(it, ignoreCase = true) }
        }.distinctBy { it.id }
    }

    private fun searchWebTracks(encodedKeyword: String, limit: Int, offset: Long): List<Song>? {
        val query = buildString {
            append("query=").append(encodedKeyword).append("&type=track&limit=").append(limit)
            if (offset > 0) append("&offset=").append(offset)
            append("&identities=www")
        }
        val results = if (webSearch != null) webSearch(query) else jamGetArray("/api/search", query)
        return results?.let(::parseWebTracksWithArtists)
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> {
        if (keyword.isBlank() || limit <= 0) return emptyList()
        val clientId = extractV3ClientId()
        val size = limit.coerceAtMost(if (clientId.isEmpty()) 20 else 200)
        val offset = (page.coerceAtLeast(1) - 1L) * size
        val query = HttpClientFactory.urlEncode(keyword.trim())
        if (clientId.isEmpty()) {
            return searchSongs(keyword, size, page).map { it.albumId }.distinct()
                .mapNotNull { webAlbums.get(it)?.first }.take(size)
        }
        return fetchV3(clientId, "albums", "namesearch=$query&limit=$size&offset=$offset")
            .mapNotNull(::albumFromV3).distinctBy { it.id }.take(size)
    }

    private fun fetchV3(clientId: String, path: String, query: String): List<JSONObject> {
        val url = "https://api.jamendo.com/v3.0/$path/?client_id=${HttpClientFactory.urlEncode(clientId)}&format=json&$query"
        val response = albumRequest(url) ?: return emptyList()
        val headers = response.optJSONObject("headers")
        if (headers != null && (headers.optInt("code") != 0 || !headers.str("status", "success").equals("success", true))) {
            return emptyList()
        }
        val results = response.optJSONArray("results") ?: return emptyList()
        return List(results.length()) { results.optJSONObject(it) }.filterNotNull()
    }

    private fun albumFromV3(item: JSONObject): Playlist? {
        val id = item.str("id").toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val name = item.str("name").ifBlank { return null }
        return Playlist(
            id = id,
            name = name,
            creator = item.str("artist_name"),
            cover = item.str("image").ensureHttps(),
            trackCount = item.optJSONArray("tracks")?.length() ?: 0,
            description = item.str("releasedate").let { if (it.isEmpty()) "" else "发行日期 $it" },
            source = source.id,
            isAlbum = true,
            link = item.str("shareurl").ifBlank { "https://www.jamendo.com/album/$id" },
        )
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? {
        val id = albumId.trim().toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val clientId = extractV3ClientId()
        if (clientId.isEmpty()) return webAlbums.get(id)
        val item = fetchV3(clientId, "albums/tracks", "id=$id&order=track_position&limit=200&audioformat=mp32")
            .firstOrNull { it.str("id") == id } ?: return null
        val album = albumFromV3(item) ?: return null
        val songs = tracksFromV3(item, album)
        return album.copy(trackCount = songs.size) to songs
    }

    private fun tracksFromV3(item: JSONObject, album: Playlist? = null): List<Song> {
        val tracks = item.optJSONArray("tracks") ?: return emptyList()
        return List(tracks.length()) { tracks.optJSONObject(it) }.filterNotNull()
            .sortedBy { it.optInt("position").takeIf { position -> position > 0 } ?: Int.MAX_VALUE }
            .mapNotNull { trackFromV3(it, album) }.distinctBy { it.id }
    }

    private fun trackFromV3(track: JSONObject, album: Playlist? = null): Song? {
        if (album != null && track.str("album_id", album.id) != album.id) return null
        val id = track.str("id").toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        return Song(
            id = id,
            name = track.str("name").ifBlank { return null },
            artist = track.str("artist_name").ifBlank { album?.creator.orEmpty() },
            album = album?.name ?: track.str("album_name"),
            albumId = album?.id ?: track.str("album_id").takeIf { (it.toLongOrNull() ?: 0) > 0 }.orEmpty(),
            duration = track.optInt("duration").coerceAtLeast(0),
            source = source.id,
            url = track.str("audio").ensureHttps(),
            ext = "mp3",
            cover = track.firstStr("image", "album_image").ensureHttps().ifBlank { album?.cover.orEmpty() },
            link = track.str("shareurl").ifBlank { "https://www.jamendo.com/track/$id" },
        )
    }

    @Synchronized
    private fun indexWebAlbums(songs: List<Song>) {
        songs.filter { it.source == source.id && (it.albumId.toLongOrNull() ?: 0) > 0 }
            .groupBy { it.albumId }.forEach { (id, current) ->
                val tracks = (webAlbums.get(id)?.second.orEmpty() + current).distinctBy { it.id }
                val named = tracks.firstOrNull { it.album.isNotBlank() } ?: return@forEach
                val album = Playlist(
                    id = id,
                    name = named.album,
                    cover = tracks.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                    creator = tracks.firstOrNull { it.artist.isNotBlank() }?.artist.orEmpty(),
                    source = source.id,
                    trackCount = tracks.size,
                    description = "仅显示网页结果中已找到的曲目。配置 Jamendo client_id 后可查看完整专辑。",
                    link = "https://www.jamendo.com/album/$id",
                    isAlbum = true,
                    extra = mapOf("partial" to "true"),
                )
                webAlbums.put(id, album to tracks)
            }
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        if (limit <= 0) return emptyList()
        val size = limit.coerceAtMost(20)
        val offset = (page.coerceAtLeast(1) - 1L) * size
        val clientId = extractV3ClientId()
        if (clientId.isNotEmpty()) {
            val query = HttpClientFactory.urlEncode(keyword.trim())
            return fetchV3(clientId, "playlists", "namesearch=$query&limit=$size&offset=$offset")
                .mapNotNull(::parsePlaylist).distinctBy { it.id }.take(size)
        }
        val featured = fetchFeaturedPlaylists() ?: return emptyList()
        val matches = mutableListOf<Playlist>()
        featured.forEachObject { row ->
            val pl = parsePlaylist(row) ?: return@forEachObject
            if (pl.name.contains(keyword.trim(), true) || pl.description.contains(keyword.trim(), true)) matches += pl
        }
        return matches.distinctBy { it.id }.drop(offset.coerceAtMost(matches.size.toLong()).toInt()).take(size)
    }

    private fun parsePlaylist(item: JSONObject): Playlist? {
        val id = item.str("id").toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        return Playlist(
            id = id,
            name = HttpClientFactory.htmlUnescape(item.str("name")).ifBlank { return null },
            creator = item.str("user_name"),
            cover = extractJamendoCover(item.optJSONObject("cover")),
            trackCount = item.optJSONArray("tracks")?.length() ?: 0,
            description = HttpClientFactory.stripHtmlTags(item.str("description")),
            source = source.id,
            link = "https://www.jamendo.com/playlist/$id",
        )
    }

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val id = playlistId.trim().toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val clientId = extractV3ClientId()
        val item = if (clientId.isNotEmpty()) {
            val query = "id=$id&order=track_position&limit=200&track_type=single%20albumtrack&audioformat=mp32"
            fetchV3(clientId, "playlists/tracks", query).firstOrNull { it.str("id") == id }
        } else {
            jamGetArray("/api/playlists", "id[]=$id&identities=www")?.optJSONObject(0)?.takeIf { it.str("id") == id }
        } ?: return null
        val playlist = parsePlaylist(item) ?: return null
        val songs = if (clientId.isNotEmpty()) {
            tracksFromV3(item)
        } else {
            val ids = mutableListOf<Int>()
            item.optJSONArray("tracks")?.forEachObject { row ->
                row.str("id").toIntOrNull()?.takeIf { it > 0 }?.let(ids::add)
            }
            fetchTracksByIds(ids.distinct().take(60))
        }
        if (songs.isEmpty()) return null
        return playlist.copy(
            cover = playlist.cover.ifBlank { songs.first().cover },
            extra = if (songs.size < playlist.trackCount) mapOf("partial" to "true") else emptyMap(),
        ) to songs
    }

    override fun getSongById(songId: String): Song? {
        val id = songId.trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val clientId = extractV3ClientId()
        if (clientId.isNotEmpty()) {
            val row = fetchV3(clientId, "tracks", "id=$id&audioformat=mp32").firstOrNull { it.str("id") == id.toString() }
            return row?.let { trackFromV3(it) }
        }
        return fetchTracksByIds(listOf(id)).firstOrNull()
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val urlQuery = "id[]=${HttpClientFactory.urlEncode(song.id)}&identities=www"
        val rows = jamGetArray("/api/tracks", urlQuery) ?: return ParsedLyrics()
        return parseJamendoLyrics(rows, song.id)
    }

    internal fun parseJamendoLyrics(rows: JSONArray, songId: String): ParsedLyrics {
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            if (item.str("id") != songId) continue
            val parsed = parseJamendoLyrics(item.lyricText("lyrics"))
            if (!parsed.isEmpty) return parsed
        }
        return ParsedLyrics()
    }

    internal fun parseJamendoLyrics(rawLyrics: String): ParsedLyrics = LyricParser.parseMusic(rawLyrics)

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? =
        resolveStream(song, quality, forceRefresh = false)

    override fun resolveStream(song: Song, quality: AudioQuality, forceRefresh: Boolean): ResolvedStream? {
        val jamHeaders = mapOf("User-Agent" to HttpClientFactory.UA_CHROME, "Referer" to "https://www.jamendo.com/")
        if (!forceRefresh && song.url.startsWith("http")) {
            val ext = inferExtFromUrl(song.url, "mp3")
            val br = if (ext == "flac") 900 else if (song.bitrate > 0) song.bitrate else 192
            return ResolvedStream(url = song.url, ext = ext, bitrate = br, headers = jamHeaders)
        }
        val item = jamGetArray("/api/tracks", "id[]=${HttpClientFactory.urlEncode(song.id)}&identities=www")
            ?.optJSONObject(0) ?: return null
        val urls = extractJamendoAudioUrls(item, quality)
        val audio = urls.firstOrNull() ?: return null
        val ext = when {
            audio.contains("flac", ignoreCase = true) -> "flac"
            audio.contains("ogg", ignoreCase = true) -> "ogg"
            else -> inferExtFromUrl(audio, "mp3")
        }
        val br = when {
            ext == "flac" -> 900
            audio.contains("mp32", ignoreCase = true) || audio.contains("mp33", ignoreCase = true) -> 320
            else -> 192
        }
        return ResolvedStream(
            url = audio,
            ext = ext,
            bitrate = br,
            headers = jamHeaders,
            backupUrls = urls.drop(1),
        )
    }

    /** Fetch a fresh, track-specific download grant. A stream or an imported URL is not a grant. */
    override fun resolveDownload(song: Song, quality: AudioQuality): ResolvedStream? {
        val id = song.id.toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val clientId = extractV3ClientId()
        val format = when {
            quality.rank >= AudioQuality.LOSSLESS.rank -> "flac"
            quality == AudioQuality.LOW -> "mp31"
            else -> "mp32"
        }
        val item = if (clientId.isNotBlank()) {
            val endpoint = "https://api.jamendo.com/v3.0/tracks/?client_id=${HttpClientFactory.urlEncode(clientId)}" +
                "&format=json&id=$id&audiodlformat=$format"
            parseJsonObjectOrNull(HttpClientFactory.getString(endpoint))?.optJSONArray("results")?.optJSONObject(0)
        } else {
            jamGetArray("/api/tracks", "id[]=$id&identities=www")?.optJSONObject(0)
        } ?: return null
        if (item.str("id") != id) return null
        return downloadFromTrack(item, format, v3 = clientId.isNotBlank())
    }

    internal fun downloadFromTrack(item: JSONObject, format: String, v3: Boolean): ResolvedStream? {
        if ((v3 || item.has("audiodownload_allowed")) && !item.optBoolean("audiodownload_allowed")) return null
        val (url, selected) = if (v3) {
            item.str("audiodownload").ensureHttps() to format
        } else {
            val links = item.optJSONObject("download") ?: return null
            val key = listOf(format, "mp32", "mp3", "mp31", "ogg").firstOrNull {
                links.str(it).ensureHttps().startsWith("https://")
            } ?: return null
            links.str(key).ensureHttps() to key
        }
        if (!url.startsWith("https://")) return null
        val ext = if (selected == "flac" || selected == "ogg") selected else "mp3"
        return ResolvedStream(
            url = url, ext = ext,
            bitrate = when (selected) {
                "flac" -> 900
                "mp31" -> 96
                else -> 0
            },
            headers = mapOf("Referer" to "https://www.jamendo.com/"),
        )
    }

    private fun fetchFeaturedPlaylists(): JSONArray? {
        val now = System.currentTimeMillis()
        featuredCache?.let { (ts, arr) ->
            if (now - ts < 10 * 60 * 1000L) return arr
        }
        val arr = jamGetArray("/api/playlists/featured", "limit=25&identities=www") ?: return null
        if (arr.length() > 0) {
            featuredCache = now to arr
        }
        return arr
    }

    private fun fetchTracksByIds(ids: List<Int>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        val out = mutableListOf<Song>()
        for (chunk in ids.distinct().chunked(25)) {
            val q = chunk.joinToString("&") { "id[]=$it" } + "&identities=www"
            val arr = jamGetArray("/api/tracks", q) ?: continue
            val byId = parseWebTracksWithArtists(arr).associateBy { it.id }
            out.addAll(chunk.mapNotNull { byId[it.toString()] })
        }
        return out
    }

    private fun parseWebTracksWithArtists(arr: JSONArray): List<Song> {
        val artistIds = LinkedHashSet<Int>()
        arr.forEachObject { item ->
            if (item.optJSONObject("artist") == null) {
                val aid = item.optInt("artistId")
                if (aid > 0) artistIds.add(aid)
            }
        }
        val artistMap = HashMap<Int, String>()
        if (artistIds.isNotEmpty()) {
            val aq = artistIds.take(30).joinToString("&") { "id[]=$it" } + "&identities=www"
            jamGetArray("/api/artists", aq)?.forEachObject { a ->
                val id = a.optInt("id")
                val name = a.str("name")
                if (id > 0 && name.isNotEmpty()) artistMap[id] = name
            }
        }
        val songs = mutableListOf<Song>()
        arr.forEachObject { item ->
            val id = item.str("id").toIntOrNull()?.takeIf { it > 0 }?.toString() ?: return@forEachObject
            val name = HttpClientFactory.htmlUnescape(item.str("name"))
            if (name.isEmpty()) return@forEachObject
            val audioUrl = extractJamendoAudioUrl(item, AudioQuality.AUTO)
            val cover = extractJamendoCover(item.optJSONObject("cover"))
            val artistName = item.optJSONObject("artist")?.str("name").orEmpty()
                .ifBlank { artistMap[item.optInt("artistId")].orEmpty() }
            songs.add(
                Song(
                    id = id,
                    name = name,
                    artist = HttpClientFactory.htmlUnescape(artistName),
                    album = HttpClientFactory.htmlUnescape(
                        item.optJSONObject("album")?.str("name").orEmpty().ifBlank { item.str("albumName") }
                    ),
                    albumId = item.optInt("albumId", item.optJSONObject("album")?.optInt("id") ?: 0)
                        .takeIf { it > 0 }?.toString().orEmpty(),
                    duration = item.optInt("duration"),
                    bitrate = 192,
                    source = source.id,
                    url = audioUrl,
                    ext = "mp3",
                    cover = cover,
                    link = "https://www.jamendo.com/track/$id",
                )
            )
        }
        if (extractV3ClientId().isEmpty()) indexWebAlbums(songs)
        return songs
    }

    private fun extractJamendoAudioUrl(item: JSONObject, quality: AudioQuality): String =
        extractJamendoAudioUrls(item, quality).firstOrNull().orEmpty()

    internal fun extractJamendoAudioUrls(item: JSONObject, quality: AudioQuality): List<String> {
        val stream = item.optJSONObject("stream")
        val dl = item.optJSONObject("download")?.takeIf {
            !item.has("audiodownload_allowed") || item.optBoolean("audiodownload_allowed")
        }
        val raw = if (quality == AudioQuality.LOW || quality == AudioQuality.STANDARD) {
            listOfNotNull(
                stream?.str("mp3"),
                stream?.str("mp31"),
                stream?.str("mp32"),
                dl?.str("mp3"),
            )
        } else {
            listOfNotNull(
                dl?.str("flac"),
                dl?.str("mp32"),
                dl?.str("mp3"),
                stream?.str("mp32"),
                stream?.str("mp33"),
                stream?.str("mp3"),
                stream?.str("ogg"),
                dl?.str("ogg"),
            )
        }
        return raw.filter { it.startsWith("http") }.distinct()
    }

    private fun extractJamendoCover(coverObj: JSONObject?): String {
        if (coverObj == null) return ""
        val big = coverObj.optJSONObject("big") ?: coverObj
        return big.firstStr("size300", "size500", "size200", "size100").ensureHttps()
    }

    companion object {
        // parseInt("288174867").toString(36) == "4rkl5f"
        private const val DEFAULT_JAM_VERSION = "4rkl5f"
    }
}

// --- 5. JOOX ---

class JooxProvider(
    initialCookie: String = "",
    private val searchRequest: (String) -> JSONObject? = { parseJsonObjectOrNull(HttpClientFactory.getString(it)) },
) : MusicProvider {
    override val source: MusicSource = MusicSource.JOOX

    private val region = Locale.getDefault().country.lowercase(Locale.ROOT)
        .takeIf { it in setOf("hk", "mo", "th", "my", "id") } ?: "hk"

    private fun searchPublic(keyword: String): JSONObject? {
        val query = HttpClientFactory.urlEncode(keyword.trim())
        return searchRequest("https://cache.api.joox.com/openjoox/v3/search?country=$region&lang=zh_cn&keyword=$query")
            ?.takeIf { it.optInt("error_code") == 0 }
    }

    // The public response is a bounded snapshot. Slice the distinct rows without repeating page 1.
    private fun <T> List<T>.pageOf(limit: Int, page: Int): List<T> {
        val size = limit.coerceIn(1, 30)
        val offset = (page - 1L) * size
        if (offset < 0 || offset >= this.size) return emptyList()
        return drop(offset.toInt()).take(size)
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int) =
        searchCollections(keyword, limit, page, album = true)

    override fun searchPlaylists(keyword: String, limit: Int, page: Int) =
        searchCollections(keyword, limit, page, album = false)

    private fun searchCollections(keyword: String, limit: Int, page: Int, album: Boolean): List<Playlist> {
        if (keyword.isBlank() || limit <= 0 || page < 1) return emptyList()
        val response = searchPublic(keyword) ?: return emptyList()
        return parseCollections(response, album).pageOf(limit, page)
    }

    internal fun parseCollections(response: JSONObject, album: Boolean): List<Playlist> {
        val result = mutableListOf<Playlist>()
        val key = if (album) "album" else "editor_playlist"
        response.optJSONArray("section_list")?.forEachObject { section ->
            section.optJSONArray("item_list")?.forEachObject row@{ row ->
                val info = row.optJSONObject(key) ?: return@row
                val ref = CollectionRef(source, "$region|${info.str("id")}", album)
                val page = ref.page() ?: return@row
                if (info.str("name").isBlank()) return@row
                val artist = info.optJSONArray("artist_list")?.optJSONObject(0)?.str("name").orEmpty()
                result += Playlist(
                    ref.id, info.str("name"), source = source.id, link = page, creator = artist,
                    cover = info.optJSONArray("images")?.optJSONObject(0)?.str("url").orEmpty().ensureHttps(),
                    isAlbum = album,
                )
            }
        }
        return result.distinctBy { it.id }
    }

    override fun getPlaylistDetail(playlistId: String) =
        PublicCollections.detail(CollectionRef(source, playlistId))

    override fun getAlbumDetail(albumId: String) =
        PublicCollections.detail(CollectionRef(source, if ('|' in albumId) albumId else "$region|$albumId", album = true))

    @Volatile
    private var cookie: String = initialCookie.trim().ifEmpty { DEFAULT_COOKIE }

    override fun updateCookie(cookie: String) {
        this.cookie = cookie.trim().ifEmpty { DEFAULT_COOKIE }
    }

    private fun headers(): Map<String, String> = mapOf(
        "User-Agent" to HttpClientFactory.UA_CHROME,
        "Cookie" to cookie,
        "X-Forwarded-For" to "36.73.34.109",
        "Origin" to "https://www.joox.com",
        "Referer" to "https://www.joox.com/",
    )

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        if (keyword.isBlank() || limit <= 0 || page < 1) return emptyList()
        val sections = searchPublic(keyword)?.optJSONArray("section_list") ?: return emptyList()
        val songs = mutableListOf<Song>()
        sections.forEachObject { sec ->
            sec.optJSONArray("item_list")?.forEachObject { items ->
                items.optJSONArray("song")?.forEachObject row@{ s ->
                    val info = s.optJSONObject("song_info") ?: return@row
                    val id = info.str("id")
                    if (!PublicCollections.validJooxId(id) || info.str("name").isBlank()) return@row
                    val ar = mutableListOf<String>()
                    info.optJSONArray("artist_list")?.forEachObject { a -> ar.add(a.str("name")) }
                    val cover = info.optJSONArray("images")?.optJSONObject(0)?.str("url").orEmpty().ensureHttps()
                    songs.add(
                        Song(
                            id = id,
                            name = info.str("name"),
                            artist = ar.joinToString(" / "),
                            album = info.str("album_name"),
                            albumId = info.str("album_id"),
                            duration = info.optInt("play_duration"),
                            bitrate = 320,
                            source = source.id,
                            ext = "mp3",
                            cover = cover,
                            link = "https://www.joox.com/$region/single/${HttpClientFactory.urlEncode(id)}",
                            extra = mapOf("songid" to id, "country" to region),
                            isVip = info.optInt("vip_flag") != 0,
                        )
                    )
                }
            }
        }
        return songs.distinctBy { it.id }.pageOf(limit, page)
    }

    /** 调用 openjoox2 签名 track 接口，同时为取流、歌词、单曲详情复用。 */
    internal fun fetchOpenJooxTrack(songId: String): JSONObject? {
        if (songId.isBlank()) return null
        return try {
            val map = HttpClientFactory.parseCookieMap(cookie)
            val uid = map["wmid"] ?: "142420656"
            val usk = map["session_key"] ?: "2a5d97d05dc8fe238150184eaf3519ad"
            val ordered = listOf(
                "country" to "sg",
                "lang" to "zh_cn",
                "lyric" to "1",
                "fs" to "1",
                "im" to "0",
                "uid" to uid,
                "usk" to usk,
                "id" to songId,
            )
            val secret = CryptoUtils.jooxTrackSecret(ordered)
            val query = ordered.dropLast(1).joinToString("&") { (k, v) -> "$k=${CryptoUtils.jooxPercentEncode(v)}" } + "&secret=$secret"
            val pathId = songId.replace("/", "_")
            parseJsonObjectOrNull(
                HttpClientFactory.getString("https://cache.api.joox.com/openjoox2/v1/track/$pathId?$query", headers = headers())
            )
        } catch (_: Exception) {
            null
        }
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val songId = song.extra["songid"]?.ifBlank { null } ?: song.id
        // Try openjoox2 signed track endpoint first
        val track = fetchOpenJooxTrack(songId)
        if (track != null) {
            pickJooxStreamFromTrack(track, quality)?.let { return it }
        }
        // Fallback legacy web_get_songinfo
        return try {
            val raw = HttpClientFactory.getString(
                "https://api.joox.com/web-fcgi-bin/web_get_songinfo?songid=${HttpClientFactory.urlEncode(songId)}&lang=zh_cn&country=sg",
                headers = headers(),
            )
            val obj = parseJsonObjectOrNull(HttpClientFactory.unwrapJsonp(raw.trimEnd(';'))) ?: return null
            val r320 = obj.str("r320Url")
            val r192 = obj.str("r192Url")
            val mp3 = obj.str("mp3Url")
            val m4a = obj.str("m4aUrl")
            val ordered = listOf(r320 to 320, r192 to 192, mp3 to 128, m4a to 96)
                .filter { it.first.startsWith("http") }
            val picked = ordered.firstOrNull() ?: return null
            val isTrial = (obj.optInt("pay_track") != 0 && r320.isEmpty() && r192.isEmpty()) ||
                picked.first.contains("preview", ignoreCase = true) ||
                picked.first.contains("trial", ignoreCase = true)
            ResolvedStream(
                url = picked.first,
                ext = inferExtFromUrl(picked.first, "mp3"),
                bitrate = picked.second,
                headers = headers(),
                backupUrls = ordered.drop(1).map { it.first }.distinct(),
                isPreview = isTrial,
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun pickJooxStreamFromTrack(track: JSONObject, quality: AudioQuality): ResolvedStream? {
        val playList = track.optJSONArray("play_url_list") ?: return null
        if (playList.length() == 0) return null
        val preferredStart = when (quality) {
            AudioQuality.LOW, AudioQuality.PREVIEW -> playList.length() - 1
            AudioQuality.STANDARD, AudioQuality.HIGHER -> minOf(2, playList.length() - 1)
            AudioQuality.HIGH, AudioQuality.ULTRA -> minOf(1, playList.length() - 1)
            else -> 0
        }
        val order = buildList {
            for (i in preferredStart until playList.length()) add(i)
            for (i in preferredStart - 1 downTo 0) add(i)
        }
        val valid = order.mapNotNull { idx ->
            val u = HttpClientFactory.htmlUnescape(playList.optString(idx)).trim()
            if (u.startsWith("http")) idx to u else null
        }
        val (pickedIdx, primaryUrl) = valid.firstOrNull() ?: return null
        val br = when (pickedIdx) {
            0 -> 320
            1 -> 192
            2 -> 128
            else -> 64
        }
        val isTrial = track.optInt("is_preview", 0) == 1 ||
            primaryUrl.contains("preview", ignoreCase = true) ||
            primaryUrl.contains("trial", ignoreCase = true)
        return ResolvedStream(
            url = primaryUrl,
            ext = inferExtFromUrl(primaryUrl, "mp3"),
            bitrate = br,
            headers = headers(),
            backupUrls = valid.drop(1).map { it.second }.distinct(),
            isPreview = isTrial,
        )
    }

    /** openjoox2 的 lrc_content 是 base64 编码的 LRC 文本；非 base64 时按原文解析。 */
    internal fun decodeJooxLyric(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t.startsWith("[") || t.startsWith("{")) return t
        return runCatching {
            val bytes = CryptoUtils.base64Decode(t.filterNot { it.isWhitespace() })
            bytes.decodeToString(throwOnInvalidSequence = true).takeUnless { it.any { ch -> ch.isISOControl() && !ch.isWhitespace() } }
        }.getOrNull() ?: t
    }

    internal fun parseJooxLyrics(data: JSONObject?): ParsedLyrics {
        if (data == null || data.optInt("error_code", 0) != 0) return ParsedLyrics()
        fun track(key: String) = LyricParser.parseMusic(decodeJooxLyric(data.lyricText(key)))
        fun caption(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
            track(key).takeIf { it.isTimed && !it.isEmpty }?.lines
        }.orEmpty()
        return combineExtraLyrics(
            track("lrc_content"), track("lyric"),
            caption("trans_content", "trans", "translation"), caption("roma_content", "roma", "romaji"),
        )
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        val songId = song.extra["songid"]?.ifBlank { null } ?: song.id
        if (songId.isBlank()) return ParsedLyrics()
        val primary = runCatching { parseJooxLyrics(fetchOpenJooxTrack(songId)) }.getOrDefault(ParsedLyrics())
        if (primary.isTimed && !primary.isEmpty) return primary
        return try {
            val raw = HttpClientFactory.getString(
                "https://api.joox.com/web-fcgi-bin/web_lyric?musicid=${HttpClientFactory.urlEncode(songId)}&lang=zh_cn&country=sg",
                headers = headers(),
            )
            val web = parseJsonObjectOrNull(HttpClientFactory.unwrapJsonp(raw.trimEnd(';')))
            parseJooxLyrics(web).takeUnless { it.isEmpty } ?: primary
        } catch (_: Exception) {
            primary
        }
    }

    override fun getSongById(songId: String): Song? {
        fetchOpenJooxTrack(songId)?.let { obj ->
            val name = obj.str("name")
            if (name.isNotEmpty()) {
                val ar = mutableListOf<String>()
                obj.optJSONArray("artist_list")?.forEachObject { a -> a.str("name").takeIf { it.isNotEmpty() }?.let { ar.add(it) } }
                val cover = obj.optJSONArray("images")?.optJSONObject(0)?.str("url").orEmpty().ensureHttps()
                return Song(
                    id = songId,
                    name = name,
                    artist = ar.joinToString(" / "),
                    album = obj.str("album_name"),
                    albumId = obj.str("album_id"),
                    duration = obj.optInt("play_duration"),
                    bitrate = 320,
                    source = source.id,
                    ext = "mp3",
                    cover = cover,
                    link = "https://www.joox.com/hk/single/$songId",
                    extra = mapOf("songid" to songId),
                    isVip = obj.optInt("vip_flag") != 0,
                )
            }
        }
        return try {
            val raw = HttpClientFactory.getString(
                "https://api.joox.com/web-fcgi-bin/web_get_songinfo?songid=${HttpClientFactory.urlEncode(songId)}&lang=zh_cn&country=sg",
                headers = headers(),
            )
            val obj = parseJsonObjectOrNull(HttpClientFactory.unwrapJsonp(raw.trimEnd(';'))) ?: return null
            val name = obj.firstStr("msong", "songName")
            if (name.isEmpty()) return null
            Song(
                id = songId,
                name = name,
                artist = obj.firstStr("msinger", "singerName"),
                album = obj.str("malbum"),
                duration = obj.optInt("minterval"),
                bitrate = 320,
                source = source.id,
                ext = "mp3",
                cover = obj.str("imgSrc").ensureHttps(),
                link = "https://www.joox.com/hk/single/$songId",
                extra = mapOf("songid" to songId),
            )
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val DEFAULT_COOKIE = "wmid=142420656; user_type=1; country=id; session_key=2a5d97d05dc8fe238150184eaf3519ad;"
    }
}

// --- 6. Apple Music ---

class AppleProvider(
    initialCookie: String = "",
    private val lookup: (String) -> JSONArray? = { parseJsonObjectOrNull(HttpClientFactory.getString(it))?.optJSONArray("results") },
) : MusicProvider {
    override val source: MusicSource = MusicSource.APPLE

    // Preserve the storefront of a displayed result while keeping legacy numeric IDs intact.
    private val storefronts = TimedLruCache<String, String>(512, 15 * 60_000L)
    private val defaultCountries = listOf("cn", "hk", "us")

    private fun countriesFor(id: String): List<String> =
        (listOfNotNull(storefronts.get(id)) + defaultCountries).distinct()

    private fun rememberRegion(song: Song) {
        val country = song.extra["country"] ?: return
        storefronts.put(song.id, country)
        if (song.albumId.isNotEmpty()) storefronts.put(song.albumId, country)
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        if (page < 1 || limit <= 0) return emptyList()
        val size = limit.coerceAtMost(30)
        val offset = (page - 1L) * size
        if (offset >= 200) return emptyList()
        val html = HttpClientFactory.getString("https://music.apple.com/cn/new/top-charts/playlists")
        return PublicCollections.list(html, source, keyword, size, offset.toInt())
    }

    override fun getPlaylistDetail(playlistId: String) =
        PublicCollections.detail(CollectionRef(source, playlistId))?.also { it.second.forEach(::rememberRegion) }

    @Volatile
    private var cookie: String = initialCookie.trim()

    override fun updateCookie(cookie: String) {
        this.cookie = cookie.trim()
    }

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        if (keyword.isBlank() || limit <= 0 || page < 1) return emptyList()
        val q = HttpClientFactory.urlEncode(keyword.trim())
        val lim = limit.coerceAtMost(30)
        val offset = (page - 1L) * lim
        val songs = mutableListOf<Song>()
        val seenIds = HashSet<String>()

        // Query CN first, then HK / US fallback so catalogs missing in CN storefront (e.g. Jay Chou) still resolve
        for (country in defaultCountries) {
            if (songs.size >= lim) break
            val url = "https://itunes.apple.com/search?term=$q&media=music&entity=song&country=$country&limit=$lim&offset=$offset"
            val arr = runCatching { lookup(url) }.getOrNull() ?: continue
            arr.forEachObject { item ->
                parseItunesSong(item, country)?.let { song ->
                    if (songs.size < lim && seenIds.add(song.id)) {
                        rememberRegion(song)
                        songs.add(song)
                    }
                }
            }
            if (songs.size >= minOf(lim, 5)) break
        }
        return songs
    }

    override fun searchAlbums(keyword: String, limit: Int, page: Int): List<Playlist> {
        if (keyword.isBlank() || limit <= 0 || page < 1) return emptyList()
        val q = HttpClientFactory.urlEncode(keyword.trim())
        val lim = limit.coerceAtMost(20)
        val offset = (page - 1L) * lim
        val albums = mutableListOf<Playlist>()
        val seenIds = HashSet<String>()

        for (country in defaultCountries) {
            if (albums.size >= lim) break
            val url = "https://itunes.apple.com/search?term=$q&media=music&entity=album&country=$country&limit=$lim&offset=$offset"
            val arr = runCatching { lookup(url) }.getOrNull() ?: continue
            arr.forEachObject { item ->
                val id = item.optLong("collectionId").takeIf { it > 0 }?.toString() ?: return@forEachObject
                val name = item.str("collectionName")
                if (albums.size >= lim || name.isEmpty() || !seenIds.add(id)) return@forEachObject
                storefronts.put(id, country)
                albums.add(
                    Playlist(
                        id = id,
                        name = name,
                        cover = item.str("artworkUrl100").replace("100x100bb", "500x500bb").ensureHttps(),
                        trackCount = item.optInt("trackCount"),
                        creator = item.str("artistName"),
                        source = source.id,
                        link = item.str("collectionViewUrl").ifBlank { "https://music.apple.com/$country/album/$id" },
                        isAlbum = true,
                        extra = mapOf("country" to country),
                    )
                )
            }
            if (albums.size >= minOf(lim, 4)) break
        }
        return albums.take(lim)
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? =
        resolveStream(song, quality, forceRefresh = false)

    override fun resolveStream(song: Song, quality: AudioQuality, forceRefresh: Boolean): ResolvedStream? {
        val direct = song.url.ifBlank { song.extra["preview_url"].orEmpty() }
        if (!forceRefresh && direct.startsWith("http")) {
            return ResolvedStream(url = direct, ext = "m4a", bitrate = 256, isPreview = true)
        }
        val preferredCountry = song.extra["country"]?.ifBlank { null }
        val countries = listOfNotNull(preferredCountry, "cn", "hk", "us").distinct()
        for (country in countries) {
            try {
                val res = parseJsonObjectOrNull(
                    HttpClientFactory.getString("https://itunes.apple.com/lookup?id=${HttpClientFactory.urlEncode(song.id)}&country=$country")
                )?.optJSONArray("results")?.optJSONObject(0) ?: continue
                val preview = res.str("previewUrl")
                if (preview.startsWith("http")) {
                    return ResolvedStream(url = preview, ext = "m4a", bitrate = 256, isPreview = true)
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    override fun getSongById(songId: String): Song? {
        val id = songId.trim().toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        for (country in countriesFor(id)) {
            val arr = runCatching { lookup("https://itunes.apple.com/lookup?id=$id&country=$country") }.getOrNull() ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.str("wrapperType") == "track" || item.optLong("trackId") > 0L) {
                    val parsed = parseItunesSong(item, country)
                    if (parsed?.id == id) return parsed.also(::rememberRegion)
                }
            }
        }
        return null
    }

    override fun getAlbumDetail(albumId: String): Pair<Playlist, List<Song>>? {
        val id = albumId.substringAfter('|').trim().toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val countries = if ('|' in albumId) {
            if (CollectionRef(source, albumId, album = true).page() == null) return null
            listOf(albumId.substringBefore('|'))
        } else countriesFor(id)
        for (country in countries) {
            val arr = runCatching {
                lookup("https://itunes.apple.com/lookup?id=$id&entity=song&country=$country&limit=200")
            }.getOrNull() ?: continue
            if (arr.length() == 0) continue
            var colObj: JSONObject? = null
            val songs = mutableListOf<Song>()
            arr.forEachObject { item ->
                if (item.str("collectionId") != id) return@forEachObject
                when (item.str("wrapperType")) {
                    "collection" -> colObj = item
                    "track" -> parseItunesSong(item, country)?.let { songs.add(it) }
                }
            }
            if (songs.isNotEmpty()) {
                val album = Playlist(
                    id = id,
                    name = colObj?.str("collectionName").orEmpty().ifBlank { songs.first().album },
                    cover = colObj?.str("artworkUrl100").orEmpty().replace("100x100bb", "500x500bb").ensureHttps()
                        .ifBlank { songs.firstOrNull()?.cover.orEmpty() },
                    trackCount = colObj?.optInt("trackCount")?.takeIf { it > 0 } ?: songs.size,
                    creator = colObj?.str("artistName").orEmpty().ifBlank { songs.firstOrNull()?.artist.orEmpty() },
                    source = source.id,
                    link = colObj?.str("collectionViewUrl").orEmpty().ifBlank { "https://music.apple.com/$country/album/$id" },
                    isAlbum = true,
                    extra = mapOf("country" to country),
                )
                songs.forEach(::rememberRegion)
                return album to songs.distinctBy { it.id }
            }
        }
        return null
    }

    override fun getTopLists(): List<TopList> {
        val regions = listOf(
            "cn" to "中国内地", "hk" to "中国香港", "tw" to "中国台湾", "us" to "美国",
            "jp" to "日本", "kr" to "韩国", "gb" to "英国", "sg" to "新加坡",
        )
        return regions.map { (code, name) ->
            TopList(
                id = "most-played:songs:$code",
                name = "$name Top 100",
                description = "Apple Music · ${name}热门歌曲 Top 100",
                updateFrequency = "每日更新",
                trackCount = 100,
                source = source.id,
                link = "https://music.apple.com/$code/new/top-charts",
                group = "全球 Top 100",
            )
        }
    }

    override fun getTopListSongs(topListId: String, limit: Int): List<Song> {
        val storefront = topListId.substringAfterLast(':').ifBlank { "cn" }
        val count = limit.coerceIn(1, 100)
        val urls = listOf(
            "https://rss.marketingtools.apple.com/api/v2/$storefront/music/most-played/$count/songs.json",
            "https://rss.applemarketingtools.com/api/v2/$storefront/music/most-played/$count/songs.json",
        )
        var results: JSONArray? = null
        for (u in urls) {
            try {
                results = parseJsonObjectOrNull(HttpClientFactory.getString(u))
                    ?.optJSONObject("feed")?.optJSONArray("results")
                if (results != null && results.length() > 0) break
            } catch (_: Exception) {
            }
        }
        if (results == null) return emptyList()
        val songs = mutableListOf<Song>()
        var rank = 0
        results.forEachObject { item ->
            val id = item.str("id")
            if (id.isEmpty()) return@forEachObject
            rank++
            songs.add(
                Song(
                    id = id,
                    name = item.str("name"),
                    artist = item.str("artistName"),
                    source = source.id,
                    ext = "m4a",
                    cover = item.str("artworkUrl100").replace("100x100bb", "500x500bb").ensureHttps(),
                    link = item.str("url"),
                    extra = mapOf("rank" to rank.toString(), "country" to storefront),
                )
            )
        }
        songs.forEach(::rememberRegion)
        return songs
    }

    private fun parseItunesSong(item: JSONObject, country: String): Song? {
        if (item.str("kind", "song") != "song") return null
        val id = item.str("trackId").toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        val name = item.str("trackName")
        if (name.isEmpty()) return null
        val preview = item.str("previewUrl")
        val cover = item.str("artworkUrl100").replace("100x100bb", "500x500bb").ensureHttps()
        return Song(
            id = id,
            name = name,
            artist = item.str("artistName"),
            album = item.str("collectionName"),
            albumId = item.optLong("collectionId").takeIf { it > 0 }?.toString().orEmpty(),
            duration = item.optInt("trackTimeMillis") / 1000,
            bitrate = 256,
            source = source.id,
            url = preview,
            ext = "m4a",
            cover = cover,
            link = item.str("trackViewUrl"),
            extra = buildMap {
                put("country", country)
                if (preview.isNotEmpty()) put("preview_url", preview)
            },
        )
    }
}

// --- Shared safe JSON & SSR helpers ---

internal fun parseJsonObjectOrNull(raw: String?): JSONObject? {
    val trimmed = raw?.trim().orEmpty()
    if (!trimmed.startsWith("{")) return null
    return runCatching { JSONObject(trimmed) }.getOrNull()
}

internal fun parseJsonArrayOrNull(raw: String?): JSONArray? {
    val trimmed = raw?.trim().orEmpty()
    if (!trimmed.startsWith("[")) return null
    return runCatching { JSONArray(trimmed) }.getOrNull()
}

/**
 * Extracts a balanced `{ ... }` JSON object assigned right after [marker] in an HTML/script payload,
 * handling string literals and escape sequences cleanly even when followed by `; window.foo = ...`.
 */
internal fun extractBalancedJsonAfter(text: String, marker: String): JSONObject? {
    val markerIdx = text.indexOf(marker)
    if (markerIdx < 0) return null
    val braceStart = text.indexOf('{', markerIdx + marker.length)
    if (braceStart < 0) return null

    var depth = 0
    var inString = false
    var escaped = false
    for (i in braceStart until text.length) {
        val c = text[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                inString = false
            }
        } else {
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return parseJsonObjectOrNull(text.substring(braceStart, i + 1))
                    }
                }
            }
        }
    }
    return null
}
