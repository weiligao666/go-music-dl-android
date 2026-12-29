package com.gomusicdl.android

import com.gomusicdl.android.engine.KugouProvider
import com.gomusicdl.android.engine.KuwoProvider
import com.gomusicdl.android.engine.MiguProvider
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RegionalProviderLyricsTest {
    @Test fun miguSkipsOtherResourcesAndRetriesBrokenLinks() {
        val info = JSONObject("""{"resource":[null,
            {"contentId":"98","lyric":"[00:01]错轨"},
            {"contentId":"42","trcUrl":"http://fixture.invalid/word","lrcUrl":"//fixture.invalid/empty",
             "lyricUrl":"https://fixture.invalid/good","tlyric":"[00:01]译甲","romalrc":"[00:01]roma-A"}
        ]}""")
        val visited = mutableListOf<String>()
        val result = MiguProvider().readMiguLyrics("42", info) { url ->
            assertTrue(url.startsWith("https://fixture.invalid/"))
            visited.add(url.substringAfterLast('/'))
            when (visited.last()) {
                "word" -> error("fixture unavailable")
                "empty" -> "<html>404</html>"
                else -> "[00:01.000]原甲"
            }
        }
        assertEquals(listOf("word", "empty", "good"), visited)
        assertEquals("原甲", result.lines.single().text)
        assertEquals("译甲", result.lines.single().translation)
        assertEquals("roma-A", result.lines.single().romaji)
    }

    @Test fun miguPrefersTrcAndStopsAfterTimedSuccess() {
        val info = JSONObject("""{"resource":[{"trcUrl":"//fixture.invalid/t","lrcUrl":"//fixture.invalid/l"}]}""")
        val line = MiguProvider().readMiguLyrics("42", info) { url ->
            assertEquals("https://fixture.invalid/t", url)
            "[00:01.015]<110>甲<240>乙"
        }.lines.single()
        assertEquals("甲乙", line.text)
        assertEquals(listOf(1015L, 1125L), line.words.map { it.startMs })
        assertEquals(1365L, line.words.last().endMs)
    }

    @Test fun miguRetainsUntimedTextButNeverGuessesBetweenAnonymousResources() {
        val provider = MiguProvider()
        val info = JSONObject("""{"resource":[{"id":"42","lyric":"标签甲\n标签乙","lrcUrl":"//fixture.invalid/empty"}]}""")
        val result = provider.readMiguLyrics("42", info) { "" }
        assertFalse(result.isTimed)
        assertEquals(listOf("标签甲", "标签乙"), result.lines.map { it.text })
        val ambiguous = JSONObject("""{"resource":[{"lyric":"[00:01]甲"},{"lyric":"[00:02]乙"}]}""")
        assertTrue(provider.readMiguLyrics("42", ambiguous) { throw AssertionError(it) }.isEmpty)
    }

    @Test fun kuwoKeepsWordsAndAlignsSparseH5TracksByTime() {
        val response = JSONObject("""{"data":{"songinfo":{"musicrid":"MUSIC_42"},"lrclist":[
            {"time":"1.015","lineLyric":"<0,120>甲<120,90>乙","translation":"译甲","romaji":"test-A"},
            {"time":"3.000","lineLyric":"丙"},
            {"time":"5.001","lineLyric":"丁&amp;戊"}],
            "translrclist":[{"time":"5.021","lineLyric":"译乙"}],
            "romalrclist":[{"timeMs":5001,"lineLyric":"test-B"}]}}""")
        val result = KuwoProvider().readKuwoH5Lyrics("42", response)
        assertEquals(listOf(1015L, 3000L, 5001L), result.lines.map { it.startMs })
        assertEquals(listOf(1015L, 1135L), result.lines.first().words.map { it.startMs })
        assertEquals(listOf("甲乙", "丙", "丁&戊"), result.lines.map { it.text })
        assertEquals(listOf("译甲", "", "译乙"), result.lines.map { it.translation })
        assertEquals(listOf("test-A", "", "test-B"), result.lines.map { it.romaji })
        assertTrue(KuwoProvider().readKuwoH5Lyrics("43", response).isEmpty)
    }

    @Test fun kuwoHandlesSharedTimestampsAndPlainFallbackWithoutInventingTimes() {
        val provider = KuwoProvider()
        val multi = JSONObject("""{"data":{"lrclist":[{"time":4,"lineLyric":"サ<br/>译文<br>sa"}]}}""")
        val row = provider.readKuwoH5Lyrics("42", multi).lines.single()
        assertEquals("サ", row.text)
        assertEquals("译文", row.translation)
        assertEquals("sa", row.romaji)
        val plain = JSONObject("""{"data":{"lrclist":[],"lyric":"标签甲\n标签乙"}}""")
        val result = provider.readKuwoH5Lyrics("42", plain)
        assertFalse(result.isTimed)
        assertEquals(2, result.lines.size)
    }

    private val song = Song("HQ", "测试曲目", "甲", duration = 100, source = MusicSource.KUGOU.id,
        extra = mapOf("hash" to "HQ", "file_hash" to "STD", "hq_hash" to "hq"))

    @Test fun kugouRejectsWrongTrackBeforeTryingTheOtherFileHash() {
        val searches = mutableListOf<String>()
        val result = KugouProvider().readKugouLyrics(song, search = { hash ->
            searches.add(hash)
            if (hash == "HQ") JSONObject("""{"candidates":[null,{},
                {"id":"a","accesskey":"a","hash":"OTHER"},
                {"id":"b","accesskey":"b","singer":"乙"},
                {"id":"c","accesskey":"c","song":"测试曲目 (Live)"},
                {"id":"d","accesskey":"d","duration":130000}] }""")
            else JSONObject("""{"candidates":[{"id":"unknown","accesskey":"k","hash":"std"},
                {"id":42,"accesskey":"key","song":"测试曲目","hash":"std","singer":"甲","duration":100500,"contenttype":2}]}""")
        }, download = { id, key ->
            assertEquals("42", id)
            assertEquals("key", key)
            JSONObject().put("content", Base64.getEncoder().encodeToString("[00:01.003]标签甲".toByteArray()))
        })
        assertEquals(listOf("HQ", "STD"), searches)
        assertEquals("标签甲", result.lines.single().text)
        assertEquals(1003L, result.lines.single().startMs)
    }

    @Test fun kugouSkipsBrokenAndDuplicateCandidatesAndKeepsWordTiming() {
        val response = JSONObject("""{"candidates":[
            {"id":"plain","accesskey":"k","contenttype":2},
            {"id":"broken","accesskey":"k"}, {"id":"broken","accesskey":"k"},
            {"id":"empty","accesskey":"k"}, {"id":"ok","accesskey":"k"}]}""")
        val visited = mutableListOf<String>()
        val result = KugouProvider().readKugouLyrics(song, { response }) { id, _ ->
            visited.add(id)
            when (id) {
                "broken" -> error("fixture unavailable")
                "empty" -> JSONObject()
                else -> JSONObject().put("content", "[2000,200]<0,100,0>甲<100,100,0>乙")
            }
        }
        assertEquals(listOf("broken", "empty", "ok"), visited)
        assertEquals(listOf(2000L, 2100L), result.lines.single().words.map { it.startMs })
    }

    @Test fun kugouEmptyCandidatesDoNotTriggerDownloadsOrDuplicateSearches() {
        val hashes = mutableListOf<String>()
        val result = KugouProvider().readKugouLyrics(song, { hash ->
            hashes.add(hash)
            JSONObject("""{"candidates":[null,{"id":"incomplete"}]}""")
        }) { _, _ -> throw AssertionError("No valid candidate") }
        assertTrue(result.isEmpty)
        assertEquals(listOf("HQ", "STD"), hashes)
    }
}
