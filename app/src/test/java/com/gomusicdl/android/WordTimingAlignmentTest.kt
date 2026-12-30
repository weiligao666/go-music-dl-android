package com.gomusicdl.android

import com.gomusicdl.android.engine.LyricAlignment
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WordTimingAlignmentTest {
    private fun plain(start: Long, text: String) = LyricLine(start, start + 2_000, text)

    private fun timed(start: Long, first: String, second: String) = LyricLine(
        start, start + 1_000, first + second,
        words = listOf(LyricWord(start + 50, start + 300, first), LyricWord(start + 400, start + 950, second)),
    )

    private fun borrow(main: List<LyricLine>, donor: List<LyricLine>) =
        LyricAlignment.borrowWordTimings(main, donor, "qq")

    @Test fun aSingleVerifiedCueKeepsTheOriginalSpellingCaptionsAndGaps() {
        val main = LyricLine(1_000, 9_000, "  ＡＢ，  测试！ ", translation = "译文", romaji = "reading")
        val ref = timed(1_240, "ab", "测试").copy(translation = "other", romaji = "different")
        val actual = borrow(listOf(main), listOf(ref)).single()
        val expected = listOf(LyricWord(1_050, 1_300, "  ＡＢ，  "), LyricWord(1_400, 1_950, "测试！ "))
        assertEquals(main.copy(words = expected, wordTimingSource = "qq"), actual)
        assertEquals(main.text, actual.words.joinToString("") { it.text })
        assertEquals(actual, borrow(listOf(plain(0, "credit"), main), listOf(ref)).last())
        assertTrue(main.words.isEmpty())
    }

    @Test fun creditsAndMissingCuesDoNotShiftOrReplaceTheNativeRows() {
        val native = timed(3_000, "B", "2")
        val main = listOf(plain(0, "credit"), plain(1_000, "A1"), native, plain(5_000, "C3"), plain(7_000, "D4"))
        val donor = listOf(timed(950, "a", "1"), timed(3_150, "b", "2"), timed(6_900, "D", "4"))
        val actual = borrow(main, donor)
        assertEquals(listOf("", "qq", "", "", "qq"), actual.map { it.wordTimingSource })
        assertEquals(main.map { it.text }, actual.map { it.text })
        assertSame(native, actual[2])
        assertSame(main[3], actual[3])
        assertEquals(actual, borrow(actual, donor))
    }

    @Test fun aRepeatedCueRequiresAnUnambiguousNearestMatchInBothDirections() {
        val main = listOf(plain(1_000, "A1"), plain(3_000, "B2"), plain(3_600, "B2"), plain(6_000, "C3"))
        fun donors(vararg starts: Long) = listOf(timed(1_000, "A", "1")) +
            starts.map { timed(it, "B", "2") } + timed(6_000, "C", "3")
        assertEquals(listOf("qq", "", "qq", "qq"), borrow(main, donors(3_550)).map { it.wordTimingSource })
        assertEquals(listOf("qq", "", "", "qq"), borrow(main, donors(3_300)).map { it.wordTimingSource })
        assertEquals(listOf("qq", "", "", "qq"), borrow(main, donors(2_900, 3_100)).map { it.wordTimingSource })
        val native = main.toMutableList().apply { set(2, timed(3_600, "B", "2")) }
        assertEquals(listOf("qq", "", "", "qq"), borrow(native, donors(3_600)).map { it.wordTimingSource })
    }

    @Test fun differentEditsAndConflictingClocksAreRejected() {
        val main = (1..6).map { plain(it * 2_000L, "X$it") }
        val sparse = (1..6).map { timed(it * 2_000L, if (it < 3) "X" else "Y", "$it") }
        assertEquals(main, borrow(main, sparse))
        val shifted = (1..6).map { timed(it * 2_000L + 4_000, "X", "$it") }
        assertEquals(main, borrow(main, shifted))
        val drifting = (1..6).map { timed(it * 2_000L + if (it <= 3) -800 else 800, "X", "$it") }
        assertEquals(main, borrow(main, drifting))
        val swapped = listOf(plain(2_000, "X1"), plain(2_300, "X2"))
        assertEquals(swapped, borrow(swapped, listOf(timed(2_000, "X", "2"), timed(2_300, "X", "1"))))
    }

    @Test fun aWordClockCannotBeSimulatedRelabelledIncompleteOrOutOfBounds() {
        val main = listOf(plain(1_000, "X1"))
        val ref = timed(1_000, "X", "1")
        val (first, last) = ref.words
        val bad = listOf(
            ref.copy(simulated = true), ref.copy(wordTimingSource = "elsewhere"),
            ref.copy(text = "Y1"), ref.copy(words = listOf(first)),
            ref.copy(words = listOf(first.copy(text = "Y"), last)),
            ref.copy(words = listOf(first.copy(startMs = 999), last)),
            ref.copy(words = listOf(first.copy(endMs = first.startMs), last)),
            ref.copy(words = listOf(first, last.copy(startMs = 1_200))),
            ref.copy(words = listOf(first, last.copy(endMs = 2_001))),
        )
        for (donor in bad) assertEquals(donor.toString(), main, borrow(main, listOf(donor)))
        assertEquals(main, LyricAlignment.borrowWordTimings(main, listOf(ref), ""))
        val short = listOf(main.single().copy(endMs = 1_410))
        assertEquals(short, borrow(short, listOf(ref)))
        val clipped = borrow(listOf(main.single().copy(endMs = 1_900)), listOf(ref)).single()
        assertEquals(listOf(first, last.copy(endMs = 1_900)), clipped.words)
    }

    @Test fun normalizationNeverBisectsOriginalGraphemesOrLosesPunctuation() {
        val main = plain(1_000, "e\u0301·𠀀！")
        val ref = timed(1_000, "É", "𠀀")
        val actual = borrow(listOf(main), listOf(ref)).single()
        assertEquals(listOf("e\u0301·", "𠀀！"), actual.words.map { it.text })
        val ligature = listOf(plain(1_000, "ﬁ"))
        assertEquals(ligature, borrow(ligature, listOf(timed(1_000, "f", "i"))))
        val accent = listOf(plain(1_000, "e\u0301"))
        assertEquals(accent, borrow(accent, listOf(timed(1_000, "e", "\u0301"))))
        val empty = listOf(plain(1_000, "..."))
        assertEquals(empty, borrow(empty, listOf(timed(1_000, ".", ".."))))
    }
}
