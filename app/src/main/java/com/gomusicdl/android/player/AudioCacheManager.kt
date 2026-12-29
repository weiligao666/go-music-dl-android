package com.gomusicdl.android.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.Song
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.TreeSet

/**
 * Runtime-adjustable LRU cache evictor for Media3 [SimpleCache].
 * Allows changing max cache size without restarting ExoPlayer.
 */
@OptIn(UnstableApi::class)
internal class DynamicLruCacheEvictor(initialMaxBytes: Long) : CacheEvictor {

    @Volatile
    var maxBytes: Long = initialMaxBytes.coerceAtLeast(64L * 1024L * 1024L)
        private set

    private val leastRecentlyUsed = TreeSet<CacheSpan>(Comparator { lhs, rhs ->
        val d = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
        if (d == 0L) lhs.compareTo(rhs) else if (d < 0L) -1 else 1
    })

    private var currentSize: Long = 0L

    @Synchronized
    fun updateMaxBytes(newMaxBytes: Long, cache: Cache?) {
        maxBytes = newMaxBytes.coerceAtLeast(64L * 1024L * 1024L)
        if (cache != null) {
            evictCache(cache, 0L)
        }
    }

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() = Unit

    @Synchronized
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
            evictCache(cache, length)
        }
    }

    @Synchronized
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.add(span)
        currentSize += span.length
        evictCache(cache, 0L)
    }

    @Synchronized
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        if (leastRecentlyUsed.remove(span)) {
            currentSize -= span.length
        }
    }

    @Synchronized
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    private fun evictCache(cache: Cache, requiredSpace: Long) {
        val limit = maxBytes
        while (currentSize + requiredSpace > limit && leastRecentlyUsed.isNotEmpty()) {
            val oldest = leastRecentlyUsed.first()
            runCatching { cache.removeSpan(oldest) }.onFailure {
                leastRecentlyUsed.remove(oldest)
                currentSize = (currentSize - oldest.length).coerceAtLeast(0L)
            }
        }
    }
}

/**
 * Shared ExoPlayer disk cache + per-URL HTTP header registry.
 * - Avoids duplicate downloads when a track has already been streamed completely at the same quality.
 * - Isolates per-track anti-hotlink headers by URL/host so fast track skipping never mixes platform headers.
 * - Applies the audio cache limit from [AppSettings] at startup and while playing.
 */
@OptIn(UnstableApi::class)
object AudioCacheManager {

    // Preferences are written asynchronously, so initialization can race a settings change.
    private var configuredLimitBytes: Long? = null

    @Volatile
    private var cache: SimpleCache? = null

    @Volatile
    private var evictor: DynamicLruCacheEvictor? = null

    private fun readSavedLimitBytes(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences("go_music_dl_prefs", Context.MODE_PRIVATE)
        return AppSettings.cacheLimitBytes(prefs.getInt("audio_cache_max_mb", AppSettings.DEFAULT_CACHE_LIMIT_MB))
    }

    fun updateCacheLimitMb(maxMb: Int) {
        val bytes = AppSettings.cacheLimitBytes(maxMb)
        val current = synchronized(this) {
            configuredLimitBytes = bytes
            cache
        } ?: return
        // Match the cache -> evictor lock order used by Media3 callbacks during playback.
        synchronized(current) {
            evictor?.updateMaxBytes(bytes, current)
        }
    }

    private val urlHeaders: MutableMap<String, Map<String, String>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Map<String, String>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?): Boolean {
                return size > 48
            }
        }
    )

    private val hostHeaders: MutableMap<String, Map<String, String>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Map<String, String>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?): Boolean {
                return size > 24
            }
        }
    )

    fun registerStreamHeaders(url: String, headers: Map<String, String>) {
        if (url.isBlank() || headers.isEmpty()) return
        val copy = headers.filterKeys { it.isNotBlank() }.filterValues { it.isNotBlank() }
        if (copy.isEmpty()) return
        urlHeaders[url] = copy
        runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { host ->
            hostHeaders[host] = copy
        }
    }

    fun headersForUrl(url: String): Map<String, String> {
        urlHeaders[url]?.let { return it }
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()
        if (!host.isNullOrBlank()) {
            hostHeaders[host]?.let { return it }
        }
        return emptyMap()
    }

    fun buildCacheKey(song: Song, ext: String, bitrate: Int): String {
        val cleanExt = ext.lowercase().ifBlank { "audio" }
        return "v1_${song.source}_${song.id}_${cleanExt}_${bitrate}"
    }

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        cache?.let { return it }
        val dir = File(context.applicationContext.cacheDir, "exo_audio_cache").apply { mkdirs() }
        val db = StandaloneDatabaseProvider(context.applicationContext)
        val dynamicEvictor = DynamicLruCacheEvictor(configuredLimitBytes ?: readSavedLimitBytes(context))
        evictor = dynamicEvictor
        return SimpleCache(dir, dynamicEvictor, db).also { cache = it }
    }

    /**
     * If [cacheKey] is 100% cached on disk, copies it directly into [destFile] with zero network requests.
     */
    fun copyCompleteCachedToFile(context: Context, cacheKey: String, destFile: File): Boolean {
        if (cacheKey.isBlank()) return false
        return runCatching {
            val simpleCache = getCache(context)
            val contentLength = ContentMetadata.getContentLength(simpleCache.getContentMetadata(cacheKey))
            if (contentLength <= 0L) return@runCatching false
            if (!simpleCache.isCached(cacheKey, 0L, contentLength)) return@runCatching false

            val cacheOnlyDataSource = CacheDataSource.Factory()
                .setCache(simpleCache)
                .setUpstreamDataSourceFactory(null)
                .setCacheWriteDataSinkFactory(null)
                .createDataSource()

            val spec = DataSpec.Builder()
                .setUri(Uri.parse("cache://gomusicdl/$cacheKey"))
                .setKey(cacheKey)
                .setPosition(0L)
                .setLength(contentLength)
                .build()

            try {
                cacheOnlyDataSource.open(spec)
                FileOutputStream(destFile).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var copied = 0L
                    while (copied < contentLength) {
                        val n = cacheOnlyDataSource.read(buf, 0, buf.size)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        copied += n
                    }
                    copied == contentLength
                }
            } finally {
                runCatching { cacheOnlyDataSource.close() }
            }
        }.getOrDefault(false)
    }

    fun getCacheSizeBytes(context: Context): Long {
        val exoSize = runCatching { getCache(context).cacheSpace }.getOrDefault(0L)
        val decDir = File(context.applicationContext.cacheDir, "decrypted_audio")
        val decSize = decDir.listFiles()?.sumOf { it.length() } ?: 0L
        return exoSize + decSize
    }

    fun clearAllCache(context: Context) {
        runCatching {
            val simpleCache = getCache(context)
            for (key in simpleCache.keys.toList()) {
                simpleCache.removeResource(key)
            }
        }
        runCatching {
            File(context.applicationContext.cacheDir, "decrypted_audio").listFiles()?.forEach { it.delete() }
        }
    }
}
