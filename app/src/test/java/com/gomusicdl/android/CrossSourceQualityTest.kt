package com.gomusicdl.android

import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.DownloadManager
import com.gomusicdl.android.engine.BilibiliProvider
import com.gomusicdl.android.engine.FivesingProvider
import com.gomusicdl.android.engine.JamendoProvider
import com.gomusicdl.android.engine.JooxProvider
import com.gomusicdl.android.engine.KugouProvider
import com.gomusicdl.android.engine.KuwoProvider
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.screens.formatDownloadQualityBadge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossSourceQualityTest {

    @Test
    fun kuwo_prefers2000kFlacForLosslessAndRejectsEncryptedMflac() {
        val kuwo = KuwoProvider()
        val bitrates = kuwo.candidateBitrates(AudioQuality.LOSSLESS)
        assertEquals("2000kflac", bitrates.first())
        assertTrue(bitrates.indexOf("320kmp3") < bitrates.indexOf("flac"))

        val encrypted = JSONObject("""{"url":"http://kw-er.kuwo.cn/a.mflac","format":"mflac","bitrate":20201}""")
        assertNull(kuwo.parseMobiStream("flac", encrypted))

        val cleanFlac = JSONObject("""{"url":"http://kw-er.kuwo.cn/a.flac","format":"flac","bitrate":2000}""")
        val parsed = kuwo.parseMobiStream("2000kflac", cleanFlac)
        assertNotNull(parsed)
        assertEquals("flac", parsed!!.ext)
        assertEquals(2000, parsed.bitrate)
        assertFalse(kuwo.isSevereDowngrade("2000kflac", parsed))

        val downgradedAac = JSONObject("""{"url":"http://kw-er.kuwo.cn/a.aac","format":"aac","bitrate":48}""")
        val parsedAac = kuwo.parseMobiStream("flac", downgradedAac)
        assertNotNull(parsedAac)
        assertTrue(kuwo.isSevereDowngrade("flac", parsedAac!!))
    }

    @Test
    fun kugou_detectsShortVipPreviewClips() {
        val kugou = KugouProvider()
        assertTrue(kugou.isLikelyPreview(reportedDurationSec = 60, expectedDurationSec = 269, isFreePart = false))
        assertTrue(kugou.isLikelyPreview(reportedDurationSec = 269, expectedDurationSec = 269, isFreePart = true))
        assertFalse(kugou.isLikelyPreview(reportedDurationSec = 265, expectedDurationSec = 269, isFreePart = false))
        assertFalse(kugou.isLikelyPreview(reportedDurationSec = 0, expectedDurationSec = 269, isFreePart = false))
    }

    @Test
    fun aggregator_upgradesLowBitrateMusicToLosslessButPreservesBilibiliVideos() {
        val migu128 = ResolvedStream(url = "https://freetyst.nf.migu.cn/a.mp3", ext = "mp3", bitrate = 128)
        val kuwoFlac = ResolvedStream(url = "http://kw-er.kuwo.cn/a.flac", ext = "flac", bitrate = 2000)
        val bili192 = ResolvedStream(url = "https://upos.bilivideo.com/a.m4a", ext = "m4a", bitrate = 192)
        val preview = ResolvedStream(url = "https://m7.music.126.net/a.mp3", ext = "mp3", bitrate = 320, isPreview = true)

        assertTrue(MusicAggregator.streamQualityScore(kuwoFlac) > MusicAggregator.streamQualityScore(migu128))
        assertEquals(-1, MusicAggregator.streamQualityScore(preview))

        assertTrue(MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.MIGU, migu128, AudioQuality.AUTO))
        assertTrue(MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.NETEASE, migu128, AudioQuality.LOSSLESS))
        assertFalse(MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.KUWO, kuwoFlac, AudioQuality.AUTO))
        assertFalse(MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.MIGU, migu128, AudioQuality.STANDARD))
        assertFalse(MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.BILIBILI, bili192, AudioQuality.AUTO))
        assertFalse(MusicAggregator.shouldSeekHigherQualityCrossSource(MusicSource.PODCAST, migu128, AudioQuality.AUTO))
    }

    @Test
    fun fallbackMatcher_rejectsLiveDjInstrumentalVariantsAndBuildsPrimaryArtistRetryQuery() {
        val target = Song(id = "1", name = "晴天", artist = "周杰伦", duration = 269, source = "netease")
        val dj = Song(id = "2", name = "晴天 (DJ版)", artist = "周杰伦", duration = 269, source = "kuwo")
        val live = Song(id = "3", name = "晴天 (Live)", artist = "周杰伦", duration = 270, source = "kuwo")
        val inst = Song(id = "4", name = "晴天 (伴奏)", artist = "周杰伦", duration = 269, source = "kuwo")
        val studio = Song(id = "5", name = "晴天", artist = "周杰伦", duration = 269, source = "kuwo")

        assertEquals(studio, MusicAggregator.selectFallbackCandidate(target, listOf(dj, live, inst, studio)))
        assertNull(MusicAggregator.selectFallbackCandidate(target, listOf(dj, inst)))
        assertNull(MusicAggregator.selectFallbackCandidate(target, listOf(dj, live, inst)))
        assertEquals(live, MusicAggregator.selectFallbackCandidate(target.copy(name = "晴天（现场版）"), listOf(studio, live)))

        val collab = Song(id = "6", name = "因为爱情 (电影主题曲)", artist = "陈奕迅 / 王菲", duration = 217, source = "netease")
        val queries = MusicAggregator.buildFallbackQueries(collab)
        assertEquals(listOf("因为爱情 (电影主题曲) 陈奕迅 / 王菲", "因为爱情 陈奕迅"), queries)
    }

    @Test
    fun bilibili_extractsPrimaryAndBackupCdnUrls() {
        val bili = BilibiliProvider()
        val obj = JSONObject(
            """{
              "baseUrl": "https://cdn1.bilivideo.com/audio.m4s",
              "backupUrl": [
                "https://cdn2.bilivideo.com/audio.m4s",
                "https://cdn1.bilivideo.com/audio.m4s",
                "https://cdn3.bilivideo.com/audio.m4s"
              ]
            }"""
        )
        assertEquals(
            listOf(
                "https://cdn1.bilivideo.com/audio.m4s",
                "https://cdn2.bilivideo.com/audio.m4s",
                "https://cdn3.bilivideo.com/audio.m4s",
            ),
            bili.extractCandidateUrls(obj),
        )
    }

    @Test
    fun downloadGuards_andQualityBadgeFormattingWorkAsExpected() {
        // Corrupt tiny payload
        assertTrue(DownloadManager.isSuspiciouslySmallFile(8_192L, "mp3", 200, isPreview = false))
        // 4-minute FLAC should not be 1MB
        assertTrue(DownloadManager.isSuspiciouslySmallFile(1_000_000L, "flac", 240, isPreview = false))
        // Real 4-minute FLAC (28MB) passes
        assertFalse(DownloadManager.isSuspiciouslySmallFile(28_000_000L, "flac", 240, isPreview = false))
        // Real 4-minute 128k MP3 (~3.8MB) passes
        assertFalse(DownloadManager.isSuspiciouslySmallFile(3_800_000L, "mp3", 240, isPreview = false))
        // Explicit allowed preview passes size check when >= 16KB
        assertFalse(DownloadManager.isSuspiciouslySmallFile(450_000L, "mp3", 240, isPreview = true))

        assertEquals("无损 FLAC · 2000k", formatDownloadQualityBadge("flac", 2000))
        assertEquals("高品 MP3 · 320k", formatDownloadQualityBadge("mp3", 320))
        assertEquals("M4A · 192k", formatDownloadQualityBadge("m4a", 192))
        assertEquals("MP3", formatDownloadQualityBadge("mp3", 0))

        val defaults = AppSettings()
        assertFalse(defaults.allowPreviewDownload)
        val enabledJson = AppRepository.settingsToJson(defaults.copy(allowPreviewDownload = true), includeSensitive = false)
        assertTrue(AppRepository.jsonToSettings(enabledJson, defaults).allowPreviewDownload)
    }

    @Test
    fun extraProviders_handleBackupUrlsFlacAndEmptyJooxSlots() {
        val fivesing = FivesingProvider()
        val fsData = JSONObject(
            """{
              "squrl": "https://cdn1.5sing.kugou.com/a.flac",
              "squrl_backup": "https://cdn2.5sing.kugou.com/a.flac",
              "hqurl": "https://cdn1.5sing.kugou.com/a.mp3"
            }"""
        )
        val fsStream = fivesing.buildFivesingStream(fsData, AudioQuality.AUTO)
        assertNotNull(fsStream)
        assertEquals("flac", fsStream!!.ext)
        assertEquals(900, fsStream.bitrate)
        assertTrue(fsStream.backupUrls.contains("https://cdn2.5sing.kugou.com/a.flac"))

        val jamendo = JamendoProvider()
        val jamItem = JSONObject(
            """{
              "download": {"flac": "https://dl.jamendo.com/track.flac", "mp32": "https://dl.jamendo.com/track.mp3"},
              "stream": {"mp32": "https://stream.jamendo.com/track.mp3"}
            }"""
        )
        val jamUrls = jamendo.extractJamendoAudioUrls(jamItem, AudioQuality.AUTO)
        assertEquals("https://dl.jamendo.com/track.flac", jamUrls.first())
        assertTrue(jamUrls.contains("https://stream.jamendo.com/track.mp3"))

        val joox = JooxProvider()
        val jooxTrack = JSONObject(
            """{
              "play_url_list": ["", "https://cdn.joox.com/192.mp3", "https://cdn.joox.com/128.mp3"]
            }"""
        )
        val jooxStream = joox.pickJooxStreamFromTrack(jooxTrack, AudioQuality.AUTO)
        assertNotNull(jooxStream)
        assertEquals("https://cdn.joox.com/192.mp3", jooxStream!!.url)
        assertEquals(192, jooxStream.bitrate)
        assertEquals(listOf("https://cdn.joox.com/128.mp3"), jooxStream.backupUrls)
        assertFalse(jooxStream.isPreview)

        val jooxTrialTrack = JSONObject(
            """{
              "is_preview": 1,
              "play_url_list": ["https://cdn.joox.com/preview_30s.mp3"]
            }"""
        )
        assertTrue(joox.pickJooxStreamFromTrack(jooxTrialTrack, AudioQuality.AUTO)!!.isPreview)
    }
}
