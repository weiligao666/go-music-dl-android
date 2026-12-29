package com.gomusicdl.android

import com.gomusicdl.android.engine.FivesingProvider
import com.gomusicdl.android.engine.JamendoProvider
import com.gomusicdl.android.engine.JooxProvider
import com.gomusicdl.android.engine.QianqianProvider
import com.gomusicdl.android.engine.SodaProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ExtraProviderLyricsTest {
    @Test
    fun sodaCombinesSentenceWordsAndCaptionsWithMissingContentLines() {
        val data = JSONObject("""{
            "content":"[00:01.00]Mock One\n[00:05.00]Mock Two",
            "romaji":"[00:01.00]reading-1\n[00:05.00]reading-2",
            "sentences":[{"start_ms":1100,"end_ms":2200,"translation":"译文甲","words":[
                {"start_ms":1100,"end_ms":1500,"word":"Mock "},
                {"startMs":1500,"durationMs":500,"text":"One"}
            ]}]
        }""")
        val lines = SodaProvider().parseSodaLyrics(data).lines
        assertEquals(listOf("Mock One", "Mock Two"), lines.map { it.text })
        assertEquals(listOf(1100L, 5000L), lines.map { it.startMs })
        assertEquals(2200L, lines.first().endMs)
        assertEquals(listOf(1500L, 2000L), lines.first().words.map { it.endMs })
        assertEquals("译文甲", lines.first().translation)
        assertEquals(listOf("reading-1", "reading-2"), lines.map { it.romaji })
    }

    @Test
    fun sodaNeverTruncatesAnIncompleteWordTrackOrMakesUpTimestamps() {
        val provider = SodaProvider()
        val data = JSONObject("""{"sentences":[{"startMs":4000,"text":"完整样本","words":[
            {"startMs":4000,"endMs":4300,"text":"完整"},{"text":"样本"}
        ]}]}""")
        val line = provider.parseSodaLyrics(data).lines.single()
        assertEquals("完整样本", line.text)
        assertTrue(line.words.isEmpty())
        val plain = provider.parseSodaLyrics(JSONObject("""{"sentences":[
            {"text":"<html>bad</html>","startMs":15},{"text":"样本甲","romaji":"reading-a"},{"text":"样本乙"}
        ]}"""))
        assertFalse(plain.isTimed)
        assertEquals(listOf("样本甲", "样本乙"), plain.lines.map { it.text })
        assertEquals("reading-a", plain.lines.first().romaji)
    }

    @Test
    fun fivesingInvalidDynamicFieldDoesNotMaskTextAndValidTracksComplementEachOther() {
        val provider = FivesingProvider()
        val data = JSONObject().put("songId", 17).put("dynamicWords", "<html>bad</html>").put("SW", "样本甲<br/>样本乙")
        val plain = provider.parseFivesingLyrics(data, "17")
        assertFalse(plain.isTimed)
        assertEquals(listOf("样本甲", "样本乙"), plain.lines.map { it.text })
        assertTrue(provider.parseFivesingLyrics(data, "18").isEmpty)

        data.put("dynamicWords", "[1000,800](1000,400,0)甲(1400,400,0)乙")
            .put("SW", "[00:01.00]甲乙\n[00:03.00]丙丁")
        val timed = provider.parseFivesingLyrics(data, "17")
        assertEquals(listOf("甲乙", "丙丁"), timed.lines.map { it.text })
        assertEquals(2, timed.lines.first().words.size)
    }

    @Test
    fun qianqianUsesOnlyTheRequestedTrackAndAcceptsInlineOrLinkedLyrics() {
        val provider = QianqianProvider()
        val response = JSONObject("""{"data":[
            {"TSID":"other","lyric":"https://unused.invalid"},
            {"TSID":"mock","lyric":"//fixture.invalid/test.lrc"}
        ]}""")
        val reads = mutableListOf<String>()
        val linked = provider.parseQianqianLyrics(response, "mock") { reads += it; "[00:02.50]样本甲" }
        assertEquals(listOf("https://fixture.invalid/test.lrc"), reads)
        assertEquals(2500L, linked.lines.single().startMs)
        val inline = JSONObject("""{"data":{"assetId":"mock","lyric":"[00:01.00]样本乙"}}""")
        assertEquals("样本乙", provider.parseQianqianLyrics(inline, "mock") { error("Unexpected read") }.lines.single().text)
        assertTrue(provider.parseQianqianLyrics(response, "missing") { error("Unexpected read") }.isEmpty)
    }

    @Test
    fun jamendoFindsTheExactIdWithoutTurningErrorPagesIntoLyrics() {
        val rows = JSONArray("""[{"id":101,"lyrics":"<html>bad</html>"},{"id":102,"lyrics":"Mock A\nMock B"}]""")
        val provider = JamendoProvider()
        assertTrue(provider.parseJamendoLyrics(rows, "101").isEmpty)
        assertTrue(provider.parseJamendoLyrics(rows, "103").isEmpty)
        val plain = provider.parseJamendoLyrics(rows, "102")
        assertFalse(plain.isTimed)
        assertEquals(listOf("Mock A", "Mock B"), plain.lines.map { it.text })
    }

    @Test
    fun jooxAcceptsWrappedBase64AndPlainWebLyricsAndAlignsTimedCaptions() {
        fun wrapped(raw: String) = Base64.getEncoder().encodeToString(raw.toByteArray()).chunked(8).joinToString("\r\n")
        val provider = JooxProvider()
        val data = JSONObject().put("lrc_content", wrapped("[00:02.00]样本甲\n[00:06.00]样本乙"))
            .put("trans_content", wrapped("[00:06.10]译文乙"))
            .put("roma", "[00:02.00]reading-a")
        val lines = provider.parseJooxLyrics(data).lines
        assertEquals(listOf("", "译文乙"), lines.map { it.translation })
        assertEquals(listOf("reading-a", ""), lines.map { it.romaji })
        val web = JSONObject().put("lyric", "[00:01.00]直接文本")
        assertEquals("直接文本", provider.parseJooxLyrics(web).lines.single().text)
        assertTrue(provider.parseJooxLyrics(web.put("error_code", 1)).isEmpty)
        val plain = provider.parseJooxLyrics(JSONObject().put("lyric", "Sample A\nSample B"))
        assertFalse(plain.isTimed)
        assertEquals(listOf("Sample A", "Sample B"), plain.lines.map { it.text })
    }
}
