package com.gomusicdl.android

import com.gomusicdl.android.data.AppBackupPayload
import com.gomusicdl.android.data.BackupManager
import com.gomusicdl.android.data.mergePlaybackHistory
import com.gomusicdl.android.data.withPlayedAt
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.RecentPlayTracker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryExchangeTest {
    private fun song(id: String) = Song(id, id, "artist", source = "qq")

    @Test
    fun historyRequiresActualPlaybackAndDeduplicatesResumesAndSourceChanges() {
        val tracker = RecentPlayTracker()
        assertFalse(tracker.started("a", "a", false))
        assertFalse(tracker.started("a", "b", true))
        assertTrue(tracker.started("a", "a", true))
        assertFalse(tracker.started("a", "a", false))
        assertFalse(tracker.started("a", "a", true))
        assertTrue(tracker.started("b", "b", true)) // Gapless transition.
        tracker.newSelection()
        assertTrue(tracker.started("b", "b", true))
    }

    @Test
    fun libraryExportContainsOnlyMusicLibraryEvenWhenSensitiveFlagIsSet() {
        val history = listOf(song("A").withPlayedAt(100))
        val payload = AppBackupPayload(
            libraryOnly = true, favorites = listOf(song("A")), recentPlayed = history,
            cookies = mapOf("qq" to "dummy"), settings = AppSettings(),
            searchHistory = listOf("private"), listeningStats = ListeningStats(localTotalSeconds = 123),
        )
        val raw = BackupManager.encodeBackupJson(payload, includeSensitive = true)
        val obj = JSONObject(raw)
        listOf("settings", "cookies", "listeningStats", "searchHistory", "lyricOffsets", "lyricOverrides")
            .forEach { assertFalse(obj.has(it)) }
        val restored = BackupManager.decodeBackupJson(raw).getOrThrow()
        assertTrue(restored.libraryOnly)
        assertFalse(restored.canOverwrite)
        assertEquals(history, restored.recentPlayed)
        assertEquals(payload.favorites, restored.favorites)
        assertTrue(BackupManager.decodeBackupJson("""{"recentPlayed":[]}""").getOrThrow().libraryOnly)
        assertFalse(BackupManager.decodeBackupJson("""{"favorites":[],"settings":{}}""").getOrThrow().canOverwrite)
        val full = BackupManager.encodeBackupJson(AppBackupPayload(settings = AppSettings()))
        assertTrue(BackupManager.decodeBackupJson(full).getOrThrow().canOverwrite)
        assertFalse(BackupManager.decodeBackupJson("""{"favorites":"wrong"}""").isSuccess)
    }

    @Test
    fun fullLocalListStillReceivesNewerHistoryAndRetainsLocalMetadata() {
        val local = (100 downTo 1).map { song(it.toString()).withPlayedAt(it.toLong()) }
        val remote = listOf(song("remote").withPlayedAt(150), song("50").copy(name = "B").withPlayedAt(130))
        val merged = mergePlaybackHistory(local, remote, 200)
        assertEquals(100, merged.size)
        assertEquals(listOf("remote", "50", "100"), merged.take(3).map { it.name })
        assertEquals(merged, mergePlaybackHistory(merged, remote, 200))
        assertEquals(merged.size, merged.map { it.uniqueKey }.toSet().size)
    }

    @Test
    fun legacyHistoryKeepsBothDeviceOrdersWithoutFabricatingDates() {
        val a = (1..100).map { song("a$it") }
        val b = (1..100).map { song("b$it") }
        val merged = mergePlaybackHistory(a, b)
        assertEquals(listOf("a1", "b1", "a2", "b2"), merged.take(4).map { it.id })
        assertEquals("b50", merged.last().id)
        assertEquals(merged, mergePlaybackHistory(merged, b))
        assertEquals(a, BackupManager.mergeSongLists(a, emptyList()))
        assertEquals(200, BackupManager.mergeSongLists(a, b + a).size)
    }

    @Test
    fun conflictingPlatformAccountsKeepOneCoherentSnapshot() {
        val id = MusicSource.QQ.id
        val a = PlatformListenStat(sourceId = id, accountName = "same", syncedSeconds = 10, manualSeconds = 11)
        val b = a.copy(syncedSeconds = 300, manualSeconds = 500, listenSongsCount = 100)
        val local = ListeningStats(platforms = mapOf(id to a))
        val incoming = ListeningStats(platforms = mapOf(id to b))
        fun choose(restore: Boolean, overwrite: Boolean, saved: Map<String, String>) =
            BackupManager.platformsForRestore(local, incoming, mapOf(id to "a"), saved, restore, overwrite)[id]
        assertEquals(a, choose(false, false, mapOf(id to "b")))
        assertEquals(a, choose(true, false, mapOf(id to "b")))
        assertEquals(a, choose(false, true, emptyMap()))
        assertEquals(b, choose(true, true, mapOf(id to "b")))
    }
}
