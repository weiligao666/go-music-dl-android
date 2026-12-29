package com.gomusicdl.android

import com.gomusicdl.android.engine.*
import com.gomusicdl.android.model.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class CatalogAndLyricsTest {
    private val song = Song("id", "测试标题", "甲", duration = 180, source = MusicSource.APPLE.id)
    private val matched = ParsedLyrics(lines = listOf(LyricLine(0, 200, "test marker")))
    private val visited = ConcurrentHashMap.newKeySet<MusicSource>()
    private val fetched = ConcurrentHashMap.newKeySet<MusicSource>()

    private fun aggregator(
        response: (MusicSource) -> ParsedLyrics,
        recording: (MusicSource) -> Song? = { song.copy(source = it.id) },
    ): MusicAggregator {
        val providers = MusicSource.onlineSources.associateWith { platform ->
            object : MusicProvider {
                override val source = platform
                override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
                    visited.add(source)
                    return listOfNotNull(recording(source))
                }
                override fun getLyrics(song: Song): ParsedLyrics {
                    fetched.add(source)
                    return response(source)
                }
            }
        }
        return MusicAggregator(SourceCircuitBreaker(), providers)
    }

    @Test fun everyLyricsProviderCanSupplyAnExactMatch() = runBlocking {
        val sources = MusicAggregator.LYRIC_PROVIDERS
        assertEquals(10, sources.toSet().size)
        assertFalse(MusicSource.BILIBILI in sources || MusicSource.APPLE in sources)
        for (hit in sources) {
            visited.clear()
            val engine = aggregator({ if (it == hit) matched else ParsedLyrics() })
            assertEquals(matched, engine.getLyrics(song))
            assertTrue(hit in visited)
            assertTrue(visited.size <= (sources.indexOf(hit) / 2 + 1) * 2)
        }
    }

    @Test fun incorrectVersionIsNeverFetchedAndAnExceptionDoesNotBreakOtherProviders() = runBlocking {
        val engine = aggregator(
            response = { if (it == MusicSource.MIGU) matched else ParsedLyrics() },
            recording = { platform ->
                when (platform) {
                    MusicSource.NETEASE -> error("offline")
                    MusicSource.MIGU -> song.copy(source = platform.id)
                    else -> song.copy(source = platform.id, name = "测试标题 (Live)")
                }
            },
        )
        assertEquals(matched, engine.getLyrics(song))
        assertEquals(setOf(MusicSource.APPLE, MusicSource.MIGU), fetched)
    }

    @Test fun timedFallbackBeatsUntimedButPlainTextIsKeptWhenNoTimelineMatches() = runBlocking {
        val plain = matched.copy(isTimed = false)
        val engine = aggregator({ when (it) {
            MusicSource.KUWO -> plain
            MusicSource.QIANQIAN -> matched
            else -> ParsedLyrics()
        } })
        assertEquals(matched, engine.getLyrics(song))
        assertEquals(plain, aggregator({ if (it == MusicSource.KUWO) plain else ParsedLyrics() }).getLyrics(song))
    }

    @Test fun primaryHitAndUnknownArtistAvoidUnnecessaryRequests() = runBlocking {
        assertEquals(matched, aggregator({ matched }).getLyrics(song))
        assertTrue(aggregator({ ParsedLyrics() }).getLyrics(song.copy(artist = "未知歌手")).isEmpty)
        assertTrue(visited.isEmpty())
    }

    @Test fun miguOnlyUsesTheContentIdAndRejectsAnotherResource() {
        val p = MiguProvider()
        assertEquals("12345", p.detailContentId("12345|2|HQ"))
        assertEquals("12345", p.detailContentId("12345"))
        assertNull(p.detailContentId("12345&other=1"))
        val info = JSONObject("""{"resource":[{"contentId":"900","songName":"wrong"},{"contentId":"12345","songName":"right"}]}""")
        assertEquals("right", p.readSongDetail("12345",info)?.name)
        assertNull(p.readSongDetail("99",info))
    }

    @Test fun playlistFillerCannotMasqueradeAsSearchResults() {
        val p = SodaProvider()
        assertTrue(p.matchesSupplement(song,"甲 测试标题"))
        assertFalse(p.matchesSupplement(song,"甲 无关"))
        assertFalse(p.matchesSupplement(song,"  "))
        val pool = listOf(song, song, song.copy(id = "99", name = "无关", artist = "乙"))
        assertEquals(listOf(song), JamendoProvider().matchingWebTracks("测试 甲", pool))
        assertTrue(JamendoProvider().matchingWebTracks("标题 乙", pool).isEmpty())
    }

    @Test fun onlyJamendoCatalogueGetsMoreTimeForItsColdLookup() {
        assertEquals(10_000L, MusicAggregator.catalogueTimeoutMs(MusicSource.JAMENDO))
        MusicSource.onlineSources.filterNot { it == MusicSource.JAMENDO }.forEach {
            assertEquals(MusicAggregator.SEARCH_PROVIDER_TIMEOUT_MS, MusicAggregator.catalogueTimeoutMs(it))
        }
    }
}
