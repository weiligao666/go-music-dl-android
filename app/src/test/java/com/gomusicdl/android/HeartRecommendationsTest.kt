package com.gomusicdl.android

import com.gomusicdl.android.engine.heartTrackKey
import com.gomusicdl.android.engine.recommendHeartTracks
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRecommendationsTest {
    private fun song(
        id: String, name: String = id, artist: String = "A", source: String = "netease",
        album: String = "", albumId: String = "", duration: Int = 200, isVip: Boolean = false,
    ) = Song(id = id, name = name, artist = artist, album = album, albumId = albumId,
        duration = duration, source = source, isVip = isVip)

    private val settings = AppSettings(selectedSearchSources = setOf("netease", "kuwo"))

    @Test fun trackKeyMatchesAcrossSourcesAndNormalizesCredits() {
        val a = song("1", name = "Ｈｅｌｌｏ World", artist = "B / A", source = "netease")
        val b = song("x9", name = "hello world", artist = "A、B", source = "kuwo")
        assertEquals(heartTrackKey(a), heartTrackKey(b))
        // Missing credits must not collapse by title alone.
        val c = song("2", name = "Hello World", artist = "未知歌手")
        val d = song("3", name = "Hello World", artist = "")
        assertNotEquals(heartTrackKey(c), heartTrackKey(d))
        assertEquals("source:netease::2", heartTrackKey(c))
    }

    @Test fun nativeRelatedRanksFirstAndFiltersBlockedVipAndDuplicates() = runBlocking {
        val seed = song("100", name = "Seed", artist = "A")
        val recent = song("r1", name = "Recent", artist = "C")
        val native = listOf(
            song("n1", name = "N1", artist = "Z"),
            song("n2", name = "Seed", artist = "A", source = "kuwo"), // same track as seed
            song("n3", name = "Recent", artist = "C"),                 // recently played
            song("n4", name = "Vip", artist = "Y", isVip = true),
            song("n5", name = "N1", artist = "Z", source = "kuwo"),    // cross-source duplicate
        )
        var searched = false
        val result = recommendHeartTracks(seed, emptyList(), listOf(recent), settings, emptyList(), 3,
            related = { source, id, _ -> assertEquals(MusicSource.NETEASE, source); assertEquals("100", id); native },
            search = { _, _, _ -> searched = true; listOf(song("s1", name = "S1", artist = "A", source = "kuwo")) })
        assertTrue(searched)
        assertEquals(listOf("n1", "s1"), result.map { it.id })
    }

    @Test fun fallbackSearchUsesOnlySeedArtistAndRespectsSelectedSources() = runBlocking {
        val seed = song("k1", name = "Seed", artist = "Artist One/Two", source = "kuwo")
        val queries = mutableListOf<Pair<MusicSource, String>>()
        val result = recommendHeartTracks(seed, emptyList(), emptyList(), settings, emptyList(), 5,
            related = { _, _, _ -> error("kuwo seed has no native related API") },
            search = { source, query, _ ->
                queries += source to query
                listOf(
                    song("${source.id}-1", name = "Match", artist = "Artist One", source = source.id),
                    song("${source.id}-2", name = "Stranger", artist = "Nobody", source = source.id),
                )
            })
        assertEquals("kuwo", queries.first().first.id)
        assertTrue(queries.all { it.second == "Artist One" })
        assertTrue(queries.all { it.first.id in settings.selectedSearchSources })
        // Cross-source duplicate of "Match" collapses; unrelated artists are dropped.
        assertEquals(listOf("kuwo-1"), result.map { it.id })
    }

    @Test fun failingProvidersDegradeToEmptyAndPathCreditsAreNeverSearched() = runBlocking {
        val seed = song("9", name = "Local", artist = "C:\\Music\\file.mp3", source = "kuwo")
        var searched = false
        val result = recommendHeartTracks(seed, emptyList(), emptyList(), settings, emptyList(), 5,
            related = { _, _, _ -> throw IllegalStateException("boom") },
            search = { _, _, _ -> searched = true; emptyList() })
        assertTrue(result.isEmpty())
        assertTrue(!searched)

        val ok = song("10", name = "Seed", artist = "A")
        val empty = recommendHeartTracks(ok, emptyList(), emptyList(), settings, emptyList(), 5,
            related = { _, _, _ -> throw RuntimeException("network") },
            search = { _, _, _ -> throw RuntimeException("network") })
        assertTrue(empty.isEmpty())
    }

    @Test fun diversityAndFavoritesShapeOrderDeterministically() = runBlocking {
        val seed = song("1", name = "Seed", artist = "A")
        val fav = song("f", name = "Fav", artist = "F")
        val native = listOf(
            song("a1", name = "A1", artist = "A"),
            song("a2", name = "A2", artist = "A"),
            song("b1", name = "B1", artist = "B"),
            song("f1", name = "F1", artist = "F"),
        )
        val run = suspend {
            recommendHeartTracks(seed, listOf(fav), emptyList(), settings, emptyList(), 4,
                related = { _, _, _ -> native }, search = { _, _, _ -> emptyList() }).map { it.id }
        }
        val first = run()
        assertEquals(first, run())
        assertEquals(4, first.size)
        // Same-artist tracks are not placed back to back when alternatives exist.
        assertNotEquals(listOf("a1", "a2"), first.take(2))
        assertTrue(first.indexOf("f1") < first.indexOf("b1"))
    }

    @Test fun zeroLimitOrNoEligibleSourcesReturnsEmptyWithoutRequests() = runBlocking {
        val seed = song("1")
        val none = AppSettings(selectedSearchSources = setOf("apple"))
        val calls = mutableListOf<String>()
        assertTrue(recommendHeartTracks(seed, emptyList(), emptyList(), none, emptyList(), 5,
            { _, _, _ -> calls += "r"; emptyList() }, { _, _, _ -> calls += "s"; emptyList() }).isEmpty())
        assertTrue(recommendHeartTracks(seed, emptyList(), emptyList(), settings, emptyList(), 0,
            { _, _, _ -> calls += "r"; emptyList() }, { _, _, _ -> calls += "s"; emptyList() }).isEmpty())
        assertTrue(calls.isEmpty())
    }
}
