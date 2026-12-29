package com.gomusicdl.android

import com.gomusicdl.android.engine.JamendoProvider
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.QqProvider
import com.gomusicdl.android.engine.SeparateDownloadProvider
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.engine.recommendHeartTracks
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.QRLoginResult
import com.gomusicdl.android.model.QRLoginStatus
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccountPlaybackTest {
    private val song = Song("123", "示例", "歌手", source = "netease", isVip = true)
    private val full = ResolvedStream("https://test.invalid/full", bitrate = 128)
    private val preview = ResolvedStream("https://test.invalid/clip", isPreview = true)

    private open class Fake(override val source: MusicSource) : MusicProvider {
        override fun checkQrLogin(key: String) = QRLoginResult(source.id, key, QRLoginStatus.SUCCESS, cookie = " ")
    }

    private fun engine(vararg providers: MusicProvider) =
        MusicAggregator(SourceCircuitBreaker(), providers.associateBy { it.source })

    @Test fun switchingAccountsInvalidatesOnlyThatPlatformsRemoteRecords() {
        val agg = engine(Fake(MusicSource.QQ), Fake(MusicSource.KUWO))
        agg.updateCookies(mapOf("qq" to "one", "kuwo" to "two"))
        val qqVersion = agg.accountVersionFor(MusicSource.QQ)
        val kuwoVersion = agg.accountVersionFor(MusicSource.KUWO)
        agg.updateCookie("qq", "three")
        assertNotEquals(qqVersion, agg.accountVersionFor(MusicSource.QQ))
        assertEquals(kuwoVersion, agg.accountVersionFor(MusicSource.KUWO))
        val stats = ListeningStats(localTotalSeconds = 20)
            .withPlatformStat(PlatformListenStat("qq", syncedSeconds = 500, accountName = "old"))
            .withManualPlatformSeconds("qq", 30)
            .withPlatformIncluded("qq", false)
            .withoutRemoteAccount("qq")
        val cleared = stats.platforms.getValue("qq")
        assertEquals("", cleared.accountName)
        assertEquals(0L, cleared.syncedSeconds)
        assertFalse(cleared.includeInTotal)
        assertEquals(30L, cleared.manualSeconds)
        assertEquals(20L, stats.localTotalSeconds)
    }

    @Test fun vipFallbackAvoidsSameTitleByUnrelatedSingerOrLiveVersion() {
        val alternative = song.copy(source = "kuwo", id = "other")
        val wrong = listOf(alternative.copy(artist = "其他人"), alternative.copy(name = "示例 (Live)"))
        assertNull(MusicAggregator.selectFallbackCandidate(song, wrong))
        assertEquals(alternative, MusicAggregator.selectFallbackCandidate(song, wrong + alternative))
    }

    @Test fun dedicatedDownloadPermissionIsRecheckedEvenWithCachedFullPlayback() = runBlocking {
        val provider = object : Fake(MusicSource.JAMENDO), SeparateDownloadProvider {
            var allowed = true
            override fun resolveStream(song: Song, quality: AudioQuality) = full
            override fun resolveDownload(song: Song, quality: AudioQuality) =
                if (allowed) full.copy(url = "https://test.invalid/download") else null
        }
        val agg = engine(provider)
        val track = song.copy(source = provider.source.id)
        assertEquals(full, agg.resolveStream(track)?.second)
        assertEquals("https://test.invalid/download", agg.resolveDownload(track, AudioQuality.AUTO, true, false)?.second?.url)
        provider.allowed = false
        assertNull(agg.resolveDownload(track, AudioQuality.AUTO, true, false))
    }

    @Test fun accountFullVersionWinsOverUnrelatedQualityUpgrade() = runBlocking {
        val original = object : Fake(MusicSource.NETEASE) {
            override fun resolveStream(song: Song, quality: AudioQuality) = full
        }
        val other = object : Fake(MusicSource.KUWO) {
            var queries = 0
            override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
                queries++
                return listOf(song.copy(source = source.id))
            }
            override fun resolveStream(song: Song, quality: AudioQuality) = full.copy(ext = "flac")
        }
        val agg = engine(original, other)
        agg.updateCookies(mapOf("netease" to "account"))
        assertEquals(song to full, agg.resolveStream(song))
        assertEquals(0, other.queries)
        agg.updateCookie("netease", "")
        assertFalse(MusicSource.NETEASE in agg.accountSources)
    }

    @Test fun lateGuestResultsCannotRepopulateTheAccountCache() = runBlocking {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val provider = object : Fake(MusicSource.NETEASE) {
            @Volatile var guest = true
            override fun updateCookie(cookie: String) { guest = cookie.isBlank() }
            override fun resolveStream(song: Song, quality: AudioQuality): ResolvedStream {
                if (!guest) return full
                entered.countDown()
                check(resume.await(3, TimeUnit.SECONDS))
                return full.copy(url = "https://test.invalid/guest")
            }
        }
        val agg = engine(provider)
        val pending = async(Dispatchers.Default) { agg.resolveStream(song, allowCrossSourceFallback = false) }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            agg.updateCookie("netease", "account")
        } finally {
            resume.countDown()
        }
        pending.await()
        assertEquals(full, agg.resolveStream(song, allowCrossSourceFallback = false)?.second)
    }

    @Test fun emptyQrSessionFailsAndPreviewStaysPreview() = runBlocking {
        val provider = object : Fake(MusicSource.NETEASE) {
            override fun resolveStream(song: Song, quality: AudioQuality) = preview
        }
        val agg = engine(provider)
        assertEquals(QRLoginStatus.FAILED, agg.checkQrLogin("netease", "test")?.status)
        agg.updateCookie("netease", "account")
        assertTrue(agg.resolveStream(song, allowCrossSourceFallback = false)!!.second.isPreview)
        val offline = song.copy(isLocal = true, localUri = "content://test/123", extra = mapOf("is_preview" to "true"))
        assertTrue(agg.resolveStream(offline)!!.second.isPreview)
    }

    @Test fun heartRecommendationsTryVipOnlyForTheCorrespondingAccount() = runBlocking {
        val seed = song.copy(id = "100", name = "起点", isVip = false)
        val recommended = recommendHeartTracks(
            seed, emptyList(), emptyList(),
            AppSettings(selectedSearchSources = setOf("netease", "kuwo")), emptyList(), 5,
            related = { _, _, _ -> listOf(song, song.copy(source = "kuwo", name = "其他")) },
            search = { _, _, _ -> emptyList() },
            accountSources = setOf(MusicSource.NETEASE),
        )
        assertEquals(listOf(song), recommended)
    }

    @Test fun qqAcceptsBothPlaybackFlagSpellingsAndKeepsDownloadFlagsSeparate() {
        val provider = QqProvider()
        fun flag(key: String) = provider.requiresMembership(JSONObject().put("pay", JSONObject().put(key, 1)))
        assertTrue(flag("pay_play"))
        assertTrue(flag("payplay"))
        assertFalse(flag("pay_down"))
    }

    @Test fun jamendoChecksDownloadPermissionAndUsesOnlyTheDownloadLink() {
        val provider = JamendoProvider()
        val item = JSONObject().put("audio", "https://test.invalid/stream")
            .put("audiodownload", "https://test.invalid/file")
        assertNull(provider.downloadFromTrack(item, "flac", v3 = true))
        item.put("audiodownload_allowed", false)
        assertNull(provider.downloadFromTrack(item, "flac", v3 = true))
        item.put("audiodownload_allowed", true)
        val grant = provider.downloadFromTrack(item, "flac", v3 = true)
        assertEquals("https://test.invalid/file", grant?.url)
        assertEquals("flac", grant?.ext)
        item.put("audiodownload", "")
        assertNull(provider.downloadFromTrack(item, "mp32", v3 = true))
        item.put("stream", JSONObject().put("mp32", "https://test.invalid/stream"))
        assertNull(provider.downloadFromTrack(item, "mp32", v3 = false))
        item.put("download", JSONObject().put("mp32", "https://test.invalid/file"))
        assertEquals("mp3", provider.downloadFromTrack(item, "flac", v3 = false)?.ext)
        item.put("audiodownload_allowed", false)
        assertNull(provider.downloadFromTrack(item, "mp32", v3 = false))
    }
}
