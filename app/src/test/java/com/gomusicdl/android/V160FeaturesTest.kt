package com.gomusicdl.android

import androidx.media3.common.Player
import com.gomusicdl.android.data.AppBackupPayload
import com.gomusicdl.android.data.AudioMetadataTagger
import com.gomusicdl.android.data.AudioTagMetadata
import com.gomusicdl.android.data.BackupManager
import com.gomusicdl.android.data.CollectionBackup
import com.gomusicdl.android.data.OfflinePlaybackMatcher
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.EqPreset
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricOverride
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.WebDavConfig
import com.gomusicdl.android.player.AudioEffectsController
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.player.NetworkQualityPolicy
import com.gomusicdl.android.player.NetworkTransport
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.player.computePlaybackEnvelopeVolume
import com.gomusicdl.android.player.effectiveRepeatMode
import com.gomusicdl.android.player.shouldKeepForegroundOnTrackEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class V160FeaturesTest {

    // ==================== Pillar 1: Playlist Search & Smart Deduplication ====================

    @Test
    fun playlistFilterMatchesMultiTokenTitleArtistAlbumAndSource() {
        val songs = listOf(
            Song(id = "1", name = "晴天", artist = "周杰伦", album = "叶惠美", source = "netease"),
            Song(id = "2", name = "夜曲", artist = "周杰伦", album = "十一月的萧邦", source = "qq"),
            Song(id = "3", name = "Lemon", artist = "米津玄师", album = "STRAY SHEEP", source = "kugou"),
        )
        assertEquals(3, PlaylistSorter.filterSongs(songs, "   ").size)
        assertEquals(listOf("1"), PlaylistSorter.filterSongs(songs, "周杰伦 晴天").map { it.id })
        assertEquals(listOf("2"), PlaylistSorter.filterSongs(songs, "萧邦 QQ").map { it.id })
        assertEquals(listOf("3"), PlaylistSorter.filterSongs(songs, "lemon 酷狗").map { it.id })
        assertTrue(PlaylistSorter.filterSongs(songs, "不存在的歌").isEmpty())
    }

    @Test
    fun playlistDeduplicationKeepsHigherQualityAcrossPlatforms() {
        val mp3 = Song(id = "a", name = "七里香", artist = "周杰伦", source = "netease", ext = "mp3", bitrate = 128)
        val flac = Song(id = "b", name = "七里香 (Live版)", artist = "周杰伦", source = "kuwo", ext = "flac", bitrate = 960)
        val dupKey = Song(id = "a", name = "七里香", artist = "周杰伦", source = "netease", ext = "mp3", bitrate = 320)
        val other = Song(id = "c", name = "稻香", artist = "周杰伦", source = "qq", ext = "mp3", bitrate = 320)

        val deduped = PlaylistSorter.deduplicateSongs(listOf(mp3, flac, dupKey, other))
        assertEquals(2, deduped.size)
        assertEquals("b", deduped[0].id) // Kept lossless FLAC over 128k/320k MP3
        assertEquals("c", deduped[1].id)
    }

    // ==================== Pillar 2: Offline Match & Network Quality Policy ====================

    @Test
    fun networkQualityPolicySeparatesWifiAndCellularAndRespectsOverride() {
        val settings = AppSettings(
            defaultQuality = AudioQuality.LOSSLESS,
            separateNetworkQuality = true,
            wifiPlayQuality = AudioQuality.MASTER,
            cellularPlayQuality = AudioQuality.STANDARD,
            wifiOnlyDownload = true,
        )
        assertEquals(
            AudioQuality.MASTER,
            NetworkQualityPolicy.effectivePlaybackQuality(settings, NetworkTransport.WIFI),
        )
        assertEquals(
            AudioQuality.STANDARD,
            NetworkQualityPolicy.effectivePlaybackQuality(settings, NetworkTransport.CELLULAR),
        )
        // Explicit user override takes precedence over cellular policy
        assertEquals(
            AudioQuality.HIRES,
            NetworkQualityPolicy.effectivePlaybackQuality(settings, NetworkTransport.CELLULAR, AudioQuality.HIRES),
        )
        assertTrue(NetworkQualityPolicy.shouldBlockDownloadForNetwork(settings, NetworkTransport.CELLULAR))
        assertFalse(NetworkQualityPolicy.shouldBlockDownloadForNetwork(settings, NetworkTransport.WIFI))
    }

    @Test
    fun audioQualityInferenceMatchesStreamFormatAndBitrate() {
        assertEquals(AudioQuality.MASTER, AudioQuality.inferFromStream("flac", 2600))
        assertEquals(AudioQuality.HIRES, AudioQuality.inferFromStream("flac", 1500))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.inferFromStream("flac", 920))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.inferFromStream("flac", 0))
        assertEquals(AudioQuality.HIGH, AudioQuality.inferFromStream("mp3", 320))
        assertEquals(AudioQuality.HIGHER, AudioQuality.inferFromStream("mp3", 192))
        assertEquals(AudioQuality.STANDARD, AudioQuality.inferFromStream("mp3", 128))
        assertEquals(AudioQuality.LOW, AudioQuality.inferFromStream("mp3", 64))
        assertEquals(AudioQuality.PREVIEW, AudioQuality.inferFromStream("mp3", 128, isPreview = true))
    }

    @Test
    fun offlineMatcherMatchesExactAndCrossPlatformPlayableDownloadsOnly() {
        val failedTask = DownloadTask(
            id = "t1",
            song = Song(id = "100", name = "告白气球", artist = "周杰伦", source = "netease"),
            status = DownloadStatus.FAILED,
            savedUri = "content://media/external/audio/1",
        )
        val doneTask = DownloadTask(
            id = "t2",
            song = Song(id = "200", name = "告白气球", artist = "周杰伦", source = "kuwo"),
            status = DownloadStatus.COMPLETED,
            savedUri = "content://media/external/audio/2",
            ext = "flac",
        )
        val neteaseSong = Song(id = "100", name = "告白气球", artist = "周杰伦", source = "netease")

        assertNull(OfflinePlaybackMatcher.findPlayableTaskMatch(neteaseSong, listOf(failedTask), exactOnly = false))
        assertNull(OfflinePlaybackMatcher.findPlayableTaskMatch(neteaseSong, listOf(failedTask, doneTask), exactOnly = true))
        val crossMatch = OfflinePlaybackMatcher.findPlayableTaskMatch(neteaseSong, listOf(failedTask, doneTask), exactOnly = false)
        assertNotNull(crossMatch)
        assertEquals("t2", crossMatch?.id)
    }

    // ==================== Pillar 3: Backup JSON, Merge & M3U8 Round-Trip ====================

    @Test
    fun backupJsonRoundTripExcludesSensitiveByDefaultAndRestoresAllSections() {
        val song1 = Song(id = "s1", name = "夜航星", artist = "不才", source = "netease", duration = 245)
        val song2 = Song(id = "s2", name = "红莲华", artist = "LiSA", source = "qq", duration = 237)
        val col = CollectionBackup(
            meta = LocalCollection(id = 1001L, name = "通勤歌单", trackCount = 1),
            songs = listOf(song2),
        )
        val stats = ListeningStats(
            localTotalSeconds = 7200L,
            todayDate = "2026-12-05",
            todayLocalSeconds = 1800L,
            platforms = ListeningStats.defaultPlatforms() + (
                "netease" to PlatformListenStat(
                    sourceId = "netease",
                    syncedSeconds = 36000L,
                    status = PlatformListenSyncStatus.SYNCED,
                )
            ),
        )
        val payload = AppBackupPayload(
            appVersion = "1.6.0",
            exportedAtMs = 1_760_000_000_000L,
            favorites = listOf(song1),
            recentPlayed = listOf(song1, song2),
            collections = listOf(col),
            boundPlaylists = listOf(Playlist(id = "p1", name = "绑定歌单", source = "kugou")),
            listeningStats = stats,
            searchHistory = listOf("周杰伦", "LiSA"),
            lyricOffsets = mapOf(song1.uniqueKey to 500L),
            lyricOverrides = mapOf(song2.uniqueKey to LyricOverride(song1, 1_760_000_000_000L)),
            settings = AppSettings(
                eqEnabled = true,
                eqPreset = EqPreset.VOCAL,
                volumeLevelingEnabled = true,
                separateNetworkQuality = true,
                cellularPlayQuality = AudioQuality.LOW,
                audioCacheMaxMb = 1024,
                lyricSecondaryMode = LyricSecondaryMode.BOTH,
                webDav = WebDavConfig(enabled = true, url = "https://dav.test/dav", username = "u", password = "secret"),
            ),
            cookies = mapOf("netease" to "MUSIC_U=secret_token"),
        )

        // Default export omits sensitive cookies and WebDAV password
        val safeJson = BackupManager.encodeBackupJson(payload, includeSensitive = false)
        assertFalse(safeJson.contains("secret_token"))
        assertFalse(safeJson.contains("\"password\": \"secret\""))

        val decodedSafe = BackupManager.decodeBackupJson(safeJson).getOrThrow()
        assertEquals(1, decodedSafe.favorites.size)
        assertEquals(1, decodedSafe.collections.size)
        assertEquals(1, decodedSafe.boundPlaylists.size)
        assertEquals(500L, decodedSafe.lyricOffsets[song1.uniqueKey])
        assertEquals(song1.uniqueKey, decodedSafe.lyricOverrides[song2.uniqueKey]?.targetSong?.uniqueKey)
        assertEquals(43200L, decodedSafe.listeningStats.grandTotalSeconds)
        assertEquals(EqPreset.VOCAL, decodedSafe.settings?.eqPreset)
        assertEquals(1024, decodedSafe.settings?.audioCacheMaxMb)
        assertEquals(LyricSecondaryMode.BOTH, decodedSafe.settings?.lyricSecondaryMode)
        assertTrue(decodedSafe.cookies.isEmpty())

        // Sensitive export retains cookies and WebDAV password
        val fullJson = BackupManager.encodeBackupJson(payload, includeSensitive = true)
        val decodedFull = BackupManager.decodeBackupJson(fullJson).getOrThrow()
        assertEquals("MUSIC_U=secret_token", decodedFull.cookies["netease"])
        assertEquals("secret", decodedFull.settings?.webDav?.password)
    }

    @Test
    fun backupMergeCombinesCollectionsAndTakesMaxListeningStats() {
        val s1 = Song(id = "1", name = "A", artist = "X", source = "netease")
        val s2 = Song(id = "2", name = "B", artist = "Y", source = "qq")
        val localCols = listOf(CollectionBackup(LocalCollection(1L, "开车"), listOf(s1)))
        val incomingCols = listOf(
            CollectionBackup(LocalCollection(2L, "开车"), listOf(s1, s2)),
            CollectionBackup(LocalCollection(3L, "助眠"), listOf(s2)),
        )
        val mergedCols = BackupManager.mergeCollections(localCols, incomingCols)
        assertEquals(2, mergedCols.size)
        assertEquals(2, mergedCols[0].songs.size) // Deduplicated union in "开车"
        assertEquals("助眠", mergedCols[1].meta.name)

        val stLocal = ListeningStats(localTotalSeconds = 5000L)
        val stIncoming = ListeningStats(localTotalSeconds = 9000L)
        assertEquals(9000L, BackupManager.mergeListeningStats(stLocal, stIncoming).localTotalSeconds)
    }

    @Test
    fun m3u8ExportAndImportHandlesBothGoMusicAndGenericPlaylists() {
        val songs = listOf(
            Song(id = "186016", name = "晴天", artist = "周杰伦", album = "叶惠美", duration = 269, source = "netease"),
        )
        val exported = BackupManager.exportPlaylistToM3u8("我的最爱", songs)
        assertTrue(exported.startsWith("#EXTM3U"))
        val (name, parsed) = BackupManager.parseM3u8(exported)
        assertEquals("我的最爱", name)
        assertEquals(1, parsed.size)
        assertEquals("186016", parsed[0].id)
        assertEquals("netease", parsed[0].source)

        val genericM3u = """
            #EXTM3U
            #PLAYLIST:外部歌单
            #EXTINF:210,陈奕迅 - 十年
            /Music/陈奕迅 - 十年.flac
        """.trimIndent()
        val (gName, gSongs) = BackupManager.parseM3u8(genericM3u)
        assertEquals("外部歌单", gName)
        assertEquals(1, gSongs.size)
        assertEquals("十年", gSongs[0].name)
        assertEquals("陈奕迅", gSongs[0].artist)
        assertEquals(210, gSongs[0].duration)
    }

    // ==================== Pillar 4: Embedded Lyrics, Romaji Merge & Offset ====================

    @Test
    fun embeddedLyricsRoundTripWorksForMp3FlacAndM4a() {
        val expectedLrc = "[00:01.00]夢ならばどれほどよかったでしょう\n[00:05.50]如果这是一场梦该有多好"

        // 1. MP3 (ID3v2.3 USLT)
        val mp3In = File.createTempFile("lyr_in_", ".mp3")
        val mp3Out = File.createTempFile("lyr_out_", ".mp3")
        try {
            mp3In.writeBytes(ByteArray(128) { i -> if (i == 0) 0xFF.toByte() else if (i == 1) 0xFB.toByte() else 0 })
            assertTrue(
                AudioMetadataTagger.embedMetadata(
                    mp3In, mp3Out, "mp3",
                    AudioTagMetadata(title = "Lemon", artist = "米津玄师", lyrics = expectedLrc),
                )
            )
            assertEquals(expectedLrc, AudioMetadataTagger.extractEmbeddedLyrics(mp3Out, "mp3"))
        } finally {
            mp3In.delete(); mp3Out.delete()
        }

        // 2. FLAC (VORBIS_COMMENT)
        val flacIn = File.createTempFile("lyr_in_", ".flac")
        val flacOut = File.createTempFile("lyr_out_", ".flac")
        try {
            val flacBytes = ByteArrayOutputStream().apply {
                write("fLaC".toByteArray(Charsets.US_ASCII))
                write(byteArrayOf(0x80.toByte(), 0, 0, 34))
                write(ByteArray(34) { 1 })
                write(ByteArray(64) { 2 })
            }.toByteArray()
            flacIn.writeBytes(flacBytes)
            assertTrue(
                AudioMetadataTagger.embedMetadata(
                    flacIn, flacOut, "flac",
                    AudioTagMetadata(title = "Lemon", artist = "米津玄师", lyrics = expectedLrc),
                )
            )
            assertEquals(expectedLrc, AudioMetadataTagger.extractEmbeddedLyrics(flacOut, "flac"))
        } finally {
            flacIn.delete(); flacOut.delete()
        }

        // 3. M4A (iTunes ©lyr)
        val m4aIn = File.createTempFile("lyr_in_", ".m4a")
        val m4aOut = File.createTempFile("lyr_out_", ".m4a")
        try {
            fun box(type: String, payload: ByteArray): ByteArray =
                ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
                    .putInt(8 + payload.size).put(type.toByteArray(Charsets.US_ASCII)).put(payload).array()

            val ftyp = box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A mp42".toByteArray(Charsets.ISO_8859_1))
            val mdat = box("mdat", ByteArray(32) { 5 })
            val stco = box("stco", ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN).putInt(0).putInt(1).putInt(120).array())
            val moov = box("moov", box("trak", box("mdia", box("minf", box("stbl", stco)))))
            m4aIn.writeBytes(ftyp + moov + mdat)
            assertTrue(
                AudioMetadataTagger.embedMetadata(
                    m4aIn, m4aOut, "m4a",
                    AudioTagMetadata(title = "Lemon", artist = "米津玄师", lyrics = expectedLrc),
                )
            )
            assertEquals(expectedLrc, AudioMetadataTagger.extractEmbeddedLyrics(m4aOut, "m4a"))
        } finally {
            m4aIn.delete(); m4aOut.delete()
        }
    }

    @Test
    fun lyricParserMergesRomajiWithToleranceAndCyclesSecondaryModes() {
        val orig = listOf(LyricLine(startMs = 1050L, endMs = 4000L, text = "夢ならば"))
        val trans = listOf(LyricLine(startMs = 1000L, endMs = 4000L, text = "如果这是一场梦"))
        val roma = listOf(LyricLine(startMs = 1120L, endMs = 4000L, text = "yume naraba"))
        val merged = LyricParser.mergeTracks(orig, trans, roma)
        assertEquals(1, merged.lines.size)
        assertEquals("如果这是一场梦", merged.lines[0].translation)
        assertEquals("yume naraba", merged.lines[0].romaji)

        // Offset computation
        val uiState = PlaybackUiState(positionMs = 10_000L, lyricOffsetMs = 500L)
        assertEquals(10_500L, uiState.effectiveLyricPositionMs)
        val clamped = PlaybackUiState(positionMs = 200L, lyricOffsetMs = -500L)
        assertEquals(0L, clamped.effectiveLyricPositionMs)

        // Secondary mode cycling
        assertEquals(LyricSecondaryMode.TRANSLATION, LyricSecondaryMode.OFF.next(hasTranslation = true, hasRomaji = true))
        assertEquals(LyricSecondaryMode.ROMAJI, LyricSecondaryMode.TRANSLATION.next(hasTranslation = true, hasRomaji = true))
        assertEquals(LyricSecondaryMode.BOTH, LyricSecondaryMode.ROMAJI.next(hasTranslation = true, hasRomaji = true))
        assertEquals(LyricSecondaryMode.OFF, LyricSecondaryMode.BOTH.next(hasTranslation = true, hasRomaji = true))
        assertEquals(LyricSecondaryMode.ROMAJI, LyricSecondaryMode.OFF.next(hasTranslation = false, hasRomaji = true))
    }

    @Test
    fun desktopLyricsTwoLineStaysActiveAcrossAllSecondaryModesAndDisablesCleanly() {
        val jpLine = LyricLine(0L, 4000L, "夢ならば", translation = "如果这是一场梦", romaji = "yume naraba")
        val cnLine = LyricLine(0L, 4000L, "故事的小黄花")

        // Single-line mode always suppresses second line
        assertEquals("", DesktopLyricsService.resolveDesktopSecondaryLine(false, LyricSecondaryMode.TRANSLATION, jpLine, "下一句"))
        assertEquals("", DesktopLyricsService.resolveDesktopSecondaryLine(false, LyricSecondaryMode.OFF, cnLine, "从出生那年就飘着"))

        // Two-line mode with OFF ("仅下一句") still shows next line preview!
        assertEquals("下一句", DesktopLyricsService.resolveDesktopSecondaryLine(true, LyricSecondaryMode.OFF, jpLine, "下一句"))
        assertEquals("从出生那年就飘着", DesktopLyricsService.resolveDesktopSecondaryLine(true, LyricSecondaryMode.OFF, cnLine, "从出生那年就飘着"))

        // Two-line mode with translation/romaji/both shows preferred track and falls back to next line
        assertEquals("如果这是一场梦", DesktopLyricsService.resolveDesktopSecondaryLine(true, LyricSecondaryMode.TRANSLATION, jpLine, "下一句"))
        assertEquals("yume naraba", DesktopLyricsService.resolveDesktopSecondaryLine(true, LyricSecondaryMode.ROMAJI, jpLine, "下一句"))
        assertEquals("yume naraba · 如果这是一场梦", DesktopLyricsService.resolveDesktopSecondaryLine(true, LyricSecondaryMode.BOTH, jpLine, "下一句"))
        assertEquals("从出生那年就飘着", DesktopLyricsService.resolveDesktopSecondaryLine(true, LyricSecondaryMode.TRANSLATION, cnLine, "从出生那年就飘着"))
    }

    // ==================== Pillar 5: EQ Mapping, Sleep After Track & Volume Envelope ====================

    @Test
    fun eqBandMappingInterpolatesAndClampsAcrossHardwareBandCounts() {
        val five = listOf(600, 300, 0, -300, -600)
        assertEquals(
            listOf<Short>(600, 300, 0, -300, -600),
            AudioEffectsController.mapFiveBandLevelsToDeviceBands(five, 5, -1200, 1200),
        )
        // Clamping to narrower device range [-500, 500]
        assertEquals(
            listOf<Short>(500, 300, 0, -300, -500),
            AudioEffectsController.mapFiveBandLevelsToDeviceBands(five, 5, -500, 500),
        )
        // Interpolation to 9 bands (midpoint between 600 and 300 is 450)
        val nine = AudioEffectsController.mapFiveBandLevelsToDeviceBands(five, 9, -1200, 1200)
        assertEquals(9, nine.size)
        assertEquals(600.toShort(), nine[0])
        assertEquals(450.toShort(), nine[1])
        assertEquals(0.toShort(), nine[4])
        assertEquals((-600).toShort(), nine[8])
    }

    @Test
    fun sleepAfterCurrentTrackDisablesLoopAndAutoAdvanceAndVolumeEnvelopeFadesSmoothly() {
        assertEquals(Player.REPEAT_MODE_OFF, effectiveRepeatMode(PlayMode.SINGLE, 5, sleepAfterCurrentTrack = true))
        assertFalse(shouldKeepForegroundOnTrackEnd(PlayMode.ORDER, 5, 0, heartCanAdvance = false, sleepAfterCurrentTrack = true))

        // Sleep timer final 10s fade-out (5s left -> 0.5 volume)
        assertEquals(
            0.5f,
            computePlaybackEnvelopeVolume(
                positionMs = 60_000L,
                durationMs = 180_000L,
                crossfadeSec = 0,
                sleepTimerRemainingMs = 5_000L,
                isRepeatingSameTrack = false,
            ),
            0.02f,
        )
        // Crossfade 4s track-tail fade (2s left -> 0.5 volume)
        assertEquals(
            0.5f,
            computePlaybackEnvelopeVolume(
                positionMs = 178_000L,
                durationMs = 180_000L,
                crossfadeSec = 4,
                sleepTimerRemainingMs = 0L,
                isRepeatingSameTrack = false,
            ),
            0.02f,
        )
        // Single-track repeat does not fade out on crossfade
        assertEquals(
            1.0f,
            computePlaybackEnvelopeVolume(
                positionMs = 178_000L,
                durationMs = 180_000L,
                crossfadeSec = 4,
                sleepTimerRemainingMs = 0L,
                isRepeatingSameTrack = true,
            ),
            0.01f,
        )
    }
}
