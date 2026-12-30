package com.gomusicdl.android

import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.engine.WordTimingEstimator
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordTimingEstimatorTest {
    private fun estimate(line: LyricLine, next: Long? = null, duration: Long = 0L): List<LyricWord> {
        val words = WordTimingEstimator.estimate(line, next, duration)
        assertEquals(line.text, words.joinToString("") { it.text })
        assertEquals(line.startMs, words.first().startMs)
        assertTrue(words.all { it.text.isNotBlank() && it.endMs > it.startMs })
        assertTrue(words.zipWithNext().all { (a, b) -> a.endMs <= b.startMs })
        return words
    }

    @Test fun preservesWhitespaceAndUnicodeAcrossScriptsWithoutTimingSymbolsAlone() {
        val line = LyricLine(500, 4_500, "  🪐𠀀风，か\u3099く カー 한글!  cafe\u0301\tनदी  秒👩‍🚀  ")
        assertEquals(
            listOf("  🪐𠀀", "风，", "か\u3099", "く ", "カ", "ー ", "한", "글!  ", "cafe\u0301\t", "नदी  ", "秒👩‍🚀  "),
            estimate(line).map { it.text },
        )
    }

    @Test fun wordsAndNumbersHaveLengthWeightsAndInternalPunctuationStaysInside() {
        val words = estimate(LyricLine(0, 4_000, "a lantern it's re‑mix 7 １２.５秒"))
        assertEquals(listOf("a ", "lantern ", "it's ", "re‑mix ", "7 ", "１２.５", "秒"), words.map { it.text })
        fun length(index: Int) = words[index].endMs - words[index].startMs
        assertTrue(length(1) > length(0))
        assertTrue(length(5) > length(4))
    }

    @Test fun punctuationCreatesPausesButSpacesDoNotConsumeExtraBeats() {
        val words = estimate(LyricLine(0, 3_000, "灯  影，墨……桥。"))
        val gaps = words.zipWithNext { a, b -> b.startMs - a.endMs }
        assertEquals(0L, gaps[0])
        assertTrue(gaps[1] > 0 && gaps[2] > gaps[1])
        assertEquals(3_000L, words.last().endMs)
    }

    @Test fun usesEarliestCueBoundaryIncludingParserMinimumAndTrackEnd() {
        val line = LyricLine(1_000, 3_000, "三角窗")
        assertEquals(3_000L, estimate(line, 4_000, 5_000).last().endMs)
        assertEquals(1_220L, estimate(line, 1_220, 5_000).last().endMs)
        assertEquals(1_570L, estimate(line, 2_500, 1_570).last().endMs)
        assertEquals(2_100L, estimate(line.copy(endMs = 0), 2_100).last().endMs)
        assertEquals(2_600L, estimate(line.copy(endMs = 2_600)).last().endMs)
    }

    @Test fun longBreaksAndSyntheticLastLineEndsDoNotDragShortPhrases() {
        val (first, last) = LyricParser.parseLrc("[00:01]铜铃\n[00:33]纸船")
        assertTrue(estimate(first, last.startMs).last().endMs < 6_000L)
        assertEquals(38_000L, last.endMs)
        assertTrue(estimate(last).last().endMs < last.endMs)
        assertEquals(33_280L, estimate(last, duration = 33_280).last().endMs)
    }

    @Test fun oneMillisecondPerWordIsEnoughOtherwiseKeepLineHighlighting() {
        val line = LyricLine(1_000, 1_003, "云，帆墨")
        assertEquals(listOf(1_001L, 1_002L, 1_003L), estimate(line).map { it.endMs })
        assertTrue(WordTimingEstimator.estimate(line, 1_002, 0).isEmpty())
        assertTrue(WordTimingEstimator.estimate(line, 1_000, 0).isEmpty())
        assertTrue(WordTimingEstimator.estimate(line, null, 900).isEmpty())
    }

    @Test fun ignoresNonVocalsInvalidWindowsAndExistingWordCues() {
        for (text in listOf("", "  \t", "… — 🎐！！")) {
            assertTrue(WordTimingEstimator.estimate(LyricLine(0, 3_000, text), null, 0).isEmpty())
        }
        assertTrue(WordTimingEstimator.estimate(LyricLine(-5, 20, "灰"), null, 0).isEmpty())
        assertTrue(WordTimingEstimator.estimate(LyricLine(100, 80, "灰"), null, 0).isEmpty())
        val native = LyricLine(0, 300, "灰", words = listOf(LyricWord(20, 290, "灰")))
        assertTrue(WordTimingEstimator.estimate(native, null, 0).isEmpty())
    }
}
