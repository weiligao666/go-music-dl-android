package com.gomusicdl.android

import com.gomusicdl.android.data.AesGcmCodec
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.LegacyLibraryMigrator
import com.gomusicdl.android.data.LibraryDatabase
import com.gomusicdl.android.engine.CircuitState
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.SavedPlaybackState
import com.gomusicdl.android.model.Song
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class CoreRefactoringTest {

    // ==================== 1. AES-256-GCM Credential Encryption & Tamper Detection ====================

    @Test
    fun aesGcmCodec_encryptsWithUniqueIvAndRejectsTamperedOrCrossKeyCiphertext() {
        val key = AesGcmCodec.generateJvmTestKey()
        val otherKey = AesGcmCodec.generateJvmTestKey()
        val aadNetease = "cookie_netease".toByteArray(Charsets.UTF_8)
        val aadQq = "cookie_qq".toByteArray(Charsets.UTF_8)
        val secretCookie = "MUSIC_U=9f8e7d6c5b4a; __csrf=abc123xyz; nick=测试用户🎵"

        val token1 = AesGcmCodec.encryptToToken(secretCookie, key, aadNetease)
        val token2 = AesGcmCodec.encryptToToken(secretCookie, key, aadNetease)

        assertTrue(AesGcmCodec.isEncryptedToken(token1))
        assertFalse(token1.contains("9f8e7d6c5b4a"))
        // Fresh cryptographic random IV ensures identical plaintexts never produce identical ciphertexts
        assertNotEquals(token1, token2)

        assertEquals(secretCookie, AesGcmCodec.decryptFromToken(token1, key, aadNetease))
        assertEquals(secretCookie, AesGcmCodec.decryptFromToken(token2, key, aadNetease))

        // Swapping AAD (binding token from cookie_netease onto cookie_qq) must fail GCM authentication
        assertNull(AesGcmCodec.decryptFromToken(token1, key, aadQq))
        // Decrypting with wrong key must fail
        assertNull(AesGcmCodec.decryptFromToken(token1, otherKey, aadNetease))

        // Flipping a single byte in the GCM payload must fail authentication
        val rawBytes = Base64.getDecoder().decode(token1.removePrefix(AesGcmCodec.TOKEN_PREFIX))
        rawBytes[rawBytes.lastIndex] = (rawBytes[rawBytes.lastIndex].toInt() xor 0x01).toByte()
        val tamperedToken = AesGcmCodec.TOKEN_PREFIX + Base64.getEncoder().encodeToString(rawBytes)
        assertNull(AesGcmCodec.decryptFromToken(tamperedToken, key, aadNetease))
    }

    // ==================== 2. Legacy JSON -> SQLite Snapshot Migration & Archiving ====================

    @Test
    fun legacyLibraryMigrator_readsAllCollectionsLosslesslyAndArchivesFiles() {
        val tempDir = Files.createTempDirectory("gomusic_legacy_mig").toFile()
        try {
            val favSong = Song(id = "101", name = "晴天", artist = "周杰伦", album = "叶惠美", source = "netease")
            val recSong = Song(id = "202", name = "夜曲", artist = "周杰伦", album = "十一月的萧邦", source = "qq")
            val colSong = Song(id = "303", name = "七里香", artist = "周杰伦", source = "kuwo", cover = "https://img/cover.jpg")

            File(tempDir, "favorites.json").writeText(JSONArray().put(AppRepository.songToJson(favSong)).toString())
            File(tempDir, "recent.json").writeText(JSONArray().put(AppRepository.songToJson(recSong)).toString())

            File(tempDir, "collections.json").writeText(
                JSONArray().put(
                    JSONObject()
                        .put("id", 888L)
                        .put("name", "我的精选")
                        .put("description", "测试迁移歌单")
                        .put("cover", "")
                        .put("trackCount", 0)
                        .put("createdAt", 1700000000L)
                ).toString()
            )
            File(tempDir, "col_888.json").writeText(JSONArray().put(AppRepository.songToJson(colSong)).toString())

            val boundPl = Playlist(id = "pl_99", name = "外部绑定歌单", source = "kugou", trackCount = 12)
            File(tempDir, "bound_playlists.json").writeText(
                JSONArray().put(AppRepository.playlistToJson(boundPl)).toString()
            )

            val stats = ListeningStats(localTotalSeconds = 3600L, todayDate = "2026-12-18", todayLocalSeconds = 600L)
            File(tempDir, "listening_stats.json").writeText(AppRepository.listeningStatsToJson(stats).toString())

            File(tempDir, "lyric_offsets.json").writeText(JSONObject().put(favSong.uniqueKey, -450L).toString())
            File(tempDir, "lyric_overrides.json").writeText(
                JSONObject().put(
                    favSong.uniqueKey,
                    JSONObject().put("targetSong", AppRepository.songToJson(recSong)).put("updatedAtMs", 12345L)
                ).toString()
            )

            // Active DOWNLOADING task in legacy JSON must restore as CANCELLED so user can retry cleanly
            val activeTask = DownloadTask(
                id = "dl_1",
                song = favSong,
                status = DownloadStatus.DOWNLOADING,
                bytesDownloaded = 1024L,
                totalBytes = 4096L,
            )
            File(tempDir, "downloads.json").writeText(
                JSONArray().put(LibraryDatabase.downloadTaskToJson(activeTask)).toString()
            )

            val pbState = SavedPlaybackState(
                queue = listOf(favSong, recSong),
                currentIndex = 0,
                positionMs = 12_000L,
                playMode = PlayMode.SHUFFLE,
                playbackSpeed = 1.25f,
            )
            File(tempDir, "playback_state.json").writeText(LibraryDatabase.playbackStateToJson(pbState).toString())
            File(tempDir, "playback_state.json.tmp").writeText("stale_tmp")

            assertTrue(LegacyLibraryMigrator.hasAnyLegacyJsonFiles(tempDir))

            val snapshot = LegacyLibraryMigrator.readLegacyDirectory(
                dataDir = tempDir,
                savedPlaybackSongKey = favSong.uniqueKey,
                savedPlaybackPositionMs = 48_500L,
            )
            assertFalse(snapshot.isEmpty)
            assertEquals(listOf("101"), snapshot.favorites.map { it.id })
            assertEquals(listOf("202"), snapshot.recentPlayed.map { it.id })
            assertEquals(1, snapshot.collections.size)
            assertEquals("我的精选", snapshot.collections[0].first.name)
            assertEquals(1, snapshot.collections[0].first.trackCount)
            assertEquals("https://img/cover.jpg", snapshot.collections[0].first.cover)
            assertEquals(listOf("303"), snapshot.collections[0].second.map { it.id })
            assertEquals(1, snapshot.boundPlaylists.size)
            assertEquals("true", snapshot.boundPlaylists[0].extra["bound"])
            assertEquals(3600L, snapshot.listeningStats?.localTotalSeconds)
            assertEquals(-450L, snapshot.lyricOffsets[favSong.uniqueKey])
            assertEquals("202", snapshot.lyricOverrides[favSong.uniqueKey]?.targetSong?.id)
            assertEquals(1, snapshot.downloadHistory.size)
            assertEquals(DownloadStatus.CANCELLED, snapshot.downloadHistory[0].status)
            assertEquals(48_500L, snapshot.playbackState?.positionMs)
            assertEquals(PlayMode.SHUFFLE, snapshot.playbackState?.playMode)
            assertEquals(1.25f, snapshot.playbackState?.playbackSpeed ?: 0f, 0.001f)

            val archivedCount = LegacyLibraryMigrator.archiveLegacyJsonFiles(tempDir)
            assertEquals(10, archivedCount)
            assertFalse(LegacyLibraryMigrator.hasAnyLegacyJsonFiles(tempDir))
            assertFalse(File(tempDir, "playback_state.json.tmp").exists())
            assertTrue(File(tempDir, "favorites.json.migrated.bak").exists())
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    // ==================== 3. Multi-Source Sliding-Window Circuit Breaker ====================

    @Test
    fun circuitBreaker_tripsOnThresholdEscalatesBackoffAndRecoversAfterProbe() {
        var nowMs = 1_000_000L
        val cb = SourceCircuitBreaker(
            failureThreshold = 3,
            failureWindowMs = 60_000L,
            baseCooldownMs = 30_000L,
            maxCooldownMs = 120_000L,
            slowLatencyThresholdMs = 3_000L,
            clockMs = { nowMs },
        )

        // 2 failures within window keep circuit CLOSED; after window expires, counter resets
        cb.recordFailure(MusicSource.JOOX, "HTTP 502")
        cb.recordFailure(MusicSource.JOOX, "HTTP 502")
        assertEquals(CircuitState.CLOSED, cb.snapshot(MusicSource.JOOX).state)

        nowMs += 65_000L // beyond 60s failure window
        cb.recordFailure(MusicSource.JOOX, "timeout")
        assertEquals(CircuitState.CLOSED, cb.snapshot(MusicSource.JOOX).state)
        assertEquals(1, cb.snapshot(MusicSource.JOOX).consecutiveFailures)

        // Reach 3 consecutive failures inside window -> trips to OPEN for 30s
        cb.recordFailure(MusicSource.JOOX, "timeout")
        cb.recordFailure(MusicSource.JOOX, "timeout")
        assertEquals(CircuitState.OPEN, cb.snapshot(MusicSource.JOOX).state)
        assertEquals(30_000L, cb.snapshot(MusicSource.JOOX).openRemainingMs)

        // Multi-source fan-out skips OPEN source immediately, while explicit single-source click is allowed
        assertFalse(cb.allowRequest(MusicSource.JOOX, isExplicitSingleSource = false))
        assertTrue(cb.allowRequest(MusicSource.JOOX, isExplicitSingleSource = true))

        // Advance past 30s cooldown -> transitions to HALF_OPEN for exactly 1 probe
        nowMs += 30_500L
        assertEquals(CircuitState.HALF_OPEN, cb.snapshot(MusicSource.JOOX).state)
        assertTrue(cb.allowRequest(MusicSource.JOOX, isExplicitSingleSource = false))
        // Second concurrent background request is held off while probe is active
        assertFalse(cb.allowRequest(MusicSource.JOOX, isExplicitSingleSource = false))

        // If user cancels the search mid-probe, probe slot is released without tripping failure
        cb.onRequestCancelled(MusicSource.JOOX)
        assertTrue(cb.allowRequest(MusicSource.JOOX, isExplicitSingleSource = false))

        // Half-open probe fails -> immediately re-opens with escalated 60s exponential cooldown
        cb.recordFailure(MusicSource.JOOX, "still 503")
        assertEquals(CircuitState.OPEN, cb.snapshot(MusicSource.JOOX).state)
        assertEquals(60_000L, cb.snapshot(MusicSource.JOOX).openRemainingMs)

        // Advance past 60s cooldown -> probe succeeds -> fully recovers to CLOSED
        nowMs += 61_000L
        assertTrue(cb.allowRequest(MusicSource.JOOX, isExplicitSingleSource = false))
        cb.recordSuccess(MusicSource.JOOX, latencyMs = 420L)
        val healed = cb.snapshot(MusicSource.JOOX)
        assertEquals(CircuitState.CLOSED, healed.state)
        assertEquals(0, healed.consecutiveFailures)
        assertEquals(420L, healed.emaLatencyMs)
    }

    @Test
    fun circuitBreaker_rankSourcesPrioritizesFastHealthyOverSlowAndTripped() {
        var nowMs = 500_000L
        val cb = SourceCircuitBreaker(
            failureThreshold = 2,
            slowLatencyThresholdMs = 3_000L,
            clockMs = { nowMs },
        )

        // KUWO is OPEN (tripped)
        cb.recordFailure(MusicSource.KUWO, "timeout")
        cb.recordFailure(MusicSource.KUWO, "timeout")
        // MIGU is CLOSED but severely degraded (4200ms latency)
        cb.recordSuccess(MusicSource.MIGU, latencyMs = 4_200L)
        // NETEASE and QQ are fast and healthy
        cb.recordSuccess(MusicSource.NETEASE, latencyMs = 280L)
        cb.recordSuccess(MusicSource.QQ, latencyMs = 350L)

        val ranked = cb.rankSources(
            listOf(MusicSource.KUWO, MusicSource.MIGU, MusicSource.NETEASE, MusicSource.QQ)
        )
        assertEquals(
            listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.MIGU, MusicSource.KUWO),
            ranked,
        )
    }
}
