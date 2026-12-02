package com.gomusicdl.android.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.gomusicdl.android.model.Song
import java.io.File
import java.io.FileOutputStream
import java.util.Collections

/**
 * Shared ExoPlayer disk cache + per-URL HTTP header registry.
 * - Avoids duplicate downloads when a track has already been streamed completely at the same quality.
 * - Isolates per-track anti-hotlink headers by URL/host so fast track skipping never mixes platform headers.
 */
@OptIn(UnstableApi::class)
object AudioCacheManager {

    private const val MAX_CACHE_BYTES = 256L * 1024L * 1024L // 256 MB LRU audio cache

    @Volatile
    private var cache: SimpleCache? = null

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
        val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
        return SimpleCache(dir, evictor, db).also { cache = it }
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
