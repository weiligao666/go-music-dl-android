package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistCategory
import com.gomusicdl.android.model.QRLoginResult
import com.gomusicdl.android.model.QRLoginSession
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.TopList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.RejectedExecutionException
import kotlin.time.TimeSource

sealed class ParsedLinkResult {
    data class SingleSong(val song: Song) : ParsedLinkResult()
    data class TrackCollection(val playlist: Playlist, val songs: List<Song>) : ParsedLinkResult()
}

class MusicAggregator internal constructor(
    val circuitBreaker: SourceCircuitBreaker,
    private val providers: Map<MusicSource, MusicProvider>,
) {
    constructor(circuitBreaker: SourceCircuitBreaker = SourceCircuitBreaker()) : this(circuitBreaker, mapOf(
        MusicSource.NETEASE to NeteaseProvider(),
        MusicSource.QQ to QqProvider(),
        MusicSource.KUGOU to KugouProvider(),
        MusicSource.KUWO to KuwoProvider(),
        MusicSource.MIGU to MiguProvider(),
        MusicSource.BILIBILI to BilibiliProvider(),
        MusicSource.SODA to SodaProvider(),
        MusicSource.FIVESING to FivesingProvider(),
        MusicSource.QIANQIAN to QianqianProvider(),
        MusicSource.JAMENDO to JamendoProvider(),
        MusicSource.JOOX to JooxProvider(),
        MusicSource.APPLE to AppleProvider(),
        MusicSource.PODCAST to PodcastProvider(),
    ))

    // A saved credential is a reason to try account playback, never proof of membership.
    @Volatile
    internal var accountSources: Set<MusicSource> = emptySet()
        private set

    // Requests already in flight when the user signs in/out may complete after caches are cleared.
    @Volatile
    private var accountVersion = 0L
    @Volatile
    private var accountVersions = emptyMap<MusicSource, Long>()

    internal fun accountVersionFor(source: MusicSource): Long = accountVersions[source] ?: 0L

    private val searchSongsCache = TimedLruCache<String, List<Song>>(
        maxEntries = 16,
        ttlMs = SEARCH_CACHE_TTL_MS,
    )

    private val streamResolveCache = TimedLruCache<String, Pair<Song, ResolvedStream>>(
        maxEntries = 32,
        ttlMs = STREAM_CACHE_TTL_MS,
    )

    private data class TimingKey(val account: Long, val song: Song, val original: ParsedLyrics)
    private val wordMatches = TimedLruCache<TimingKey, ParsedLyrics>(12, 10 * 60_000L)

    fun providerFor(source: MusicSource): MusicProvider? = providers[source]

    fun providerFor(sourceId: String): MusicProvider? = MusicSource.fromId(sourceId)?.let { providers[it] }

    @Synchronized
    fun updateCookies(cookies: Map<String, String>) {
        providers.forEach { (src, provider) ->
            provider.updateCookie(cookies[src.id].orEmpty())
        }
        accountSources = providers.keys.filterTo(mutableSetOf()) { !cookies[it.id].isNullOrBlank() }
        accountVersion++
        accountVersions = providers.keys.associateWith { accountVersion }
        circuitBreaker.resetAll()
        searchSongsCache.clear()
        streamResolveCache.clear()
        wordMatches.clear()
    }

    @Synchronized
    fun updateCookie(sourceId: String, cookie: String) {
        val src = MusicSource.fromId(sourceId)
        if (src != null) {
            providers[src]?.updateCookie(cookie)
            accountSources = if (cookie.isBlank()) accountSources - src else accountSources + src
            accountVersion++
            accountVersions = accountVersions + (src to accountVersion)
            circuitBreaker.reset(src)
            searchSongsCache.clear()
            streamResolveCache.clear()
            wordMatches.clear()
        }
    }

    /**
     * Executes a blocking provider operation under per-source timeout & Circuit Breaker protection.
     * Playback lanes also detach blocking reads that outlive the caller's deadline.
     */
    private suspend fun <T> callGuarded(
        source: MusicSource,
        opName: String,
        timeoutMs: Long = SEARCH_PROVIDER_TIMEOUT_MS,
        isExplicitSingleSource: Boolean = false,
        lane: PlaybackLane? = null,
        fallback: T,
        block: (MusicProvider) -> T,
    ): T {
        val provider = providers[source] ?: return fallback
        if (!circuitBreaker.allowRequest(source, isExplicitSingleSource)) {
            return fallback
        }
        val startMs = System.currentTimeMillis()
        return try {
            val result = withTimeout(timeoutMs) {
                if (lane != null) lane.call { block(provider) }
                else runInterruptible(Dispatchers.IO) { block(provider) }
            }
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            circuitBreaker.recordSuccess(source, elapsed)
            result
        } catch (timeout: TimeoutCancellationException) {
            if (!currentCoroutineContext().isActive) {
                circuitBreaker.onRequestCancelled(source)
                throw timeout
            }
            circuitBreaker.recordFailure(source, "$opName timeout (${timeoutMs}ms)")
            fallback
        } catch (cancelled: CancellationException) {
            circuitBreaker.onRequestCancelled(source)
            throw cancelled
        } catch (_: RejectedExecutionException) {
            // Local capacity is not evidence of a platform outage.
            circuitBreaker.onRequestCancelled(source)
            fallback
        } catch (err: Throwable) {
            circuitBreaker.recordFailure(source, "$opName ${err.javaClass.simpleName}: ${err.message.orEmpty()}")
            fallback
        }
    }

    suspend fun searchSongs(
        keyword: String,
        sourceIds: Collection<String>,
        settings: AppSettings = AppSettings(),
        limitPerSource: Int = 15,
        page: Int = 1,
    ): List<Song> = searchSongsProgressive(
        keyword = keyword,
        sourceIds = sourceIds,
        settings = settings,
        limitPerSource = limitPerSource,
        page = page,
        onPartialResults = null,
    )

    /**
     * Progressive multi-source search:
     * - Ranks healthy/fast platforms first via [SourceCircuitBreaker]
     * - Emits incremental interleaved results as soon as fast providers respond
     * - Short-term LRU caches raw merged results (45s TTL) so repeated searches return immediately
     */
    suspend fun searchSongsProgressive(
        keyword: String,
        sourceIds: Collection<String>,
        settings: AppSettings = AppSettings(),
        limitPerSource: Int = 15,
        page: Int = 1,
        onPartialResults: ((songs: List<Song>, completedSources: Int, totalSources: Int) -> Unit)? = null,
    ): List<Song> = withContext(Dispatchers.IO) {
        val rawSources = sourceIds.mapNotNull { MusicSource.fromId(it) }.filter { it != MusicSource.LOCAL }
            .ifEmpty { MusicSource.defaultSearchSources }
        val sources = circuitBreaker.rankSources(rawSources)
        val cacheKey = buildSearchCacheKey(keyword, sources, limitPerSource, page)
        searchSongsCache.get(cacheKey)?.let { cachedRaw ->
            val filtered = applySearchFilters(cachedRaw, settings).distinctBy { it.uniqueKey }
            onPartialResults?.invoke(filtered, sources.size, sources.size)
            return@withContext filtered
        }

        val isSingle = sources.size == 1
        val totalSources = sources.size
        val perSource = Array<List<Song>?>(totalSources) { null }
        val channel = Channel<Pair<Int, List<Song>>>(Channel.UNLIMITED)

        coroutineScope {
            sources.forEachIndexed { idx, src ->
                launch {
                    val list = callGuarded(
                        source = src,
                        opName = "searchSongs",
                        timeoutMs = catalogueTimeoutMs(src),
                        isExplicitSingleSource = isSingle,
                        fallback = emptyList(),
                    ) { prov ->
                        prov.searchSongs(keyword, limitPerSource, page)
                    }
                    channel.send(idx to list)
                }
            }

            var completed = 0
            var lastEmitMs = 0L
            var emittedAny = false
            while (completed < totalSources) {
                val (idx, list) = channel.receive()
                perSource[idx] = list
                completed++
                if (onPartialResults != null && completed < totalSources) {
                    val now = System.currentTimeMillis()
                    val shouldEmit = (!emittedAny && list.isNotEmpty()) ||
                        (list.isNotEmpty() && now - lastEmitMs >= PROGRESSIVE_EMIT_INTERVAL_MS)
                    if (shouldEmit) {
                        val partialRaw = interleaveResults(perSource.map { it.orEmpty() })
                        val partialFiltered = applySearchFilters(partialRaw, settings).distinctBy { it.uniqueKey }
                        if (partialFiltered.isNotEmpty()) {
                            emittedAny = true
                            lastEmitMs = now
                            onPartialResults(partialFiltered, completed, totalSources)
                        }
                    }
                }
            }
            channel.close()
        }

        val finalRaw = interleaveResults(perSource.map { it.orEmpty() })
        if (finalRaw.isNotEmpty()) {
            searchSongsCache.put(cacheKey, finalRaw)
        }
        val finalFiltered = applySearchFilters(finalRaw, settings).distinctBy { it.uniqueKey }
        onPartialResults?.invoke(finalFiltered, totalSources, totalSources)
        finalFiltered
    }

    private fun buildSearchCacheKey(
        keyword: String,
        sources: List<MusicSource>,
        limitPerSource: Int,
        page: Int,
    ): String {
        val normKw = keyword.trim().lowercase(Locale.ROOT)
        val sortedSrc = sources.map { it.id }.sorted().joinToString(",")
        return "$accountVersion|$normKw|$sortedSrc|$limitPerSource|$page"
    }

    private fun applySearchFilters(songs: List<Song>, settings: AppSettings): List<Song> {
        var list = songs
        if (settings.filterShortTracks) {
            list = list.filter { it.duration == 0 || it.duration >= 45 }
        }
        if (settings.filterVersionKeywords && settings.versionFilterKeywords.isNotBlank()) {
            val kws = settings.versionFilterKeywords.split(',', '，', ';', '；')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
            if (kws.isNotEmpty()) {
                list = list.filter { song ->
                    val title = song.name.lowercase(Locale.ROOT)
                    kws.none { kw -> title.contains(kw) }
                }
            }
        }
        return list
    }

    suspend fun searchPlaylists(
        keyword: String,
        sourceIds: Collection<String>,
        limitPerSource: Int = 10,
        page: Int = 1,
    ): List<Playlist> = withContext(Dispatchers.IO) {
        val sources = sourceIds.mapNotNull { MusicSource.fromId(it) }
            .ifEmpty { MusicSource.defaultSearchSources }.filter { it.supportsPlaylist }
        val isSingle = sources.size == 1
        coroutineScope {
            sources.map { src ->
                async {
                    callGuarded(
                        source = src,
                        opName = "searchPlaylists",
                        timeoutMs = SEARCH_PROVIDER_TIMEOUT_MS,
                        isExplicitSingleSource = isSingle,
                        fallback = emptyList(),
                    ) { prov ->
                        prov.searchPlaylists(keyword, limitPerSource, page)
                    }
                }
            }.awaitAll().flatten()
        }
    }

    suspend fun searchAlbums(
        keyword: String,
        sourceIds: Collection<String>,
        limitPerSource: Int = 10,
        page: Int = 1,
    ): List<Playlist> = withContext(Dispatchers.IO) {
        val sources = sourceIds.mapNotNull { MusicSource.fromId(it) }
            .ifEmpty { MusicSource.defaultSearchSources }.filter { it.supportsAlbum }
        val isSingle = sources.size == 1
        coroutineScope {
            sources.map { src ->
                async {
                    callGuarded(
                        source = src,
                        opName = "searchAlbums",
                        timeoutMs = catalogueTimeoutMs(src),
                        isExplicitSingleSource = isSingle,
                        fallback = emptyList(),
                    ) { prov ->
                        prov.searchAlbums(keyword, limitPerSource, page)
                    }
                }
            }.awaitAll().flatten()
        }
    }

    /** Download grants are checked even after cross-source selection or a cached playback hit. */
    suspend fun resolveDownload(
        song: Song,
        quality: AudioQuality,
        allowCrossSourceFallback: Boolean,
        forceRefresh: Boolean,
    ): Pair<Song, ResolvedStream>? {
        val actual = if (providerFor(song.source) is SeparateDownloadProvider) song else {
            val resolved = resolveStreamInternal(song, quality, allowCrossSourceFallback, forceRefresh, forDownload = true)
                ?: return null
            if (providerFor(resolved.first.source) !is SeparateDownloadProvider) return resolved
            resolved.first
        }
        val grant = callGuarded(
            actual.sourceEnum(), "resolveDownload", RESOLVE_PROVIDER_TIMEOUT_MS,
            isExplicitSingleSource = true, fallback = null,
        ) { (it as? SeparateDownloadProvider)?.resolveDownload(actual, quality) }
        return grant?.let { actual to it }
    }

    suspend fun resolveStream(
        song: Song,
        quality: AudioQuality = AudioQuality.AUTO,
        allowCrossSourceFallback: Boolean = true,
        forceRefresh: Boolean = false,
    ): Pair<Song, ResolvedStream>? =
        resolveStreamInternal(song, quality, allowCrossSourceFallback, forceRefresh, forDownload = false)

    private suspend fun resolveStreamInternal(
        song: Song,
        quality: AudioQuality,
        allowCrossSourceFallback: Boolean,
        forceRefresh: Boolean,
        forDownload: Boolean,
    ): Pair<Song, ResolvedStream>? = withContext(Dispatchers.IO) {
        if (song.isLocal && song.localUri.isNotBlank()) {
            return@withContext song to ResolvedStream(
                url = song.localUri, ext = song.ext.ifBlank { "mp3" }, bitrate = song.bitrate,
                isPreview = song.extra["is_preview"] == "true",
            )
        }
        val primarySrc = MusicSource.fromId(song.source)
        val effectiveFallback = allowCrossSourceFallback && primarySrc != MusicSource.PODCAST
        val version = accountVersion
        val cacheKey = streamKey(song, quality, effectiveFallback) + if (forDownload) "|download" else ""
        if (forceRefresh) {
            streamResolveCache.invalidate(cacheKey)
        } else {
            streamResolveCache.get(cacheKey)?.let { return@withContext it }
        }
        val realtime = !forDownload && primarySrc != MusicSource.PODCAST
        suspend fun resolveOriginal(): ResolvedStream? {
            if (primarySrc == null) return null
            return callGuarded(
                source = primarySrc,
                opName = "resolveStream",
                timeoutMs = if (primarySrc == MusicSource.PODCAST) PODCAST_RESOLVE_TIMEOUT_MS else RESOLVE_PROVIDER_TIMEOUT_MS,
                isExplicitSingleSource = true,
                lane = if (realtime) PlaybackLane.PRIMARY else null,
                fallback = null,
            ) { prov ->
                prov.resolveStream(song, quality, forceRefresh)?.takeIf { it.url.isNotBlank() }
            }
        }
        val preferOriginal = song.isVip && primarySrc in accountSources
        if (realtime) {
            val queries = if (effectiveFallback && recording(song) != null) buildFallbackQueries(song) else emptyList()
            val sources = if (queries.isEmpty()) emptyList() else circuitBreaker.rankSources(
                CROSS_SOURCE_FALLBACK_POOL.filter { it != primarySrc && it in providers },
            )
            val best = racePlaybackStart(
                sources, quality,
                hedgeSlowPrimary = !preferOriginal && primarySrc !in ORIGINAL_RECORDING_SOURCES,
                retryQuality = forceRefresh,
                primary = { resolveOriginal()?.let { song to it } },
                keepOriginal = { preferOriginal || !shouldSeekHigherQualityCrossSource(primarySrc, it, quality) },
                lookup = { source, report ->
                    resolveFallbackCandidate(source, song, queries, quality, forceRefresh = forceRefresh, report = report)
                        ?.let(report)
                },
            ) ?: return@withContext null
            currentCoroutineContext().ensureActive()
            if (version != accountVersion) return@withContext null
            // A temporary 128k response should not pin the next AUTO attempt for two minutes.
            if (streamQualityScore(best.second) >= minOf(300, minimumDesiredBitrateKbps(quality))) {
                cacheResolvedStreamIfEligible(cacheKey, best)
            }
            return@withContext best
        }
        // Downloads can spend more time comparing providers and must never reuse a
        // lower-quality result selected under the interactive playback deadline.
        val primaryStream = resolveOriginal()
        if (primaryStream != null && !primaryStream.isPreview) {
            val primaryPair = song to primaryStream
            if (!effectiveFallback || preferOriginal || !shouldSeekHigherQualityCrossSource(primarySrc, primaryStream, quality)) {
                cacheResolvedStreamIfEligible(cacheKey, primaryPair)
                return@withContext primaryPair
            }
            val primaryScore = streamQualityScore(primaryStream)
            val upgraded = findCrossSourceMatch(song, quality, minimumScoreToBeat = primaryScore)
            val best = if (upgraded != null && streamQualityScore(upgraded.second) > primaryScore) {
                upgraded
            } else {
                primaryPair
            }
            cacheResolvedStreamIfEligible(cacheKey, best)
            return@withContext best
        }
        if (effectiveFallback) {
            val alt = findCrossSourceMatch(song, quality)
            if (alt != null) {
                cacheResolvedStreamIfEligible(cacheKey, alt)
                return@withContext alt
            }
        }
        if (primaryStream != null) {
            return@withContext song to primaryStream
        }
        null
    }

    private fun streamKey(song: Song, quality: AudioQuality, allowFallback: Boolean) =
        "$accountVersion|${song.uniqueKey}|${quality.value}|$allowFallback|${song.isVip}"

    /** Playback only: never let a failed CDN win again through the normal primary/URL fast paths. */
    internal suspend fun resolvePlaybackReplacement(
        owner: Song,
        quality: AudioQuality,
        failedSources: Set<String>,
        failedUrls: Set<String>,
        durationMs: Long,
        positionMs: Long,
    ): Pair<Song, ResolvedStream>? = withContext(Dispatchers.IO) {
        if (owner.isLocal || owner.source == MusicSource.PODCAST.id || quality == AudioQuality.PREVIEW) return@withContext null
        val version = accountVersion
        val key = streamKey(owner, quality, true)
        if (streamResolveCache.get(key)?.second?.url in failedUrls) streamResolveCache.invalidate(key)
        val sources = circuitBreaker.rankSources(CROSS_SOURCE_FALLBACK_POOL.filter {
            it.id !in failedSources && it in providers
        }).sortedByDescending { it.id == owner.source }
        val target = if (durationMs > 0L) owner.copy(duration = ((durationMs + 500) / 1000).toInt()) else owner
        val queries = buildFallbackQueries(target)
        val replacement = raceRecoverySources(sources, quality) { src ->
            val match = if (src.id == owner.source) {
                callGuarded(src, "recoverOriginal", lane = PlaybackLane.RECOVERY, fallback = null) {
                    it.resolveStream(owner, quality, forceRefresh = true)
                }?.let { owner to it }
            } else {
                resolveFallbackCandidate(src, target, queries, quality, recovery = true)
            }
            match?.takeIf { (song, stream) ->
                song.source == src.id && !song.isLocal &&
                    (song.duration <= 0 || positionMs < song.duration * 1000L) &&
                    stream.usableReplacement(failedUrls)
            }
        }
        replacement?.takeIf { accountVersion == version }
    }

    private fun cacheResolvedStreamIfEligible(cacheKey: String, pair: Pair<Song, ResolvedStream>) {
        val stream = pair.second
        if (!stream.isPreview &&
            stream.encryptedMode.isEmpty() &&
            (stream.url.startsWith("https://", true) || stream.url.startsWith("http://", true))
        ) {
            streamResolveCache.put(cacheKey, pair)
        }
    }

    /**
     * Parallel wave-based cross-source fallback: probes up to 3 healthy platforms concurrently,
     * short-circuiting as soon as a stream meets the requested quality tier (e.g. lossless FLAC
     * for AUTO/LOSSLESS) and otherwise selecting the highest-bitrate full stream across the wave.
     */
    private suspend fun findCrossSourceMatch(
        target: Song,
        quality: AudioQuality,
        minimumScoreToBeat: Int = 0,
    ): Pair<Song, ResolvedStream>? {
        val baseFallbackOrder = CROSS_SOURCE_FALLBACK_POOL.filter { it.id != target.source }
        val rankedOrder = circuitBreaker.rankSources(baseFallbackOrder)
        val queries = buildFallbackQueries(target)
        if (queries.isEmpty()) return null

        val desiredScore = minimumDesiredBitrateKbps(quality)
        var bestOverall: Pair<Song, ResolvedStream>? = null
        var bestOverallScore = minimumScoreToBeat

        for (wave in rankedOrder.chunked(3)) {
            val waveBest = raceCrossSourceWave(wave, target, queries, quality, desiredScore)
            if (waveBest != null) {
                val score = streamQualityScore(waveBest.second)
                if (score > bestOverallScore) {
                    bestOverall = waveBest
                    bestOverallScore = score
                }
                if (desiredScore <= 0 || bestOverallScore >= desiredScore) {
                    return bestOverall
                }
                // Once we already have a solid full stream (>= 128k), stop after wave 1 if
                // primary had nothing, or after checking top lossless-capable sources.
                if (minimumScoreToBeat == 0 && bestOverallScore >= 300) {
                    return bestOverall
                }
            }
        }
        return bestOverall
    }

    private suspend fun raceCrossSourceWave(
        sources: List<MusicSource>,
        target: Song,
        queries: List<String>,
        quality: AudioQuality,
        desiredScore: Int,
    ): Pair<Song, ResolvedStream>? = coroutineScope {
        val results = Channel<Pair<Song, ResolvedStream>?>(Channel.UNLIMITED)
        val jobs = sources.map { src ->
            launch {
                val match = resolveFallbackCandidate(src, target, queries, quality)
                results.trySend(match)
            }
        }
        var best: Pair<Song, ResolvedStream>? = null
        var bestScore = -1
        try {
            var remaining = sources.size
            while (remaining > 0) {
                val candidate = results.receive()
                remaining--
                if (candidate != null) {
                    val score = streamQualityScore(candidate.second)
                    if (score > bestScore) {
                        best = candidate
                        bestScore = score
                    }
                    if (desiredScore <= 0 || bestScore >= desiredScore) {
                        break
                    }
                }
            }
        } finally {
            jobs.forEach { it.cancel() }
            results.close()
        }
        best
    }

    private suspend fun resolveFallbackCandidate(
        src: MusicSource,
        target: Song,
        queries: List<String>,
        quality: AudioQuality,
        recovery: Boolean = false,
        forceRefresh: Boolean = false,
        report: ((Pair<Song, ResolvedStream>) -> Unit)? = null,
    ): Pair<Song, ResolvedStream>? {
        val lane = when {
            recovery -> PlaybackLane.RECOVERY
            report != null -> PlaybackLane.CANDIDATE
            else -> null
        }
        val tried = mutableSetOf<String>()
        for (query in queries) {
            val rows = callGuarded(
                source = src,
                opName = "fallbackSearch",
                timeoutMs = FALLBACK_SEARCH_TIMEOUT_MS,
                isExplicitSingleSource = false,
                lane = lane,
                fallback = emptyList(),
            ) { prov ->
                prov.searchSongs(query, limit = 8)
            }
            val candidates = rows.filter { it.source == src.id && !it.isLocal && it.id.isNotBlank() }
            while (tried.size < 2) {
                val remaining = candidates.filter { it.id !in tried }
                val picked = when {
                    recovery -> selectRecording(target, remaining.filter {
                        target.duration <= 0 || it.duration > 0
                    }, strictTiming = true)
                    report != null && minimumDesiredBitrateKbps(quality) > 0 ->
                        selectFallbackCandidate(target, remaining.sortedByDescending { it.bitrate })
                    else -> selectFallbackCandidate(target, remaining)
                } ?: break
                tried += picked.id
                val stream = callGuarded(
                    source = src, opName = "fallbackResolve", timeoutMs = RESOLVE_PROVIDER_TIMEOUT_MS,
                    lane = lane, fallback = null,
                ) { prov ->
                    prov.resolveStream(picked, quality, forceRefresh = recovery || forceRefresh)
                }?.takeUnless { it.isPreview || it.url.isBlank() }
                if (report == null) return stream?.let { picked to it }
                if (stream != null) {
                    val match = picked to stream
                    if (streamQualityScore(stream) >= minimumDesiredBitrateKbps(quality)) return match
                    report(match) // Keep the first complete result even if the next ID stalls.
                }
                if (tried.size >= 2) return null
            }
        }
        return null
    }

    suspend fun findAlternativeSources(target: Song): List<Song> = withContext(Dispatchers.IO) {
        val artist = target.artist.takeUnless { it == "未知歌手" || it == "<unknown>" }.orEmpty()
        val query = "${target.name} $artist".trim()
        if (query.isBlank()) return@withContext emptyList()
        val sources = circuitBreaker.rankSources(
            MusicSource.onlineSources.filter { target.isLocal || it.id != target.source }
        )
        coroutineScope {
            sources.map { src ->
                async {
                    callGuarded(
                        source = src,
                        opName = "findAlternatives",
                        timeoutMs = SEARCH_PROVIDER_TIMEOUT_MS,
                        isExplicitSingleSource = false,
                        fallback = emptyList(),
                    ) { prov ->
                        prov.searchSongs(query, 4)
                    }
                }
            }.awaitAll().flatten().distinctBy { it.uniqueKey }.sortedByDescending {
                selectLyricFallbackCandidate(target, listOf(it)) != null
            }
        }
    }

    /** A manual selection must never silently resolve to another recording. */
    suspend fun getLyricsExact(song: Song): ParsedLyrics = withContext(Dispatchers.IO) {
        val src = MusicSource.fromId(song.source) ?: return@withContext ParsedLyrics()
        callGuarded(
            source = src,
            opName = "getLyricsExact",
            timeoutMs = if (src == MusicSource.PODCAST) DETAIL_PROVIDER_TIMEOUT_MS else SEARCH_PROVIDER_TIMEOUT_MS,
            isExplicitSingleSource = true,
            fallback = ParsedLyrics(),
        ) { it.getLyrics(song).withContent() ?: ParsedLyrics() }
    }

    suspend fun getLyrics(song: Song): ParsedLyrics = withContext(Dispatchers.IO) {
        val primary = getLyricsExact(song)
        val source = MusicSource.fromId(song.source)
        val target = lyricSearchTarget(song)
        if (source == MusicSource.PODCAST || (!primary.isEmpty && primary.isTimed) ||
            primary.isInstrumentalNotice() || recording(target) == null
        ) return@withContext primary

        val query = "${target.name} ${target.artist}".trim()
        val sources = circuitBreaker.rankSources(LYRIC_PROVIDERS.filter { it != source && it in providers })
        findLyricFallback(sources, primary) { src, report ->
            lookupMatchingLyrics(src, target, query) { lyrics ->
                report(lyrics)
                lyrics.isTimed || lyrics.isInstrumentalNotice()
            }
        }
    }

    /** Playback enrichment only. Never replace the text, exported LRC, or recording identity. */
    internal suspend fun matchWordTimings(song: Song, primary: ParsedLyrics): ParsedLyrics = withContext(Dispatchers.IO) {
        val target = lyricSearchTarget(song)
        if (song.source == MusicSource.PODCAST.id || !primary.needsWordTimings() || recording(target) == null) {
            return@withContext primary
        }
        val missing = primary.lines.indices.filterTo(mutableSetOf()) { i ->
            val line = primary.lines[i]
            line.words.isEmpty() && LyricParser.isMusicText(line.text) && !LYRIC_CREDIT.containsMatchIn(line.text) &&
                line.text.any { it.isLetterOrDigit() || it.isHighSurrogate() }
        }
        if (missing.isEmpty()) return@withContext primary
        val key = TimingKey(accountVersion, target, primary)
        wordMatches.get(key)?.let { return@withContext it }
        val sources = circuitBreaker.rankSources(LYRIC_PROVIDERS.filter { it.id != target.source && it in providers })
        val query = "${target.name} ${target.artist}".trim()
        // Keep at most two speculative lookups running. A plain LRC or a different edit
        // must not win the race or prevent checking another ID on the same platform.
        // A donor can be incomplete. Keep its verified rows while the other worker fills
        // gaps. Always align against the same original, never against another donor.
        val combined = primary.lines.toMutableList()
        findLyricFallback(sources, primary) { src, report ->
            lookupMatchingLyrics(src, target, query, PlaybackLane.LYRIC_TIMING) { donor ->
                if (!donor.isTimed || donor.lines.none { it.words.isNotEmpty() }) return@lookupMatchingLyrics false
                val lines = LyricAlignment.borrowWordTimings(primary.lines, donor.pairTranslationsForDisplay().lines, src.id)
                if (lines == primary.lines) return@lookupMatchingLyrics false
                synchronized(combined) {
                    val pending = missing.iterator()
                    while (pending.hasNext()) {
                        val i = pending.next()
                        if (lines[i].words.isEmpty()) continue
                        combined[i] = lines[i]
                        pending.remove()
                    }
                    if (missing.isEmpty()) report(primary.copy(lines = combined.toList()))
                    missing.isEmpty()
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (accountVersion != key.account || combined == primary.lines) return@withContext primary
        val result = primary.copy(lines = combined)
        wordMatches.put(key, result)
        result
    }

    private suspend fun lookupMatchingLyrics(
        src: MusicSource, song: Song, query: String, lane: PlaybackLane? = null,
        report: (ParsedLyrics) -> Boolean,
    ) {
        var rows = callGuarded(src, "lyricFallbackSearch", timeoutMs = 2_800L, lane = lane, fallback = emptyList()) { provider ->
            provider.searchSongs(query, 6).filter { it.source == src.id && it.id.isNotBlank() }
        }
        // Try at most two IDs for the same recording within the original fetch budget.
        val start = TimeSource.Monotonic.markNow()
        repeat(2) {
            currentCoroutineContext().ensureActive()
            val hit = selectLyricFallbackCandidate(song, rows) ?: return
            val remainingMs = 3_000L - start.elapsedNow().inWholeMilliseconds
            if (remainingMs <= 0) return
            val lyrics = callGuarded(src, "lyricFallbackFetch", timeoutMs = remainingMs, lane = lane, fallback = null) {
                it.getLyrics(hit).withContent()
            }
            if (lyrics != null && report(lyrics)) return
            rows = rows.filterNot { it.id == hit.id }
        }
    }

    /** Only show manually selectable sources with their own lyric lookup. */
    suspend fun searchLyricCandidates(keyword: String, limitPerSource: Int = 6): List<Song> = withContext(Dispatchers.IO) {
        val q = keyword.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val sources = LYRIC_PROVIDERS
        val lists = coroutineScope {
            sources.map { src ->
                async {
                    callGuarded(
                        source = src,
                        opName = "searchLyricCandidates",
                        timeoutMs = SEARCH_PROVIDER_TIMEOUT_MS,
                        isExplicitSingleSource = false,
                        fallback = emptyList(),
                    ) { prov ->
                        prov.searchSongs(q, limitPerSource, page = 1)
                    }
                }
            }.awaitAll()
        }
        val interleaved = mutableListOf<Song>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                if (i < list.size) interleaved.add(list[i])
            }
        }
        interleaved.distinctBy { it.uniqueKey }
    }

    suspend fun getPlaylistDetail(sourceId: String, playlistId: String): Pair<Playlist, List<Song>>? =
        withContext(Dispatchers.IO) {
            val src = MusicSource.fromId(sourceId) ?: return@withContext null
            callGuarded(
                source = src,
                opName = "getPlaylistDetail",
                timeoutMs = if (src == MusicSource.PODCAST) PODCAST_DETAIL_TIMEOUT_MS else DETAIL_PROVIDER_TIMEOUT_MS,
                isExplicitSingleSource = true,
                fallback = null,
            ) { prov ->
                prov.getPlaylistDetail(playlistId)
            }
        }

    suspend fun getAlbumDetail(sourceId: String, albumId: String): Pair<Playlist, List<Song>>? =
        withContext(Dispatchers.IO) {
            val src = MusicSource.fromId(sourceId) ?: return@withContext null
            callGuarded(
                source = src,
                opName = "getAlbumDetail",
                timeoutMs = DETAIL_PROVIDER_TIMEOUT_MS,
                isExplicitSingleSource = true,
                fallback = null,
            ) { prov ->
                prov.getAlbumDetail(albumId)
            }
        }

    suspend fun prewarmPodcasts(count: Int = 4) = withContext(Dispatchers.IO) {
        (providers[MusicSource.PODCAST] as? PodcastProvider)?.prewarmTopCurated(count)
    }

    suspend fun getTopLists(sourceId: String): List<TopList> = withContext(Dispatchers.IO) {
        val src = MusicSource.fromId(sourceId) ?: return@withContext emptyList()
        callGuarded(
            source = src,
            opName = "getTopLists",
            timeoutMs = DETAIL_PROVIDER_TIMEOUT_MS,
            isExplicitSingleSource = true,
            fallback = emptyList(),
        ) { prov ->
            prov.getTopLists()
        }
    }

    suspend fun getTopListSongs(sourceId: String, topListId: String, limit: Int = 100): List<Song> =
        withContext(Dispatchers.IO) {
            val src = MusicSource.fromId(sourceId) ?: return@withContext emptyList()
            callGuarded(
                source = src,
                opName = "getTopListSongs",
                timeoutMs = if (src == MusicSource.PODCAST) PODCAST_DETAIL_TIMEOUT_MS else DETAIL_PROVIDER_TIMEOUT_MS,
                isExplicitSingleSource = true,
                fallback = emptyList(),
            ) { prov ->
                prov.getTopListSongs(topListId, limit)
            }
        }

    suspend fun getPlaylistCategories(sourceId: String): List<PlaylistCategory> = withContext(Dispatchers.IO) {
        val src = MusicSource.fromId(sourceId) ?: return@withContext emptyList()
        callGuarded(
            source = src,
            opName = "getPlaylistCategories",
            timeoutMs = DETAIL_PROVIDER_TIMEOUT_MS,
            isExplicitSingleSource = true,
            fallback = emptyList(),
        ) { prov ->
            prov.getPlaylistCategories()
        }
    }

    suspend fun getCategoryPlaylists(sourceId: String, categoryId: String, page: Int = 1, limit: Int = 24): List<Playlist> =
        withContext(Dispatchers.IO) {
            val src = MusicSource.fromId(sourceId) ?: return@withContext emptyList()
            callGuarded(
                source = src,
                opName = "getCategoryPlaylists",
                timeoutMs = DETAIL_PROVIDER_TIMEOUT_MS,
                isExplicitSingleSource = true,
                fallback = emptyList(),
            ) { prov ->
                prov.getCategoryPlaylists(categoryId, page, limit)
            }
        }

    suspend fun getUserPlaylists(sourceId: String): List<Playlist> = withContext(Dispatchers.IO) {
        val src = MusicSource.fromId(sourceId) ?: return@withContext emptyList()
        callGuarded(
            source = src,
            opName = "getUserPlaylists",
            timeoutMs = DETAIL_PROVIDER_TIMEOUT_MS,
            isExplicitSingleSource = true,
            fallback = emptyList(),
        ) { prov ->
            prov.getUserPlaylists()
        }
    }

    suspend fun syncPlatformListenStat(source: MusicSource): PlatformListenStat = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        runCatching {
            providers[source]?.getUserListenStat() ?: PlatformListenStat(
                sourceId = source.id,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.UNSUPPORTED,
                message = "${source.displayName} 暂不支持自动同步，可手动校准",
            )
        }.getOrElse { e ->
            PlatformListenStat(
                sourceId = source.id,
                lastSyncedAtMs = nowMs,
                status = PlatformListenSyncStatus.ERROR,
                message = "同步失败：${e.message ?: "网络异常"}",
            )
        }
    }

    suspend fun syncAllFourPlatformListenStats(): List<PlatformListenStat> = coroutineScope {
        ListeningStats.SYNCED_LISTEN_SOURCES.map { src ->
            async(Dispatchers.IO) { syncPlatformListenStat(src) }
        }.awaitAll()
    }

    suspend fun createQrLogin(sourceId: String): QRLoginSession? = withContext(Dispatchers.IO) {
        runCatching { providerFor(sourceId)?.createQrLogin() }.getOrNull()
    }

    suspend fun checkQrLogin(sourceId: String, key: String): QRLoginResult? = withContext(Dispatchers.IO) {
        val result = runCatching { providerFor(sourceId)?.checkQrLogin(key) }.getOrNull()
        if (result?.status == QRLoginStatus.SUCCESS && result.cookie.isBlank()) {
            result.copy(status = QRLoginStatus.FAILED, message = "平台未返回登录凭证，请重新扫码或使用网页登录")
        } else result
    }

    fun looksLikeLink(input: String): Boolean {
        val t = input.trim()
        return t.contains("http://") || t.contains("https://") ||
            Regex("\\bBV[0-9A-Za-z]{10}\\b").containsMatchIn(t)
    }

    internal fun firstLink(rawInput: String): String {
        val urlMatch = Regex("https?://[^\\s\"'<>\\u4e00-\\u9fff]+").find(rawInput)
        return urlMatch?.value ?: rawInput.trim()
    }

    suspend fun parseLink(rawInput: String): ParsedLinkResult? = withContext(Dispatchers.IO) {
        var targetUrl = firstLink(rawInput)

        if (targetUrl.startsWith("http") &&
            (targetUrl.contains("163cn.tv") || targetUrl.contains("b23.tv") ||
                targetUrl.contains("c6.y.qq.com") || targetUrl.contains("qishui.douyin.com/s/") ||
                Regex("https?://t\\d*\\.kugou\\.com/", RegexOption.IGNORE_CASE).containsMatchIn(targetUrl) ||
                Regex("https?://[tcs]\\.kuwo\\.cn/", RegexOption.IGNORE_CASE).containsMatchIn(targetUrl))
        ) {
            targetUrl = resolveRedirectUrl(targetUrl) ?: targetUrl
        }

        CollectionRef.parse(targetUrl)?.let { ref ->
            val result = if (ref.album) getAlbumDetail(ref.source.id, ref.id)
                else getPlaylistDetail(ref.source.id, ref.id)
            return@withContext result?.takeIf { it.second.isNotEmpty() }
                ?.let { ParsedLinkResult.TrackCollection(it.first, it.second) }
        }
        if (targetUrl.contains("music.163.com")) {
            val id = Regex("[?&]id=(\\d+)").find(targetUrl)?.groupValues?.get(1)
                ?: Regex("/(song|playlist|album)/(\\d+)").find(targetUrl)?.groupValues?.get(2)
            if (id != null) {
                return@withContext when {
                    targetUrl.contains("playlist") -> providers[MusicSource.NETEASE]?.getPlaylistDetail(id)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                    targetUrl.contains("album") -> providers[MusicSource.NETEASE]?.getAlbumDetail(id)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                    else -> providers[MusicSource.NETEASE]?.getSongById(id)?.let { ParsedLinkResult.SingleSong(it) }
                }
            }
        }

        if (targetUrl.contains("y.qq.com")) {
            Regex("playlist/(\\d+)|[?&]id=(\\d+)|[?&]disstid=(\\d+)").find(targetUrl)?.let { m ->
                val pid = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                if (pid != null && (targetUrl.contains("playlist") || targetUrl.contains("details") || targetUrl.contains("disstid"))) {
                    return@withContext providers[MusicSource.QQ]?.getPlaylistDetail(pid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            }
            Regex("albumDetail/([0-9A-Za-z]+)").find(targetUrl)?.groupValues?.get(1)?.let { aid ->
                return@withContext providers[MusicSource.QQ]?.getAlbumDetail(aid)?.let {
                    ParsedLinkResult.TrackCollection(it.first, it.second)
                }
            }
            val songId = Regex("songDetail/([0-9A-Za-z]+)").find(targetUrl)?.groupValues?.get(1)
                ?: Regex("[?&](?:songmid|songid)=([0-9A-Za-z]+)").find(targetUrl)?.groupValues?.get(1)
            if (songId != null) {
                return@withContext providers[MusicSource.QQ]?.getSongById(songId)?.let { ParsedLinkResult.SingleSong(it) }
            }
        }

        Regex("\\b(BV[0-9A-Za-z]{10})\\b").find(targetUrl)?.groupValues?.get(1)?.let { bvid ->
            val page = Regex("[?&]p=([1-9][0-9]*)").find(targetUrl)?.groupValues?.get(1)
            val cid = Regex("""$bvid\|([1-9][0-9]*)""").find(targetUrl)?.groupValues?.get(1)
            if (page != null || cid != null) {
                val key = if (cid != null) "$bvid|$cid" else "$bvid?p=$page"
                return@withContext providers[MusicSource.BILIBILI]?.getSongById(key)?.let { ParsedLinkResult.SingleSong(it) }
            }
            val pl = providers[MusicSource.BILIBILI]?.getPlaylistDetail(bvid)
            if (pl != null && pl.second.size > 1) {
                return@withContext ParsedLinkResult.TrackCollection(pl.first, pl.second)
            }
            return@withContext providers[MusicSource.BILIBILI]?.getSongById(bvid)?.let { ParsedLinkResult.SingleSong(it) }
        }

        if (targetUrl.contains("kugou.com")) {
            extractKugouPlaylistIdFromUrl(targetUrl)?.let { pid ->
                providers[MusicSource.KUGOU]?.getPlaylistDetail(pid)?.let {
                    return@withContext ParsedLinkResult.TrackCollection(it.first, it.second)
                }
            }
            Regex("album/(\\d+)").find(targetUrl)?.groupValues?.get(1)?.let { aid ->
                return@withContext providers[MusicSource.KUGOU]?.getAlbumDetail(aid)?.let {
                    ParsedLinkResult.TrackCollection(it.first, it.second)
                }
            }
            Regex("(?i)hash=([a-f0-9]{32})").find(targetUrl)?.groupValues?.get(1)?.let { h ->
                return@withContext providers[MusicSource.KUGOU]?.getSongById(h)?.let { ParsedLinkResult.SingleSong(it) }
            }
            if (targetUrl.startsWith("http")) {
                extractKugouPlaylistIdFromShareHtml(targetUrl)?.let { pid ->
                    providers[MusicSource.KUGOU]?.getPlaylistDetail(pid)?.let {
                        return@withContext ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            }
        }

        if (targetUrl.contains("kuwo.cn")) {
            extractKuwoPlaylistIdFromUrl(targetUrl)?.let { pid ->
                return@withContext providers[MusicSource.KUWO]?.getPlaylistDetail(pid)?.let {
                    ParsedLinkResult.TrackCollection(it.first, it.second)
                }
            }
            Regex("album_detail/(\\d+)").find(targetUrl)?.groupValues?.get(1)?.let { aid ->
                return@withContext providers[MusicSource.KUWO]?.getAlbumDetail(aid)?.let {
                    ParsedLinkResult.TrackCollection(it.first, it.second)
                }
            }
            Regex("play_detail/(\\d+)").find(targetUrl)?.groupValues?.get(1)?.let { rid ->
                return@withContext providers[MusicSource.KUWO]?.getSongById(rid)?.let { ParsedLinkResult.SingleSong(it) }
            }
        }

        if (targetUrl.contains("migu.cn")) {
            Regex("playlistId=(\\d+)|playlist/(\\d+)").find(targetUrl)?.let { m ->
                val pid = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                if (pid != null) {
                    return@withContext providers[MusicSource.MIGU]?.getPlaylistDetail(pid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            }
            Regex("album/(\\d+)").find(targetUrl)?.groupValues?.get(1)?.let { aid ->
                return@withContext providers[MusicSource.MIGU]?.getAlbumDetail(aid)?.let {
                    ParsedLinkResult.TrackCollection(it.first, it.second)
                }
            }
            Regex("song/(\\d+)").find(targetUrl)?.groupValues?.get(1)?.let { cid ->
                return@withContext providers[MusicSource.MIGU]?.getSongById(cid)?.let { ParsedLinkResult.SingleSong(it) }
            }
        }

        if (targetUrl.contains("5sing.kugou.com")) {
            Regex("5sing\\.kugou\\.com/(?:m/detail/)?(yc|fc|bz)[/-](\\d+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.let { m ->
                    val type = m.groupValues[1].lowercase(Locale.ROOT)
                    val sid = m.groupValues[2]
                    return@withContext providers[MusicSource.FIVESING]?.getSongById("$sid|$type")
                        ?.let { ParsedLinkResult.SingleSong(it) }
                }
        }

        if (targetUrl.contains("91q.com")) {
            val tid = Regex("music\\.91q\\.com/(?:#/)?song/([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)
                ?: Regex("[?&](?:TSID|tsid|assetId)=([A-Za-z0-9]+)").find(targetUrl)?.groupValues?.get(1)
            if (tid != null) {
                return@withContext providers[MusicSource.QIANQIAN]?.getSongById(tid)?.let { ParsedLinkResult.SingleSong(it) }
            }
            Regex("music\\.91q\\.com/(?:#/)?album/([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)?.let { aid ->
                    return@withContext providers[MusicSource.QIANQIAN]?.getAlbumDetail(aid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            Regex("music\\.91q\\.com/(?:#/)?(?:songlist|tracklist)/([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)?.let { pid ->
                    return@withContext providers[MusicSource.QIANQIAN]?.getPlaylistDetail(pid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
        }

        if (targetUrl.contains("joox.com")) {
            val sid = PublicCollections.jooxSongId(targetUrl)
                ?: Regex("[?&](?:musicid|songid|id)=(\\d+)", RegexOption.IGNORE_CASE)
                    .find(targetUrl)?.groupValues?.get(1)
            if (sid != null) {
                return@withContext providers[MusicSource.JOOX]?.getSongById(sid)?.let { ParsedLinkResult.SingleSong(it) }
            }
        }

        if (targetUrl.contains("jamendo.com")) {
            Regex("jamendo\\.com/(?:[a-z]{2}/)?playlist/(\\d+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)?.let { pid ->
                    return@withContext providers[MusicSource.JAMENDO]?.getPlaylistDetail(pid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            Regex("jamendo\\.com/(?:[a-z]{2}/)?track/(\\d+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)?.let { tid ->
                    return@withContext providers[MusicSource.JAMENDO]?.getSongById(tid)?.let { ParsedLinkResult.SingleSong(it) }
                }
        }

        if (targetUrl.contains("music.apple.com")) {
            val iParam = Regex("[?&]i=(\\d+)").find(targetUrl)?.groupValues?.get(1)
            val songPath = Regex("music\\.apple\\.com/(?:[a-z]{2}/)?song/(?:[^/?#]+/)?(\\d+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)
            val sid = iParam ?: songPath
            if (sid != null) {
                return@withContext providers[MusicSource.APPLE]?.getSongById(sid)?.let { ParsedLinkResult.SingleSong(it) }
            }
            Regex("music\\.apple\\.com/(?:[a-z]{2}/)?album/(?:[^/?#]+/)?(\\d+)", RegexOption.IGNORE_CASE)
                .find(targetUrl)?.groupValues?.get(1)?.let { aid ->
                    return@withContext providers[MusicSource.APPLE]?.getAlbumDetail(aid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
        }

        if (targetUrl.contains("qishui.com") || targetUrl.contains("qishui.douyin.com") ||
            targetUrl.contains("luna.douyin.com") || targetUrl.contains("music.douyin.com")
        ) {
            Regex("playlist_id=(\\d+)|playlist/(\\d+)").find(targetUrl)?.let { m ->
                val pid = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                if (pid != null) {
                    return@withContext providers[MusicSource.SODA]?.getPlaylistDetail(pid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            }
            Regex("album_id=(\\d+)|album/(\\d+)").find(targetUrl)?.let { m ->
                val aid = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                if (aid != null) {
                    return@withContext providers[MusicSource.SODA]?.getAlbumDetail(aid)?.let {
                        ParsedLinkResult.TrackCollection(it.first, it.second)
                    }
                }
            }
            Regex("track_id=(\\d+)|track/(\\d+)").find(targetUrl)?.let { m ->
                val tid = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                if (tid != null) {
                    return@withContext providers[MusicSource.SODA]?.getSongById(tid)?.let { ParsedLinkResult.SingleSong(it) }
                }
            }
        }

        if (PodcastProvider.looksLikePodcastUrl(targetUrl)) {
            providers[MusicSource.PODCAST]?.getPlaylistDetail(targetUrl)?.let {
                return@withContext ParsedLinkResult.TrackCollection(it.first, it.second)
            }
        }

        null
    }

    suspend fun parsePlaylistLink(
        rawInput: String,
        preferredSource: MusicSource? = null,
    ): Pair<Playlist, List<Song>>? = withContext(Dispatchers.IO) {
        val text = rawInput.trim()
        if (text.isEmpty()) return@withContext null

        if (preferredSource == MusicSource.PODCAST) {
            val urlMatch = Regex("https?://[^\\s\"'<>\\u4e00-\\u9fff]+").find(text)?.value ?: text
            runCatching { providers[MusicSource.PODCAST]?.getPlaylistDetail(urlMatch) }.getOrNull()?.let {
                return@withContext it
            }
        }

        val parsed = parseLink(text)
        if (parsed is ParsedLinkResult.TrackCollection && !parsed.playlist.isAlbum) {
            return@withContext parsed.playlist to parsed.songs
        }

        Regex("(collection_\\d+_\\d+_\\d+_\\d+)").find(text)?.groupValues?.get(1)?.let { gcid ->
            providers[MusicSource.KUGOU]?.getPlaylistDetail(gcid)?.let { return@withContext it }
        }

        if (preferredSource != null && text.all { it.isDigit() } && text.length >= 2) {
            runCatching { providers[preferredSource]?.getPlaylistDetail(text) }.getOrNull()?.let {
                return@withContext it
            }
        }

        null
    }

    internal fun extractKugouPlaylistIdFromUrl(url: String): String? {
        Regex("[?&](?:global_collection_id|gcid|global_specialid)=([A-Za-z0-9_]+)", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.get(1)?.let { return it }
        Regex("special/single/(\\d+)").find(url)?.groupValues?.get(1)?.let { return it }
        Regex("[?&]specialid=(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.let { return it }
        val uid = Regex("[?&](?:uid|userid|list_create_userid)=(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)
        val listId = Regex("[?&](?:listid|list_create_listid)=(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)
        if (!uid.isNullOrBlank() && !listId.isNullOrBlank()) {
            return "collection_3_${uid}_${listId}_0"
        }
        return null
    }

    internal fun extractKuwoPlaylistIdFromUrl(url: String): String? {
        Regex("playlist_detail/(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.let { return it }
        Regex("/playlist/(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.let { return it }
        Regex("[?&](?:pid|listid|c_id)=(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.let { return it }
        if (url.contains("playlist", ignoreCase = true) ||
            url.contains("newh5app", ignoreCase = true) ||
            url.contains("h5app", ignoreCase = true) ||
            url.contains("share", ignoreCase = true)
        ) {
            Regex("[?&]id=(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    private fun extractKugouPlaylistIdFromShareHtml(url: String): String? {
        return runCatching {
            val html = HttpClientFactory.getString(
                url,
                headers = mapOf("User-Agent" to HttpClientFactory.UA_MOBILE_KUGOU),
                randomIp = true,
            )
            Regex("\"(?:global_collection_id|global_specialid|gcid)\"\\s*:\\s*\"([A-Za-z0-9_]+)\"")
                .find(html)?.groupValues?.get(1)
                ?: Regex("(collection_\\d+_\\d+_\\d+_\\d+)").find(html)?.groupValues?.get(1)
                ?: Regex("\"?specialid\"?\\s*[:=]\\s*\"?(\\d{3,})\"?").find(html)?.groupValues?.get(1)
        }.getOrNull()
    }

    private fun resolveRedirectUrl(shortUrl: String): String? {
        var current = shortUrl
        repeat(3) {
            val next = try {
                HttpClientFactory.getResponse(current, okHttp = HttpClientFactory.noRedirectClient).use { resp ->
                    resp.header("Location")
                }
            } catch (_: Exception) {
                null
            }
            if (next.isNullOrBlank() || next == current) return current
            current = if (next.startsWith("http")) next else current
        }
        return current
    }

    private fun normalizeTitle(raw: String): String = normalizeMatchTitle(raw)

    companion object {
        const val SEARCH_PROVIDER_TIMEOUT_MS = 4_800L
        // A cold Jamendo metadata lookup can require several sequential catalogue requests.
        // Only direct catalogue searches get this budget. Playback fallbacks stay short.
        internal fun catalogueTimeoutMs(source: MusicSource) =
            if (source == MusicSource.JAMENDO) 10_000L else SEARCH_PROVIDER_TIMEOUT_MS
        internal val LYRIC_PROVIDERS = listOf(
            MusicSource.NETEASE, MusicSource.KUWO, MusicSource.KUGOU, MusicSource.QQ,
            MusicSource.MIGU, MusicSource.QIANQIAN, MusicSource.FIVESING, MusicSource.SODA,
            MusicSource.JOOX, MusicSource.JAMENDO,
        )
        private val INSTRUMENTAL_NOTICE = Regex(
            """(?:(?:此|本)?(?:歌曲|乐曲|樂曲|曲)[为為是]?(?:[没沒]有填[词詞]的)?)?(?:纯音乐|純音樂)(?:[请請]您?欣[赏賞])?|instrumental(?:version)?"""
        )
        private val LYRIC_CREDIT = Regex("""^\s*(?:作词|作曲|编曲|制作人|作詞|編曲|词|曲|詞|混音|录音|监制|出品|lyrics by|composed by)\s*[:：]""", RegexOption.IGNORE_CASE)

        private fun String.hasVisibleText() = any { !it.isWhitespace() && it != '\uFEFF' && it != '\u200B' }

        private fun ParsedLyrics.withContent(): ParsedLyrics? = takeIf { lines.any { LyricParser.isMusicText(it.text) } }

        // Bilibili credits the uploader, not necessarily the performer. Use only explicit
        // artist/title pairs; never remove version labels or change the playback identity.
        private val VIDEO_LABEL = Regex("""(?i)(?:【|\[)(?:官方\s*)?(?:MV|歌词版|歌词视频|官方视频|中字|双语字幕|official (?:music )?video)(?:】|])""")
        private val VIDEO_CREDIT = Regex("""^(.+?)\s+[-–—]\s+(.+)$""")
        private val VIDEO_TITLE = Regex("""^([^《》]+?)\s*《([^《》]+)》$""")

        internal fun lyricSearchTarget(song: Song): Song {
            if (song.source != MusicSource.BILIBILI.id) return song
            val label = VIDEO_LABEL.replace(song.name, " ").trim()
            val pair = VIDEO_CREDIT.matchEntire(label) ?: VIDEO_TITLE.matchEntire(label)
                ?: return song.copy(name = label)
            val artist = pair.groupValues[1].trim()
            val title = pair.groupValues[2].trim().removeSurrounding("《", "》").trim()
            if (detectedVariantTags(artist).isNotEmpty() || artist.isBlank() || title.isBlank()) return song
            return song.copy(name = title, artist = artist)
        }

        private fun ParsedLyrics.isInstrumentalNotice(): Boolean {
            val notice = lines.singleOrNull { it.text.hasVisibleText() } ?: return false
            return INSTRUMENTAL_NOTICE.matches(textKey(metadata(notice.text)))
        }

        internal fun ParsedLyrics.needsWordTimings(): Boolean = isTimed && !isInstrumentalNotice() &&
            lines.any { it.words.isEmpty() && LyricParser.isMusicText(it.text) }

        internal suspend fun findLyricFallback(
            sources: List<MusicSource>,
            primary: ParsedLyrics,
            lookup: suspend (MusicSource, (ParsedLyrics) -> Unit) -> Unit,
        ): ParsedLyrics {
            // One writer per slot. Keep partial hits outside the timeout, even while
            // the same provider tries another ID or its partner is still searching.
            val matches = arrayOfNulls<ParsedLyrics>(sources.size)
            withTimeoutOrNull(15_000L) {
                for (wave in sources.indices.chunked(2)) {
                    currentCoroutineContext().ensureActive()
                    val pending = wave.associateWith { index ->
                        async {
                            lookup(sources[index]) { hit ->
                                if (matches[index] == null || (hit.isTimed && !hit.isInstrumentalNotice())) {
                                    matches[index] = hit
                                }
                            }
                        }
                    }.toMutableMap()
                    while (pending.isNotEmpty()) {
                        val done = select<Int> { pending.forEach { (index, job) -> job.onAwait { index } } }
                        pending.remove(done)
                        val hit = matches[done] ?: continue
                        if (hit.isTimed && !hit.isInstrumentalNotice()) {
                            pending.values.forEach { it.cancel() }
                            return@withTimeoutOrNull
                        }
                    }
                }
            }
            val hits = matches.filterNotNull()
            val lyrics = hits.filterNot { it.isInstrumentalNotice() }
            return lyrics.firstOrNull { it.isTimed } ?: primary.takeUnless { it.isEmpty }
                ?: lyrics.firstOrNull() ?: hits.firstOrNull() ?: ParsedLyrics()
        }

        const val FALLBACK_SEARCH_TIMEOUT_MS = 3_400L
        const val RESOLVE_PROVIDER_TIMEOUT_MS = 6_000L
        const val PODCAST_RESOLVE_TIMEOUT_MS = 9_000L
        const val DETAIL_PROVIDER_TIMEOUT_MS = 12_000L
        const val PODCAST_DETAIL_TIMEOUT_MS = 15_000L
        const val SEARCH_CACHE_TTL_MS = 45_000L
        const val STREAM_CACHE_TTL_MS = 120_000L
        private const val PROGRESSIVE_EMIT_INTERVAL_MS = 120L

        private val LOSSLESS_EXTS = setOf("flac", "wav", "alac", "ape")

        internal fun minimumDesiredBitrateKbps(quality: AudioQuality): Int = when (quality) {
            AudioQuality.AUTO,
            AudioQuality.MASTER,
            AudioQuality.HIRES,
            AudioQuality.LOSSLESS,
            AudioQuality.ATMOS,
            AudioQuality.ATMOS_51,
            AudioQuality.SPATIAL,
            AudioQuality.VIVID -> 700
            AudioQuality.ULTRA -> 500
            AudioQuality.HIGH -> 300
            AudioQuality.HIGHER -> 180
            AudioQuality.STANDARD,
            AudioQuality.LOW,
            AudioQuality.PREVIEW -> 0
        }

        internal fun streamQualityScore(stream: ResolvedStream): Int {
            if (stream.isPreview) return -1
            val ext = stream.ext.trim().lowercase(Locale.ROOT)
            val br = stream.bitrate.coerceAtLeast(0)
            return if (ext in LOSSLESS_EXTS) maxOf(br, 900) + 100 else br
        }

        private val ORIGINAL_RECORDING_SOURCES = setOf(
            MusicSource.PODCAST, MusicSource.BILIBILI, MusicSource.FIVESING, MusicSource.JAMENDO,
        )

        internal fun shouldSeekHigherQualityCrossSource(
            primarySource: MusicSource?,
            primaryStream: ResolvedStream,
            quality: AudioQuality,
        ): Boolean {
            if (primarySource in ORIGINAL_RECORDING_SOURCES) return false
            if (primaryStream.isPreview) return true
            val desired = minimumDesiredBitrateKbps(quality)
            return desired > 0 && streamQualityScore(primaryStream) < desired
        }

        /**
         * 跨源换源候选池：覆盖除预览源（Apple 公开接口仅 30s）以外的全部 11 个在线平台。
         * 熔断器会选择健康源优先探测。
         */
        internal val CROSS_SOURCE_FALLBACK_POOL: List<MusicSource> = listOf(
            MusicSource.KUWO,
            MusicSource.MIGU,
            MusicSource.NETEASE,
            MusicSource.KUGOU,
            MusicSource.QQ,
            MusicSource.BILIBILI,
            MusicSource.QIANQIAN,
            MusicSource.FIVESING,
            MusicSource.JAMENDO,
            MusicSource.JOOX,
            MusicSource.SODA,
        )

        private const val MAX_LYRIC_DURATION_DIFF_SECONDS = 3
        private val NON_WORD = Regex("""[^\p{L}\p{M}\p{N}]+""")
        private val RELEASE_YEAR = Regex("""(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])""")
        private val UNKNOWN_ARTISTS = setOf(
            "unknown", "unknownartist", "variousartists", "未知", "未知歌手", "未知艺术家", "群星", "本地下载",
        )
        private val ARTIST_SEPARATOR = Regex("""[/、,;&+|]|\s+(?:feat(?:uring)?|ft)\.?\s+""")
        private val TITLE_NOTES = Regex("""\([^()]*\)|\[[^\[\]]*]|【[^【】]*】""")
        private val CREDIT_NOTE = Regex("""(?:feat(?:uring)?|ft)\.?\s+(.+)""")
        private val SOUNDTRACK_NOTE = Regex("""(?:电影|电视剧|影视剧|网剧|动画|动漫|游戏)?(?:《[^》]+》)?(?:主题曲|片头曲|片尾曲|插曲|推广曲)""")

        private fun metadata(raw: String): String =
            Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

        private fun textKey(raw: String): String = raw.replace(NON_WORD, "")

        // Keep English tags on word boundaries: "Alive", "Discovery" and "Delivery" are titles.
        private fun versionLabel(chinese: String, english: String): Regex =
            Regex("""(?:$chinese|(?<![a-z])(?:$english)(?![a-z]))(?:\s*(?:版本?|version|ver\.?))?""")

        private val VARIANT_TAG_PATTERNS = listOf(
            "live" to versionLabel("现场|現場|演唱会|演唱會", "live|concert"),
            "cover" to versionLabel("翻唱|翻弹|翻彈|翻奏", "cover"),
            "dj" to Regex("""(?<![a-z])dj(?![a-z])(?:\s*版)?"""),
            "remix" to versionLabel("混音|混剪", "remix|rmx|club mix|dance mix"),
            "remaster" to versionLabel("重制|重製|复刻|復刻|母带重制|母帶重製", """re[- ]?master(?:ed)?"""),
            "rerecord" to versionLabel("重录|重錄|重新录制|重新錄製", """re[- ]?record(?:ed|ing)?"""),
            "instrumental" to versionLabel("伴奏|纯音乐|純音樂|消音", """instrumental|karaoke|ktv|off[- ]?vocal"""),
            "acoustic" to versionLabel("不插电|不插電|原声吉他", "acoustic|unplugged"),
            "demo" to versionLabel("小样|小樣", "demo"),
            "speed" to versionLabel("加速", """sped[- ]?up|speed[- ]?up"""),
            "nightcore" to Regex("""(?<![a-z])nightcore(?![a-z])"""),
            "variable" to Regex("变速版?|變速版?"),
            "slow" to versionLabel("慢速|减速|減速|降速", "slowed|slow motion"),
            "pitchup" to Regex("升[调調]版?"),
            "pitchdown" to Regex("降[调調]版?"),
            "ringtone" to versionLabel("铃声|鈴聲|片段|高潮版|剪辑版|试听版", "ringtone|preview"),
            "edit" to versionLabel("电台版|電台版|短版", """radio[- ]?edit|tv[- ]?size|short[- ]?ver(?:sion)?"""),
            "medley" to versionLabel("串烧|串燒|合集|联唱|聯唱", "medley|mashup"),
        )

        internal fun detectedVariantTags(rawTitle: String): Set<String> {
            val title = metadata(rawTitle)
            return VARIANT_TAG_PATTERNS.filter { (_, pattern) -> pattern.containsMatchIn(title) }
                .mapTo(mutableSetOf()) { it.first }
        }

        internal fun extractArtistTokens(rawArtist: String): List<String> =
            metadata(rawArtist).split(ARTIST_SEPARATOR)
                .map(::textKey)
                .filter { it.isNotBlank() && it !in UNKNOWN_ARTISTS }
                .distinct()

        internal fun buildFallbackQueries(target: Song): List<String> {
            val full = "${target.name} ${target.artist}".trim()
            if (full.isBlank()) return emptyList()
            val cleanTitle = target.name
                .replace(Regex("""\([^)]*\)|（[^）]*）|\[[^]]*]"""), " ")
                .replace(Regex("""(?i)\b(feat\.?|ft\.?)\b.*$"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            val primaryArtist = target.artist
                .split('/', '、', ',', '，', ';', '；', '&', '+')
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
            val simplified = "$cleanTitle $primaryArtist".trim()
            return buildList {
                add(full)
                if (simplified.isNotBlank() && !simplified.equals(full, ignoreCase = true)) {
                    add(simplified)
                }
            }
        }

        // Keep the year, venue, remix artist, language and unknown qualifiers. Only
        // recognized labels are interchangeable, e.g. "(Live)" and "［现场版］".
        internal fun normalizeMatchTitle(raw: String): String =
            normalizedTitle(metadata(raw), mutableSetOf(), mutableSetOf())

        private fun normalizedTitle(raw: String, versions: MutableSet<String>, artists: MutableSet<String>): String {
            var title = TITLE_NOTES.replace(raw) { note ->
                val text = note.value.drop(1).dropLast(1).trim()
                val credit = CREDIT_NOTE.matchEntire(text)
                when {
                    credit != null -> {
                        artists += extractArtistTokens(credit.groupValues[1])
                        " "
                    }
                    SOUNDTRACK_NOTE.matches(text) -> " "
                    else -> note.value
                }
            }
            for ((tag, pattern) in VARIANT_TAG_PATTERNS) {
                title = pattern.replace(title) {
                    versions += tag
                    " $tag "
                }
            }
            return textKey(title)
        }

        private data class Recording(
            val title: String,
            val versions: Set<String>,
            val artists: Set<String>,
        )

        private fun recording(song: Song): Recording? {
            val artists = extractArtistTokens(song.artist).toMutableSet()
            if (artists.isEmpty()) return null
            val versions = mutableSetOf<String>()
            val title = normalizedTitle(metadata(song.name), versions, artists)
            if (title.isEmpty()) return null
            // Accept explicit release labels, not an arbitrary word in an album name
            // like "Live Forever" or the fact a release is a compilation (合集).
            val album = metadata(song.album).trim()
            if (album.isNotEmpty()) {
                val labels = TITLE_NOTES.findAll(album).flatMap { detectedVariantTags(it.value) }.toMutableSet()
                for ((tag, pattern) in VARIANT_TAG_PATTERNS) {
                    if (pattern.findAll(album).any { it.range.last == album.lastIndex }) labels += tag
                }
                labels.remove("medley")
                if (labels.isNotEmpty()) {
                    versions += labels
                    versions += RELEASE_YEAR.findAll(album).map { it.value }
                }
            }
            if (song.source == MusicSource.FIVESING.id) {
                val type = song.extra["songtype"]?.takeIf(String::isNotBlank) ?: song.id.substringAfter('|', "")
                when (type.lowercase(Locale.ROOT)) {
                    "fc" -> versions += "cover"
                    "bz" -> versions += "instrumental"
                }
            }
            return Recording(title, versions, artists)
        }

        internal fun selectLyricFallbackCandidate(target: Song, candidates: List<Song>): Song? =
            selectRecording(target, candidates, strictTiming = true)

        internal fun selectFallbackCandidate(target: Song, candidates: List<Song>): Song? =
            selectRecording(target, candidates, strictTiming = target.isVip)

        internal fun durationCompatible(targetSeconds: Int, candidateSeconds: Int): Boolean {
            if (targetSeconds <= 0 || candidateSeconds <= 0) return true
            // A long track must not gain a minute of tolerance. Be stricter on short tracks.
            val tolerance = (minOf(targetSeconds, candidateSeconds) / 20).coerceIn(3, 10)
            return kotlin.math.abs(targetSeconds - candidateSeconds) <= tolerance
        }

        private fun selectRecording(target: Song, candidates: List<Song>, strictTiming: Boolean): Song? {
            val original = recording(target) ?: return null
            var best: Song? = null
            var bestDiff = Int.MAX_VALUE
            var bestCredits = false
            for (candidate in candidates) {
                val diff = if (target.duration > 0 && candidate.duration > 0) {
                    kotlin.math.abs(target.duration - candidate.duration)
                } else Int.MAX_VALUE
                if (!durationCompatible(target.duration, candidate.duration)) continue
                if (strictTiming && diff != Int.MAX_VALUE && diff > MAX_LYRIC_DURATION_DIFF_SECONDS) continue

                val other = recording(candidate) ?: continue
                if (original.title != other.title || original.versions != other.versions) continue
                val sameCredits = original.artists == other.artists
                // A provider may omit secondary credits. Never accept just a guest
                // in common, a new collaborator or missing credits at unknown timing.
                if (!sameCredits && !(other.artists.size == 1 &&
                    other.artists.first() == original.artists.first() &&
                    diff <= MAX_LYRIC_DURATION_DIFF_SECONDS)
                ) continue

                if (best == null || (sameCredits && !bestCredits) ||
                    (sameCredits == bestCredits && diff < bestDiff)
                ) {
                    best = candidate
                    bestDiff = diff
                    bestCredits = sameCredits
                }
            }
            return best
        }

        internal fun <T> interleaveResults(lists: List<List<T>>): List<T> {
            val maxLen = lists.maxOfOrNull { it.size } ?: 0
            if (maxLen == 0) return emptyList()
            val out = ArrayList<T>(lists.sumOf { it.size })
            for (i in 0 until maxLen) {
                for (list in lists) {
                    if (i < list.size) out.add(list[i])
                }
            }
            return out
        }
    }
}
