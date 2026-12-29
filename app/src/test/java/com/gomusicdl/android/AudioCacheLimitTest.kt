package com.gomusicdl.android

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.player.DynamicLruCacheEvictor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class AudioCacheLimitTest {
    @Test
    fun presetsExtendTo32GbWithoutChangingTheDefault() {
        assertEquals(256, AppSettings().audioCacheMaxMb)
        assertEquals(listOf(256, 512, 1024, 2048, 4096, 8192, 16384, 32768), AppSettings.CACHE_LIMIT_OPTIONS_MB)
        assertEquals("32 GB", AppSettings.cacheLimitLabel(32768))
        assertEquals("1536 MB", AppSettings.cacheLimitLabel(1536))
    }

    @Test
    fun presetsAndLegacyLimitsRoundTripThroughBackupSettings() {
        (AppSettings.CACHE_LIMIT_OPTIONS_MB + listOf(128, 1536)).forEach { mb ->
            val json = AppRepository.settingsToJson(AppSettings(audioCacheMaxMb = mb))
            assertEquals(mb, json.getInt("audioCacheMaxMb"))
            assertEquals(mb, AppRepository.jsonToSettings(json).audioCacheMaxMb)
        }
    }

    @Test
    fun backupImportKeepsMissingLimitAndClampsOutOfRangeValues() {
        val local = AppSettings(audioCacheMaxMb = 8192)
        assertEquals(8192, AppRepository.jsonToSettings(JSONObject(), local).audioCacheMaxMb)
        val tooSmall = JSONObject().put("audioCacheMaxMb", 127)
        val tooLarge = JSONObject().put("audioCacheMaxMb", 32769)
        assertEquals(128, AppRepository.jsonToSettings(tooSmall).audioCacheMaxMb)
        assertEquals(32768, AppRepository.jsonToSettings(tooLarge).audioCacheMaxMb)
    }

    @Test
    fun byteLimitsClampWithoutOverflow() {
        assertEquals(134_217_728L, AppSettings.cacheLimitBytes(-1))
        assertEquals(1_610_612_736L, AppSettings.cacheLimitBytes(1536))
        assertEquals(34_359_738_368L, AppSettings.cacheLimitBytes(32768))
        assertEquals(34_359_738_368L, AppSettings.cacheLimitBytes(Int.MAX_VALUE))
    }

    @Test
    @OptIn(UnstableApi::class)
    fun raisingLimitKeepsSpansAndLoweringItEvictsLeastRecentlyUsedFirst() {
        val evictor = DynamicLruCacheEvictor(AppSettings.cacheLimitBytes(2048))
        val removed = mutableListOf<String>()
        // Emulate Media3's removeSpan callback without writing any files.
        val cache = Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { proxy, method, args ->
            check(method.name == "removeSpan")
            val span = args[0] as CacheSpan
            removed.add(span.key)
            evictor.onSpanRemoved(proxy as Cache, span)
            null
        } as Cache
        val gib = 1024L * 1024L * 1024L
        evictor.onSpanAdded(cache, CacheSpan("recent", 0, 2 * gib, 3, null))
        evictor.updateMaxBytes(AppSettings.cacheLimitBytes(32768), cache)
        evictor.onSpanAdded(cache, CacheSpan("oldest", 0, 16 * gib, 1, null))
        evictor.onSpanAdded(cache, CacheSpan("older", 0, 14 * gib, 2, null))
        assertEquals(emptyList<String>(), removed)
        evictor.updateMaxBytes(AppSettings.cacheLimitBytes(16384), cache)
        assertEquals(listOf("oldest"), removed)
        evictor.updateMaxBytes(AppSettings.cacheLimitBytes(2048), cache)
        assertEquals(listOf("oldest", "older"), removed)
    }
}
