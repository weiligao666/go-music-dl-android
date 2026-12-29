package com.gomusicdl.android

import com.gomusicdl.android.engine.BilingualLyricTranslator
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.engine.NeteaseProvider
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.ParsedLyrics
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricAlignmentTest {
    private fun fixture(vararg tracks: Pair<String, String>): ParsedLyrics {
        val response = JSONObject().put("code", 200)
        tracks.forEach { (name, value) -> response.put(name, JSONObject().put("lyric", value)) }
        return NeteaseProvider.parseLyrics(response)
    }

    @Test fun wholeSecondsAndMixedFractionsAreNotDroppedOrRescaled() {
        val rows = LyricParser.parseLrc(
            "\uFEFF[0:01]one\r\n[00:02.3]two\n[00:03:14]three\n[00:04,015]four\n" +
                "[00:05.1234]five\n[00:06][01:07]repeat\n[00:08]   \n[00:60]bad\n[ar:metadata]"
        )
        assertEquals(listOf(1000L, 2300L, 3140L, 4015L, 5123L, 6000L, 67000L), rows.map { it.startMs })
        assertEquals(listOf("repeat", "repeat"), rows.takeLast(2).map { it.text })
    }

    @Test fun enhancedAndSingleWordRowsRetainWordMarkersWithoutRepeatingTheLine() {
        val rows = LyricParser.parseLrc("[00:02]<00:02>A<00:02.250>B<00:03>\n[00:04] <00:04>C")
        assertEquals(listOf("AB", "C"), rows.map { it.text })
        assertEquals(listOf(2250L, 3000L), rows.first().words.map { it.endMs })
        assertEquals(4000L, rows.last().words.single().startMs)
        val yrc = LyricParser.parseYrc("[5000,1000](5000,500,0)A(test)(5500,500,0)B[2]")
        assertEquals("A(test)B[2]", yrc.single().text)
    }

    @Test fun bothSecondaryTracksSurvivePositiveAndNegativeJitterWithoutChangingWordTiming() {
        val original = listOf(10000L, 13000L, 16000L, 19000L)
        val words = LyricParser.parseYrc(original.joinToString("\n") { "[$it,500]($it,500,0)テスト$it" })
        for (offset in listOf(0L, 180L, 181L, 350L, -350L, 750L)) {
            fun track(prefix: String, shift: Long) = original.mapIndexed { i, t ->
                LyricLine(t + if (i in 1..2) shift else 0, 0, "$prefix$i")
            }
            val merged = LyricParser.mergeTracks(words, track("译", offset).reversed(), track("r", -offset))
            assertEquals(listOf("译0", "译1", "译2", "译3"), merged.lines.map { it.translation })
            assertEquals(listOf("r0", "r1", "r2", "r3"), merged.lines.map { it.romaji })
            assertEquals(words.map { it.words }, merged.lines.map { it.words })
        }
    }

    @Test fun aCaptionIsConsumedOnlyOnceAndExactAnchorsCannotSlideIntoGaps() {
        val original = LyricParser.parseLrc("[00:10]A\n[00:10.290]B\n[00:11]C\n[00:14]D")
        val captions = LyricParser.parseLrc("[00:10.140]甲\n[00:10.140]甲\n[00:11]丙\n[00:16]远")
        val merged = LyricParser.mergeTracks(original, captions)
        assertEquals(listOf("甲", "", "丙", ""), merged.lines.map { it.translation })
        val anchored = LyricParser.mergeTracks(original, LyricParser.parseLrc("[00:10.290]乙\n[00:11.700]丙"))
        assertEquals(listOf("", "乙", "丙", ""), anchored.lines.map { it.translation })
    }

    @Test fun orderedMatchingReservesTheNextCaptionForTheNextVocal() {
        val main = LyricParser.parseLrc("[00:10]A\n[00:10.500]B")
        val captions = LyricParser.parseLrc("[00:09.650]甲\n[00:10.150]乙")
        assertEquals(listOf("甲", "乙"), LyricParser.mergeTracks(main, captions).lines.map { it.translation })
    }

    @Test fun inlineChineseNeverBecomesTheActiveVocalForClosePairsInEitherOrder() {
        val parsed = LyricParser.parseAuto(
            "[00:01]Alpha\n[00:01.001]甲\n[00:03.7]乙\n[00:04]Beta\n" +
                "[00:06]含む\n[00:06.3]丙\n[00:08]丁\n[00:08]Delta"
        )
        assertEquals(listOf("Alpha", "Beta", "含む", "Delta"), parsed.lines.map { it.text })
        assertEquals(listOf("甲", "乙", "丙", "丁"), parsed.lines.map { it.translation })
        assertEquals(0, parsed.activeLineIndex(3999L))
        assertEquals(1, parsed.activeLineIndex(4000L))
        assertEquals(parsed.lines.map { it.translation }, LyricParser.parseAuto(parsed.rawLrc).lines.map { it.translation })
    }

    @Test fun rapidAlternationAndSeparateWordTimedVocalsAreNotCollapsed() {
        val rapid = LyricParser.parseAuto("[00:01]First\n[00:01.2]甲\n[00:01.4]Other")
        assertEquals(3, rapid.lines.size)
        val duet = LyricParser.parseAuto("[00:01]First[00:02]\n[00:01]甲[00:02]")
        assertEquals(2, duet.lines.count { it.words.isNotEmpty() })
    }

    @Test fun wordAndLineTimelinesFillEachOtherAndCaptionTracksHaveIndependentFallbacks() {
        val parsed = fixture(
            "yrc" to "[10000,800](10000,800,0)Ａ！\n[16000,900](16000,900,0)C\n[19000,800](19000,800,0)D",
            "lrc" to "[00:11.500]a\n[00:13]B\n[00:16]C",
            "ytlrc" to "[00:16.150]优先译文",
            "yromalrc" to "[19000,800](19000,800,0)four",
            "tlyric" to "[00:11.500]甲\n[00:13]乙\n[00:16]丙\n[00:19]丁",
            "romalrc" to "[00:11.500]one\n[00:13.250]two\n[00:15.680]three",
        )
        assertEquals(listOf(10000L, 13000L, 16000L, 19000L), parsed.lines.map { it.startMs })
        assertEquals(listOf("Ａ！", "B", "C", "D"), parsed.lines.map { it.text })
        assertEquals(listOf("甲", "乙", "优先译文", "丁"), parsed.lines.map { it.translation })
        assertEquals(listOf("one", "two", "three", "four"), parsed.lines.map { it.romaji })
        assertEquals(LyricHighlightMode.LINE, LyricHighlightMode.WORD.effectiveFor(parsed.lines[1]))
        assertEquals(LyricHighlightMode.WORD, LyricHighlightMode.AUTO.effectiveFor(parsed.lines[2]))
    }

    @Test fun aDifferentEditOrSplitLineDoesNotCreatePhantomLyrics() {
        val yrc = "[10000,3000](10000,2000,0)AB(12000,1000,0)CD\n[16000,500](16000,500,0)EF"
        val split = fixture("yrc" to yrc, "lrc" to "[00:10]AB\n[00:12]CD\n[00:16]EF")
        assertEquals(listOf("ABCD", "EF"), split.lines.map { it.text })
        val different = fixture("yrc" to yrc, "lrc" to "[00:10]Wrong\n[00:14]Different")
        assertEquals(listOf("ABCD", "EF"), different.lines.map { it.text })
    }

    @Test fun missingTracksAndUntimedContentDoNotInventTimestamps() {
        assertTrue(fixture("lrc" to "[ar:test]\n[00:01]  ", "tlyric" to "[00:01]甲").isEmpty)
        assertTrue(NeteaseProvider.parseLyrics(JSONObject().put("code", 500)).isEmpty)
        val plain = fixture("lrc" to "[ar:test]\n正文甲\n正文乙")
        assertFalse(plain.isTimed)
        assertEquals(-1, plain.activeLineIndex(1000))
        assertEquals(listOf("正文甲", "正文乙"), plain.lines.map { it.text })
        val standard = fixture("yrc" to "bad", "lrc" to "[00:05]First\n[00:05.200]甲")
        assertEquals("甲", standard.lines.single().translation)
    }

    @Test fun missingEnglishCaptionsOnlyAreRequestedAndFailuresLeaveOriginalsAlone() = runBlocking {
        val rows = LyricParser.parseAuto("[00:01]First\n[00:01]已有\n[00:03]Second\n[00:04]Third")
        val translator = BilingualLyricTranslator
        assertTrue(translator.needsChineseTranslation(rows.lines))
        assertEquals(rows, translator.ensureChineseTranslation(rows, "fixture-failed") { listOf("不完整") })
        var requested: List<String> = emptyList()
        val result = translator.ensureChineseTranslation(rows, "fixture-success") {
            requested = it
            listOf("补乙", "补丙")
        }
        assertEquals(listOf("Second", "Third"), requested)
        assertEquals(listOf("已有", "补乙", "补丙"), result.lines.map { it.translation })
        assertFalse(translator.needsChineseTranslation(result.lines))
    }
}
