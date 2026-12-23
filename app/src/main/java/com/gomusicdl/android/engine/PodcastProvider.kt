package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.TopList
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class CuratedPodcast(
    val id: String,
    val name: String,
    val author: String,
    val feedUrl: String,
    val cover: String,
    val categoryId: String,
    val levelTag: String,
    val description: String,
)

/**
 * English Podcast & Listening Provider:
 * - Curated English-learning & news/tech RSS shows (ready out of the box)
 * - Apple Podcasts (iTunes Search API) show & episode search (no API key or login needed)
 * - Manual RSS 2.0 / Atom / Apple Podcasts link subscription
 * - Podcasting 2.0 `<podcast:transcript>` (SRT / WebVTT / JSON / plain) & show-notes to synced lyrics
 */
class PodcastProvider : MusicProvider {

    override val source: MusicSource = MusicSource.PODCAST

    private val feedCache = TimedLruCache<String, Pair<Playlist, List<Song>>>(
        maxEntries = 12,
        ttlMs = FEED_CACHE_TTL_MS,
    )

    private val transcriptCache = TimedLruCache<String, ParsedLyrics>(
        maxEntries = 16,
        ttlMs = TRANSCRIPT_CACHE_TTL_MS,
    )

    override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
        val q = keyword.trim()
        if (q.isEmpty()) return emptyList()
        val fetchLimit = (limit * page).coerceIn(10, 100)
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcastEpisode&limit=$fetchLimit&term=${encodeUrl(q)}"
        val root = runCatching { JSONObject(HttpClientFactory.getString(url, headers = PODCAST_HEADERS)) }.getOrNull()
            ?: return emptyList()
        val results = root.optJSONArray("results") ?: return emptyList()
        val startIdx = ((page - 1).coerceAtLeast(0)) * limit
        if (startIdx >= results.length()) return emptyList()
        val out = mutableListOf<Song>()
        for (i in startIdx until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val episodeUrl = item.str("episodeUrl").ifBlank { item.str("previewUrl") }.ensureHttps()
            if (episodeUrl.isBlank()) continue
            val trackName = item.str("trackName")
            if (trackName.isBlank()) continue
            val showName = item.str("collectionName")
            val artist = item.str("artistName").ifBlank { showName }
            val cover = item.firstStr("artworkUrl600", "artworkUrl160", "artworkUrl100").ensureHttps()
            val durationSec = (item.optLong("trackTimeMillis", 0L) / 1000L).toInt().coerceAtLeast(0)
            val trackId = item.str("trackId").ifBlank { stableEpisodeId(episodeUrl, trackName) }
            val feedUrl = item.str("feedUrl").ensureHttps()
            val desc = item.str("description").ifBlank { item.str("shortDescription") }
            val ext = inferExtFromUrl(episodeUrl, item.str("episodeFileExtension").ifBlank { "mp3" })
            val extra = buildMap {
                if (feedUrl.isNotBlank()) put(EXTRA_FEED_URL, feedUrl)
                if (desc.isNotBlank()) put(EXTRA_SHOWNOTES, desc.take(MAX_SHOWNOTES_CHARS))
                val releaseDate = item.str("releaseDate")
                if (releaseDate.isNotBlank()) put(EXTRA_PUB_DATE, releaseDate.take(10))
            }
            out.add(
                Song(
                    id = trackId,
                    name = trackName,
                    artist = artist.ifBlank { "Podcast" },
                    album = showName,
                    duration = durationSec,
                    source = source.id,
                    url = episodeUrl,
                    ext = ext,
                    cover = cover,
                    link = item.str("trackViewUrl").ifBlank { feedUrl },
                    extra = extra,
                )
            )
            if (out.size >= limit) break
        }
        return out
    }

    override fun searchPlaylists(keyword: String, limit: Int, page: Int): List<Playlist> {
        val q = keyword.trim()
        if (q.isEmpty()) return emptyList()
        val fetchLimit = (limit * page).coerceIn(10, 80)
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=$fetchLimit&term=${encodeUrl(q)}"
        val root = runCatching { JSONObject(HttpClientFactory.getString(url, headers = PODCAST_HEADERS)) }.getOrNull()
            ?: return emptyList()
        val results = root.optJSONArray("results") ?: return emptyList()
        val startIdx = ((page - 1).coerceAtLeast(0)) * limit
        if (startIdx >= results.length()) return emptyList()
        val out = mutableListOf<Playlist>()
        for (i in startIdx until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val feedUrl = item.str("feedUrl").ensureHttps()
            if (feedUrl.isBlank()) continue
            val name = item.str("collectionName").ifBlank { item.str("trackName") }
            if (name.isBlank()) continue
            val author = item.str("artistName")
            val cover = item.firstStr("artworkUrl600", "artworkUrl100").ensureHttps()
            val trackCount = item.optInt("trackCount", 0)
            val genre = item.str("primaryGenreName")
            val itunesId = item.str("collectionId")
            out.add(
                Playlist(
                    id = feedUrl,
                    name = name,
                    cover = cover,
                    trackCount = trackCount,
                    creator = author,
                    description = if (genre.isNotBlank()) "$genre · Apple Podcasts" else "Apple Podcasts",
                    source = source.id,
                    link = item.str("collectionViewUrl").ifBlank { feedUrl },
                    extra = buildMap {
                        put(EXTRA_FEED_URL, feedUrl)
                        if (itunesId.isNotBlank()) put("itunesId", itunesId)
                    },
                )
            )
            if (out.size >= limit) break
        }
        return out
    }

    override fun getTopLists(): List<TopList> {
        return CURATED_PODCASTS.map { item ->
            TopList(
                id = item.feedUrl,
                name = item.name,
                cover = item.cover,
                description = item.description,
                updateFrequency = item.levelTag,
                source = source.id,
                link = item.feedUrl,
                group = item.categoryId,
                extra = mapOf(EXTRA_FEED_URL to item.feedUrl, "presetId" to item.id),
            )
        }
    }

    override fun getTopListSongs(topListId: String, limit: Int): List<Song> {
        val detail = getPlaylistDetail(topListId) ?: return emptyList()
        return detail.second.take(limit.coerceIn(1, MAX_EPISODES))
    }

    override fun getPlaylistCategories(): List<PlaylistCategory> {
        return CATEGORIES.map { (id, label) ->
            val count = if (id == CAT_ALL) CURATED_PODCASTS.size else CURATED_PODCASTS.count { it.categoryId == id }
            PlaylistCategory(
                id = id,
                name = label,
                source = source.id,
                count = count,
                hot = id == CAT_BEGINNER || id == CAT_DAILY,
            )
        }
    }

    override fun getCategoryPlaylists(categoryId: String, page: Int, limit: Int): List<Playlist> {
        if (page > 1) return emptyList()
        val list = if (categoryId.isBlank() || categoryId == CAT_ALL) {
            CURATED_PODCASTS
        } else {
            CURATED_PODCASTS.filter { it.categoryId == categoryId }
        }
        return list.take(limit).map { item ->
            Playlist(
                id = item.feedUrl,
                name = item.name,
                cover = item.cover,
                creator = "${item.author} · ${item.levelTag}",
                description = item.description,
                source = source.id,
                link = item.feedUrl,
                extra = mapOf(EXTRA_FEED_URL to item.feedUrl, "presetId" to item.id),
            )
        }
    }

    override fun getPlaylistDetail(playlistId: String): Pair<Playlist, List<Song>>? {
        val feedUrl = resolveFeedUrl(playlistId) ?: return null
        feedCache.get(feedUrl)?.let { return it }

        val xml = runCatching {
            HttpClientFactory.getString(feedUrl, headers = PODCAST_HEADERS)
        }.getOrNull() ?: return null

        val preset = CURATED_PODCASTS.firstOrNull { it.feedUrl.equals(feedUrl, ignoreCase = true) }
        val parsed = parseRssFeed(
            xml = xml,
            feedUrl = feedUrl,
            fallbackTitle = preset?.name.orEmpty(),
            fallbackAuthor = preset?.author.orEmpty(),
            fallbackCover = preset?.cover.orEmpty(),
            maxEpisodes = MAX_EPISODES,
        ) ?: return null

        feedCache.put(feedUrl, parsed)
        return parsed
    }

    override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream? {
        val directUrl = song.url.trim().ensureHttps()
        if (directUrl.startsWith("http://") || directUrl.startsWith("https://")) {
            return ResolvedStream(
                url = directUrl,
                ext = inferExtFromUrl(directUrl, song.ext.ifBlank { "mp3" }),
                bitrate = song.bitrate,
                size = song.size,
                headers = mapOf("User-Agent" to PODCAST_USER_AGENT),
            )
        }
        val feedUrl = song.extra[EXTRA_FEED_URL].orEmpty()
        if (feedUrl.isBlank()) return null
        val (_, episodes) = getPlaylistDetail(feedUrl) ?: return null
        val match = episodes.firstOrNull { it.id == song.id }
            ?: episodes.firstOrNull { it.name.equals(song.name, ignoreCase = true) }
            ?: return null
        val resolved = match.url.trim().ensureHttps()
        if (resolved.isBlank()) return null
        return ResolvedStream(
            url = resolved,
            ext = inferExtFromUrl(resolved, match.ext.ifBlank { "mp3" }),
            bitrate = match.bitrate,
            size = match.size,
            headers = mapOf("User-Agent" to PODCAST_USER_AGENT),
        )
    }

    override fun getLyrics(song: Song): ParsedLyrics {
        transcriptCache.get(song.uniqueKey)?.let { return it }

        var transcriptUrl = song.extra[EXTRA_TRANSCRIPT_URL].orEmpty().ensureHttps()
        var transcriptType = song.extra[EXTRA_TRANSCRIPT_TYPE].orEmpty()
        var shownotes = song.extra[EXTRA_SHOWNOTES].orEmpty()
        var durationSec = song.duration

        // If episode came from Apple Podcasts episode search (which omits <podcast:transcript>),
        // lazily check its RSS feed for an official timed transcript.
        if (transcriptUrl.isBlank()) {
            val feedUrl = song.extra[EXTRA_FEED_URL].orEmpty()
            if (feedUrl.isNotBlank()) {
                val episodes = runCatching { getPlaylistDetail(feedUrl)?.second }.getOrNull().orEmpty()
                val matched = episodes.firstOrNull {
                    it.url.equals(song.url, ignoreCase = true) ||
                        it.id == song.id ||
                        it.name.equals(song.name, ignoreCase = true)
                }
                if (matched != null) {
                    transcriptUrl = matched.extra[EXTRA_TRANSCRIPT_URL].orEmpty().ensureHttps()
                    transcriptType = matched.extra[EXTRA_TRANSCRIPT_TYPE].orEmpty()
                    if (shownotes.length < matched.extra[EXTRA_SHOWNOTES].orEmpty().length) {
                        shownotes = matched.extra[EXTRA_SHOWNOTES].orEmpty()
                    }
                    if (durationSec <= 0) durationSec = matched.duration
                }
            }
        }

        if (transcriptUrl.isNotBlank()) {
            val rawTranscript = runCatching {
                HttpClientFactory.getString(transcriptUrl, headers = PODCAST_HEADERS)
            }.getOrNull().orEmpty()
            if (rawTranscript.isNotBlank()) {
                val parsed = LyricParser.parsePodcastTranscript(rawTranscript, transcriptType, durationSec)
                if (!parsed.isEmpty) {
                    transcriptCache.put(song.uniqueKey, parsed)
                    return parsed
                }
            }
        }

        if (shownotes.isNotBlank()) {
            val fallback = LyricParser.parsePlainTextAsLyrics(shownotes, durationSec)
            if (!fallback.isEmpty) {
                transcriptCache.put(song.uniqueKey, fallback)
                return fallback
            }
        }
        return ParsedLyrics()
    }

    /**
     * Resolves any supported podcast identifier (direct RSS URL, Apple Podcasts URL,
     * numeric Apple collection ID, or curated preset ID) into a concrete RSS feed URL.
     */
    fun resolveFeedUrl(input: String): String? {
        val raw = input.trim()
        if (raw.isEmpty()) return null

        CURATED_PODCASTS.firstOrNull {
            it.id.equals(raw, ignoreCase = true) || it.feedUrl.equals(raw, ignoreCase = true)
        }?.let { return it.feedUrl }

        extractApplePodcastId(raw)?.let { collectionId ->
            return lookupApplePodcastFeedUrl(collectionId)
        }

        if (raw.all { it.isDigit() } && raw.length in 5..14) {
            return lookupApplePodcastFeedUrl(raw)
        }

        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        return null
    }

    private fun lookupApplePodcastFeedUrl(collectionId: String): String? {
        val url = "https://itunes.apple.com/lookup?id=$collectionId&entity=podcast"
        val root = runCatching { JSONObject(HttpClientFactory.getString(url, headers = PODCAST_HEADERS)) }.getOrNull()
            ?: return null
        val results = root.optJSONArray("results") ?: return null
        for (i in 0 until results.length()) {
            val feed = results.optJSONObject(i)?.str("feedUrl")?.ensureHttps().orEmpty()
            if (feed.startsWith("http")) return feed
        }
        return null
    }

    companion object {
        const val EXTRA_FEED_URL = "feedUrl"
        const val EXTRA_TRANSCRIPT_URL = "transcriptUrl"
        const val EXTRA_TRANSCRIPT_TYPE = "transcriptType"
        const val EXTRA_SHOWNOTES = "shownotes"
        const val EXTRA_PUB_DATE = "pubDate"

        private const val CAT_ALL = "all"
        private const val CAT_BEGINNER = "beginner"
        private const val CAT_DAILY = "daily"
        private const val CAT_TALKS = "talks"
        private const val CAT_NEWS = "news"
        private const val CAT_TECH = "tech"

        private const val MAX_EPISODES = 80
        private const val MAX_SHOWNOTES_CHARS = 8_000
        private const val FEED_CACHE_TTL_MS = 5 * 60_000L
        private const val TRANSCRIPT_CACHE_TTL_MS = 15 * 60_000L
        private const val PODCAST_USER_AGENT = "GoMusicDL-Android/1.8 (Podcast RSS Client)"
        private val PODCAST_HEADERS = mapOf(
            "User-Agent" to PODCAST_USER_AGENT,
            "Accept" to "application/rss+xml, application/xml, text/xml, application/json, */*",
        )

        private val APPLE_PODCAST_ID_RE = Regex(
            "podcasts\\.apple\\.com/(?:[a-z]{2}/)?podcast/(?:[^/?#]+/)?id(\\d+)",
            RegexOption.IGNORE_CASE,
        )
        private val RSS_URL_HINT_RE = Regex(
            "(\\.rss|\\.xml|/rss\\b|/feed\\b|feeds\\.|rss\\.|megaphone\\.fm|simplecast\\.com|libsyn\\.com|acast\\.com|anchor\\.fm|transistor\\.fm|podbean\\.com|buzzsprout\\.com|audioboom\\.com|files\\.bbci\\.co\\.uk|feeds\\.npr\\.org|voanews\\.com/podcast)",
            RegexOption.IGNORE_CASE,
        )
        private val ITEM_BLOCK_RE = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
        private val ENCLOSURE_TAG_RE = Regex("(?is)<enclosure\\b([^>]*)/?>")
        private val TRANSCRIPT_TAG_RE = Regex("(?is)<podcast:transcript\\b([^>]*)/?>")
        private val ITUNES_IMAGE_RE = Regex("(?is)<itunes:image\\b([^>]*)/?>")
        private val MEDIA_THUMB_RE = Regex("(?is)<media:(?:thumbnail|content)\\b([^>]*)/?>")
        private val CHANNEL_IMAGE_URL_RE = Regex("(?is)<image\\b[^>]*>.*?<url\\b[^>]*>(.*?)</url>.*?</image>")
        private val ATTR_RE = Regex("""([A-Za-z0-9_:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

        val CATEGORIES: List<Pair<String, String>> = listOf(
            CAT_ALL to "全部精选",
            CAT_BEGINNER to "精听入门",
            CAT_DAILY to "日常口语",
            CAT_TALKS to "演讲与故事",
            CAT_NEWS to "国际新闻",
            CAT_TECH to "科技极客",
        )

        val CURATED_PODCASTS: List<CuratedPodcast> = listOf(
            // 精听入门 & 热门首选
            CuratedPodcast(
                id = "all_ears_english",
                name = "All Ears English",
                author = "Lindsay & Michelle",
                feedUrl = "https://feeds.megaphone.fm/allearsenglish",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/cb/a1/13/cba113a7-999d-3c3d-a594-900adb69624e/mza_7992161192502469150.jpg/600x600bb.jpg",
                categoryId = CAT_DAILY,
                levelTag = "美音 · 轻松口语",
                description = "自然流畅的美式日常表达与文化聊天，跑步听不枯燥。",
            ),
            CuratedPodcast(
                id = "npr_up_first",
                name = "NPR Up First",
                author = "NPR",
                feedUrl = "https://feeds.npr.org/510318/podcast.xml",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/0e/35/25/0e352569-e694-81d9-ea55-5f935981c15a/mza_1788275989855583986.png/600x600bb.jpg",
                categoryId = CAT_NEWS,
                levelTag = "美音 · 每日12分钟",
                description = "每天 12 分钟速览全球头条，晨跑通勤必听。",
            ),
            CuratedPodcast(
                id = "ted_talks_daily",
                name = "TED Talks Daily",
                author = "TED",
                feedUrl = "https://feeds.acast.com/public/shows/67587e77c705e441797aff96",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts116/v4/2e/cf/99/2ecf996f-71f7-604f-b0a0-43116b9d6619/mza_10257768296573848480.png/600x600bb.jpg",
                categoryId = CAT_TALKS,
                levelTag = "演讲 · 10~15分钟",
                description = "每日精选 TED 英文演讲，拓展视野与学术/职场听力。",
            ),
            CuratedPodcast(
                id = "bbc_6min",
                name = "BBC 6 Minute English",
                author = "BBC Learning English",
                feedUrl = "https://podcasts.files.bbci.co.uk/p02pc9tn.rss",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/ba/98/35/ba9835eb-1ef3-60e4-bf05-3d141b8d1c7a/mza_3844641997714022659.jpg/600x600bb.jpg",
                categoryId = CAT_BEGINNER,
                levelTag = "英音 · 6分钟精听",
                description = "BBC 经典 6 分钟英文话题精听，清晰英式发音与高频词汇讲解。",
            ),
            CuratedPodcast(
                id = "voa_as_it_is",
                name = "VOA As It Is",
                author = "VOA Learning English",
                feedUrl = "https://learningenglish.voanews.com/podcast/?count=20&zoneId=3521",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/a4/79/8f/a4798f8c-0141-b772-60ba-bbf3cb11a434/mza_10851420336968258567.jpg/600x600bb.jpg",
                categoryId = CAT_BEGINNER,
                levelTag = "美音 · 慢速新闻",
                description = "VOA 慢速英语每日资讯，吐字清晰，适合入门磨耳朵。",
            ),
            CuratedPodcast(
                id = "voa_tech",
                name = "VOA Science & Technology",
                author = "VOA Learning English",
                feedUrl = "https://learningenglish.voanews.com/podcast/?count=50&zoneId=1579",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/38/14/a8/3814a891-cd00-f487-3407-3dbd5e93e218/mza_4616373010908908714.jpg/600x600bb.jpg",
                categoryId = CAT_BEGINNER,
                levelTag = "美音 · 慢速科技",
                description = "VOA 慢速科技与科学报道，轻松积累科技英语词汇。",
            ),
            CuratedPodcast(
                id = "bbc_conversations",
                name = "BBC Learning English Conversations",
                author = "BBC Radio",
                feedUrl = "https://podcasts.files.bbci.co.uk/p02pc9zn.rss",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/9d/9f/9a/9d9f9ac2-18ed-fef1-6b5a-2370cb2d2eca/mza_16678796634995991769.jpg/600x600bb.jpg",
                categoryId = CAT_BEGINNER,
                levelTag = "英音 · 地道对话",
                description = "BBC 日常对话与地道习语解析，适合碎片时间精听。",
            ),
            CuratedPodcast(
                id = "espresso_english",
                name = "Espresso English Podcast",
                author = "Shayna Oliveira",
                feedUrl = "https://rss.libsyn.com/shows/56803/destinations/212704.xml",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts115/v4/83/4a/31/834a31b2-3941-72ae-1253-b9e430796451/mza_16021704442878844145.jpg/600x600bb.jpg",
                categoryId = CAT_BEGINNER,
                levelTag = "美音 · 5~10分钟",
                description = "短小精悍的英语语法、口语与常用搭配课程。",
            ),
            CuratedPodcast(
                id = "lukes_english",
                name = "Luke's English Podcast",
                author = "Luke Thompson",
                feedUrl = "https://feeds.acast.com/public/shows/62b0ada25c7ea10012f541cb",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts112/v4/07/8c/30/078c3053-2fdf-bd8b-7065-0eb490e27029/mza_8948714377807896144.jpeg/600x600bb.jpg",
                categoryId = CAT_DAILY,
                levelTag = "英音 · 幽默长聊",
                description = "广受好评的英音播客，由脱口秀演员兼英语教师主讲。",
            ),
            CuratedPodcast(
                id = "culips_english",
                name = "Culips Everyday English",
                author = "Culips",
                feedUrl = "https://esl.culips.com/feed/podcast/",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts125/v4/ca/bd/be/cabdbe46-9408-6ff9-dd4c-fa944d90d9f4/mza_9088968848133222748.jpg/600x600bb.jpg",
                categoryId = CAT_DAILY,
                levelTag = "北美 · 情景对话",
                description = "真实语速日常情景对话，拆解母语者习语和连读。",
            ),
            CuratedPodcast(
                id = "reallife_english",
                name = "RealLife English",
                author = "RealLife English",
                feedUrl = "https://rss.libsyn.com/shows/41632/destinations/126390.xml",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts112/v4/6a/16/96/6a16968c-e765-54f6-d222-ed5fbe16efdc/mza_17156835718007196421.png/600x600bb.jpg",
                categoryId = CAT_DAILY,
                levelTag = "进阶 · 母语表达",
                description = "结合电影、流行文化与生活话题练就自信英语听力。",
            ),
            CuratedPodcast(
                id = "curious_minds",
                name = "English Learning for Curious Minds",
                author = "Leonardo English",
                feedUrl = "https://feeds.transistor.fm/leonardo-english-english-language-learning-for-curious-minds",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/23/a3/cd/23a3cd71-88ec-7bee-d0f7-d18752b1d5e1/mza_16883907159795938954.jpg/600x600bb.jpg",
                categoryId = CAT_DAILY,
                levelTag = "英音 · 趣味科普",
                description = "20 分钟清晰英音讲述历史、科技与奇闻趣事。",
            ),
            CuratedPodcast(
                id = "speak_with_harry",
                name = "Speak Better English with Harry",
                author = "Harry",
                feedUrl = "https://anchor.fm/s/11803a930/podcast/rss",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/75/84/7a/75847a12-579f-47f7-6b9b-b30722dafb7c/mza_771048615833820258.jpg/600x600bb.jpg",
                categoryId = CAT_DAILY,
                levelTag = "爱尔兰/英音 · 进阶",
                description = "针对中高级学习者的词汇升级、商务与雅思表达训练。",
            ),
            CuratedPodcast(
                id = "npr_planet_money",
                name = "NPR Planet Money",
                author = "NPR",
                feedUrl = "https://feeds.npr.org/510289/podcast.xml",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/85/df/53/85df5334-0fae-28a9-2bc4-b97b81061d0e/mza_10839245066228881011.jpg/600x600bb.jpg",
                categoryId = CAT_TALKS,
                levelTag = "美音 · 商业经济",
                description = "用讲故事的方式解释经济学与日常生活中的商业现象。",
            ),
            CuratedPodcast(
                id = "hidden_brain",
                name = "Hidden Brain",
                author = "Shankar Vedantam",
                feedUrl = "https://feeds.simplecast.com/kwWc0lhf",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/e2/18/b8/e218b838-b790-3a33-441f-c3772d9abbbf/mza_6896085647855199484.jpg/600x600bb.jpg",
                categoryId = CAT_TALKS,
                levelTag = "美音 · 心理科学",
                description = "探索潜意识与人类行为模式的高品质叙事播客。",
            ),
            CuratedPodcast(
                id = "npr_life_kit",
                name = "NPR Life Kit",
                author = "NPR",
                feedUrl = "https://feeds.npr.org/510338/podcast.xml",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/d5/80/28/d5802807-0091-e50c-6395-09944a6124ea/mza_4206547085430839338.jpg/600x600bb.jpg",
                categoryId = CAT_TALKS,
                levelTag = "美音 · 生活技能",
                description = "健康、理财、效率与习惯养成的实用英文指南。",
            ),
            CuratedPodcast(
                id = "bbc_global_news",
                name = "BBC Global News Podcast",
                author = "BBC World Service",
                feedUrl = "https://podcasts.files.bbci.co.uk/p02nq0gn.rss",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/f1/4f/d1/f14fd1cf-7b5c-0bb7-683d-325c83bb089e/mza_17540730169954302156.jpg/600x600bb.jpg",
                categoryId = CAT_NEWS,
                levelTag = "英音 · 每日两更",
                description = "BBC 世界新闻每日两更，覆盖全球深度记者连线。",
            ),
            CuratedPodcast(
                id = "economist_money_talks",
                name = "Money Talks (The Economist)",
                author = "The Economist",
                feedUrl = "https://access.acast.com/rss/39fc4a99-8861-437d-81e2-684d13e48f92",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/65/b1/ca/65b1caa5-0e1d-78ff-eac9-eeaa6800dbc7/mza_6760604965865885930.jpeg/600x600bb.jpg",
                categoryId = CAT_NEWS,
                levelTag = "英音 · 财经深度",
                description = "《经济学人》商业金融与宏观经济精讲。",
            ),
            CuratedPodcast(
                id = "nyt_hard_fork",
                name = "Hard Fork",
                author = "The New York Times",
                feedUrl = "https://feeds.simplecast.com/6HKOhNgS",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/de/c5/20/dec52092-6be0-9007-875c-6aa8e690a905/mza_12490014444602578825.jpg/600x600bb.jpg",
                categoryId = CAT_TECH,
                levelTag = "美音 · AI 与科技",
                description = "《纽约时报》科技记者每周探讨 AI、互联网与前沿动态。",
            ),
            CuratedPodcast(
                id = "syntax_fm",
                name = "Syntax – Web Dev",
                author = "Wes Bos & Scott Tolinski",
                feedUrl = "https://feeds.megaphone.fm/FSI1483080183",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/14/0a/50/140a50d8-f974-6542-e6d5-8362701cde23/mza_16091458091864441720.jpeg/600x600bb.jpg",
                categoryId = CAT_TECH,
                levelTag = "北美 · 程序员",
                description = "轻松幽默的英文开发者播客，聊架构、工具与工程实战。",
            ),
            CuratedPodcast(
                id = "lex_fridman",
                name = "Lex Fridman Podcast",
                author = "Lex Fridman",
                feedUrl = "https://lexfridman.com/feed/podcast/",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/ea/42/d7/ea42d7b1-8d4e-dd97-da5d-c508756550ca/mza_16782152345430036863.jpg/600x600bb.jpg",
                categoryId = CAT_TECH,
                levelTag = "美音 · 深度长访谈",
                description = "与 AI 科学家、工程师与思想家的深度英文长对话。",
            ),
            CuratedPodcast(
                id = "huberman_lab",
                name = "Huberman Lab",
                author = "Andrew Huberman",
                feedUrl = "https://feeds.megaphone.fm/hubermanlab",
                cover = "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/9a/d3/19/9ad31912-0b5a-a16e-2d7c-9fd074698b9c/mza_8994222203629500925.jpg/600x600bb.jpg",
                categoryId = CAT_TECH,
                levelTag = "美音 · 神经科学/运动",
                description = "斯坦福神经科学教授讲解睡眠、专注力、体能与科学训练。",
            ),
        )

        fun extractApplePodcastId(url: String): String? =
            APPLE_PODCAST_ID_RE.find(url)?.groupValues?.get(1)

        fun looksLikePodcastUrl(url: String): Boolean {
            val t = url.trim()
            if (!t.startsWith("http://", ignoreCase = true) && !t.startsWith("https://", ignoreCase = true)) {
                return false
            }
            return APPLE_PODCAST_ID_RE.containsMatchIn(t) || RSS_URL_HINT_RE.containsMatchIn(t)
        }

        /**
         * Pure-Kotlin resilient RSS 2.0 / Podcasting 2.0 parser (JVM-testable without Android framework).
         */
        fun parseRssFeed(
            xml: String,
            feedUrl: String,
            fallbackTitle: String = "",
            fallbackAuthor: String = "",
            fallbackCover: String = "",
            maxEpisodes: Int = MAX_EPISODES,
        ): Pair<Playlist, List<Song>>? {
            if (xml.isBlank() || (!xml.contains("<item", ignoreCase = true) && !xml.contains("<rss", ignoreCase = true))) {
                return null
            }
            val firstItemPos = xml.indexOf("<item", ignoreCase = true)
            val headerBlock = if (firstItemPos > 0) xml.substring(0, firstItemPos) else xml

            val channelTitle = extractTagText(headerBlock, "title").ifBlank { fallbackTitle }.ifBlank { "英文播客" }
            val channelAuthor = extractTagText(headerBlock, "itunes:author")
                .ifBlank { extractTagText(headerBlock, "author") }
                .ifBlank { fallbackAuthor }
            val channelDesc = LyricParser.cleanTranscriptHtml(
                extractTagText(headerBlock, "itunes:summary")
                    .ifBlank { extractTagText(headerBlock, "description") }
            ).replace(Regex("\\s+"), " ").trim().take(300)
            val channelCover = fallbackCover
                .ifBlank { extractImageHref(headerBlock) }
                .ifBlank { extractChannelImageUrl(headerBlock) }
                .ensureHttps()

            val songs = mutableListOf<Song>()
            for (match in ITEM_BLOCK_RE.findAll(xml)) {
                val block = match.groupValues[1]
                val encAttrs = ENCLOSURE_TAG_RE.find(block)?.groupValues?.get(1)?.let(::parseAttributes) ?: continue
                val audioUrl = decodeXmlEntities(encAttrs["url"].orEmpty()).trim().ensureHttps()
                if (!audioUrl.startsWith("http")) continue

                val encType = encAttrs["type"].orEmpty().lowercase(Locale.ROOT)
                if (encType.startsWith("video/") && !audioUrl.endsWith(".mp3", true) && !audioUrl.endsWith(".m4a", true)) {
                    continue
                }
                val title = extractTagText(block, "title").ifBlank { "Episode ${songs.size + 1}" }
                val epAuthor = extractTagText(block, "itunes:author")
                    .ifBlank { extractTagText(block, "dc:creator") }
                    .ifBlank { channelAuthor }
                    .ifBlank { channelTitle }
                val rawEpCover = extractImageHref(block)
                    .replace("_w3000_h3000_", "_w600_h600_")
                    .replace("_w2000_h2000_", "_w600_h600_")
                val epCover = (if (rawEpCover.contains("gdb.voanews.com") && fallbackCover.isNotBlank()) {
                    fallbackCover
                } else {
                    rawEpCover.ifBlank { channelCover }
                }).ensureHttps()
                val durationSec = parseDurationSeconds(extractTagText(block, "itunes:duration"))
                val lengthBytes = encAttrs["length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val guid = extractTagText(block, "guid")
                val pubDate = extractTagText(block, "pubDate").take(25)
                val link = extractTagText(block, "link").ifBlank { feedUrl }
                val shownotes = extractTagText(block, "content:encoded")
                    .ifBlank { extractTagText(block, "description") }
                    .ifBlank { extractTagText(block, "itunes:summary") }
                    .take(MAX_SHOWNOTES_CHARS)
                val transcript = pickBestTranscript(block)
                val ext = inferExtFromUrl(audioUrl, extFromMime(encType))
                val epId = stableEpisodeId(guid.ifBlank { audioUrl }, title)

                val extra = buildMap {
                    put(EXTRA_FEED_URL, feedUrl)
                    if (transcript != null) {
                        put(EXTRA_TRANSCRIPT_URL, transcript.first)
                        put(EXTRA_TRANSCRIPT_TYPE, transcript.second)
                    }
                    if (shownotes.isNotBlank()) put(EXTRA_SHOWNOTES, shownotes)
                    if (pubDate.isNotBlank()) put(EXTRA_PUB_DATE, pubDate)
                }

                songs.add(
                    Song(
                        id = epId,
                        name = title,
                        artist = epAuthor,
                        album = channelTitle,
                        duration = durationSec,
                        size = lengthBytes,
                        source = MusicSource.PODCAST.id,
                        url = audioUrl,
                        ext = ext,
                        cover = epCover,
                        link = link,
                        extra = extra,
                    )
                )
                if (songs.size >= maxEpisodes) break
            }

            if (songs.isEmpty()) return null
            val playlist = Playlist(
                id = feedUrl,
                name = channelTitle,
                cover = channelCover,
                trackCount = songs.size,
                creator = channelAuthor,
                description = channelDesc,
                source = MusicSource.PODCAST.id,
                link = feedUrl,
                extra = mapOf(EXTRA_FEED_URL to feedUrl),
            )
            return playlist to songs
        }

        internal fun parseDurationSeconds(raw: String): Int {
            val t = raw.trim()
            if (t.isEmpty()) return 0
            t.toIntOrNull()?.let { return it.coerceAtLeast(0) }
            val parts = t.split(":").mapNotNull { it.trim().toIntOrNull() }
            return when (parts.size) {
                3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]).coerceAtLeast(0)
                2 -> (parts[0] * 60 + parts[1]).coerceAtLeast(0)
                else -> 0
            }
        }

        private fun pickBestTranscript(itemBlock: String): Pair<String, String>? {
            val candidates = TRANSCRIPT_TAG_RE.findAll(itemBlock).mapNotNull { m ->
                val attrs = parseAttributes(m.groupValues[1])
                val url = decodeXmlEntities(attrs["url"].orEmpty()).trim().ensureHttps()
                if (!url.startsWith("http")) return@mapNotNull null
                val type = attrs["type"].orEmpty().lowercase(Locale.ROOT)
                val rank = when {
                    type.contains("srt") || type.contains("subrip") || url.endsWith(".srt", true) -> 1
                    type.contains("vtt") || url.endsWith(".vtt", true) -> 2
                    type.contains("json") || url.endsWith(".json", true) -> 3
                    type.contains("plain") || url.endsWith(".txt", true) -> 4
                    else -> 5
                }
                Triple(rank, url, type)
            }.toList()
            val best = candidates.minByOrNull { it.first } ?: return null
            return best.second to best.third
        }

        private fun extractTagText(xml: String, tagName: String): String {
            val escaped = Regex.escape(tagName)
            val re = Regex("(?is)<$escaped(?:\\s[^>]*)?>(.*?)</$escaped>")
            val raw = re.find(xml)?.groupValues?.get(1)?.trim() ?: return ""
            val unwrapped = if (raw.startsWith("<![CDATA[") && raw.endsWith("]]>")) {
                raw.removePrefix("<![CDATA[").removeSuffix("]]>")
            } else {
                raw
            }
            return decodeXmlEntities(unwrapped).trim()
        }

        private fun extractImageHref(xml: String): String {
            ITUNES_IMAGE_RE.find(xml)?.groupValues?.get(1)?.let { attrs ->
                val href = decodeXmlEntities(parseAttributes(attrs)["href"].orEmpty()).trim()
                if (href.startsWith("http")) return href
            }
            MEDIA_THUMB_RE.find(xml)?.groupValues?.get(1)?.let { attrs ->
                val url = decodeXmlEntities(parseAttributes(attrs)["url"].orEmpty()).trim()
                if (url.startsWith("http")) return url
            }
            return ""
        }

        private fun extractChannelImageUrl(xml: String): String {
            val raw = CHANNEL_IMAGE_URL_RE.find(xml)?.groupValues?.get(1)?.trim() ?: return ""
            return decodeXmlEntities(raw).trim()
        }

        private fun parseAttributes(attrText: String): Map<String, String> {
            val map = linkedMapOf<String, String>()
            for (m in ATTR_RE.findAll(attrText)) {
                val key = m.groupValues[1].lowercase(Locale.ROOT)
                val value = m.groupValues[2].ifEmpty { m.groupValues[3] }
                map[key] = value
            }
            return map
        }

        private fun decodeXmlEntities(raw: String): String {
            if (!raw.contains('&')) return raw
            return raw
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&nbsp;", " ")
        }

        private fun extFromMime(mime: String): String = when {
            mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
            mime.contains("ogg") -> "ogg"
            mime.contains("wav") -> "wav"
            mime.contains("flac") -> "flac"
            else -> "mp3"
        }

        private fun stableEpisodeId(seed: String, title: String): String {
            val key = "${seed.trim()}|${title.trim()}"
            var h = 1125899906842597L
            for (ch in key) {
                h = 31L * h + ch.code.toLong()
            }
            return "ep_${java.lang.Long.toUnsignedString(h, 36)}"
        }

        private fun encodeUrl(s: String): String =
            runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)
    }
}
