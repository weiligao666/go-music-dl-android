package com.gomusicdl.android

import com.gomusicdl.android.engine.QqProvider
import com.gomusicdl.android.engine.QqProvider.LyricTracks
import com.gomusicdl.android.model.Song
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class QqLyricsTest {
    private val provider = QqProvider()
    private val song = Song("fixture-mid", "fixture", "test", source = provider.source.id)
    private val knownId = song.copy(extra = mapOf("song_id" to "42"))

    @Test fun failedIdLookupStillUsesMidAndParsesAllJsonpTracks() {
        val result = provider.loadLyrics(
            song,
            lookup = { throw IOException("fixture lookup failed") },
            fetchQrc = { _, _ -> throw AssertionError("no numeric ID") },
            fetchLrc = { mid ->
                assertEquals(song.id, mid)
                val body = JSONObject()
                    .put("lyric", "&#91;00:01.00&#93;A &amp; B<br/>[00:03.00]C")
                    .put("trans", "[00:01.10]甲与乙&#10;[00:03.00]//")
                    .put("roma", "[00:03.05]reading &amp; marker")
                "\uFEFFMusicJsonCallback($body);"
            },
        )
        assertEquals(listOf("A & B", "C"), result.lines.map { it.text })
        assertEquals(listOf("甲与乙", ""), result.lines.map { it.translation })
        assertEquals(listOf("", "reading & marker"), result.lines.map { it.romaji })
    }

    @Test fun existingWordTrackKeepsItsClockWithoutAdditionalRequests() {
        val result = provider.loadLyrics(
            knownId,
            lookup = { throw AssertionError("ID already provided") },
            fetchQrc = { _, id ->
                assertEquals(42L, id)
                LyricTracks(
                    main = """<Lyric_1 LyricType="1" LyricContent="[1000,900]Q(1000,300)R(1300,600)"/>""",
                    translation = "[1000,900]测试甲",
                    romaji = "[00:01.10]test reading",
                )
            },
            fetchLrc = { throw AssertionError("usable primary track") },
        )
        val row = result.lines.single()
        assertEquals("QR", row.text)
        assertEquals(listOf(1000L, 1300L), row.words.map { it.startMs })
        assertEquals("测试甲", row.translation)
        assertEquals("test reading", row.romaji)
    }

    @Test fun missingPrimaryKeepsBothSecondaryTracksToSupplementEnhancedLrc() {
        val result = provider.loadLyrics(
            song.copy(id = "42"),
            lookup = { knownId },
            fetchQrc = { _, _ ->
                LyricTracks(main = "[1000,800]//", translation = "[1000,800]旧甲\n[3000,800]补乙", romaji = "[00:03.12]second")
            },
            fetchLrc = { mid ->
                assertEquals(knownId.id, mid)
                val data = JSONObject()
                    .put("lrc", "[00:01.00]&lt;00:01.00&gt;A&lt;00:01.40&gt;B&lt;00:01.80&gt;\n[00:03.00]C")
                    .put("translation", "[00:01.00]新甲\n[00:03.00]//")
                    .put("romaji", "[00:01.00]first")
                JSONObject().put("data", data).toString()
            },
        )
        assertEquals(listOf("AB", "C"), result.lines.map { it.text })
        assertEquals(listOf(1000L, 1400L), result.lines.first().words.map { it.startMs })
        assertEquals(listOf("新甲", "补乙"), result.lines.map { it.translation })
        assertEquals(listOf("first", "second"), result.lines.map { it.romaji })
    }

    @Test fun partialOrUntimedPrimaryNeverWaitsForExtraTracks() {
        fun load(text: String) = provider.loadLyrics(
            knownId, lookup = { null },
            fetchQrc = { _, _ -> LyricTracks(text, translation = "<html>bad data</html>") },
            fetchLrc = { throw AssertionError("unexpected extra request") },
        )
        assertEquals("テスト", load("[00:02]テスト").lines.single().text)
        val plain = load("fixture one\nfixture two")
        assertFalse(plain.isTimed)
        assertEquals(listOf("fixture one", "fixture two"), plain.lines.map { it.text })
    }

    @Test fun standardResponseRejectsErrorsAndNeverPromotesCaptions() {
        fun load(raw: String) = provider.loadLyrics(
            knownId, lookup = { null },
            fetchQrc = { _, _ -> LyricTracks(romaji = "[00:02]side") },
            fetchLrc = { raw },
        )
        assertTrue(load("""{"code":-1,"lyric":"server rejected"}""").isEmpty)
        assertTrue(load("""{"lyric":false,"trans":"[00:02]副轨"}""").isEmpty)
        assertTrue(load("<html>bad data</html>").isEmpty)
        assertTrue(load("unknown server response").isEmpty)
        val direct = load("&#91;00:02.00&#93;raw (fixture)").lines.single()
        assertEquals("raw (fixture)", direct.text)
        assertEquals("side", direct.romaji)
    }
}
