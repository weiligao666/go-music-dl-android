package com.gomusicdl.android

import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import com.gomusicdl.android.model.ParsedLyrics
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricHighlightSettingsTest {
    private val plain = LyricLine(0L, 1000L, "AB")
    private val timed = plain.copy(words = listOf(LyricWord(0L, 500L, "A"), LyricWord(500L, 1000L, "B")))

    @Test
    fun sameTimeTranslationSharesTheOriginalHighlightWithoutLosingWordsOrChangingRawLrc() {
        val source = LyricParser.mergeTracks(listOf(timed, plain.copy(text = "译文"), LyricLine(1000L, 2000L, "Next")))
        val display = source.pairTranslationsForDisplay()
        assertEquals(2, display.lines.size)
        assertEquals(timed.copy(translation = "译文"), display.lines[display.activeLineIndex(500L)])
        assertEquals(LyricHighlightMode.WORD, LyricHighlightMode.AUTO.effectiveFor(display.lines.first()))
        assertEquals("Next", display.lines[display.activeLineIndex(1000L)].text)
        assertEquals(source.rawLrc, display.rawLrc)
        assertEquals(3, source.lines.size)
    }

    @Test
    fun separateCuesIndependentVocalsAndUntimedNotesStaySeparate() {
        val chinese = plain.copy(text = "独立行")
        listOf(
            ParsedLyrics(listOf(timed, chinese.copy(startMs = 1000L, endMs = 2000L))),
            ParsedLyrics(listOf(timed, plain.copy(text = "Other"))),
            ParsedLyrics(listOf(timed, chinese.copy(startMs = 1L, words = listOf(LyricWord(1L, 1000L, chinese.text))))),
            ParsedLyrics(listOf(timed.copy(translation = "已有翻译"), chinese)),
            ParsedLyrics(listOf(plain, chinese), isTimed = false),
        ).forEach { lyrics -> assertEquals(lyrics, lyrics.pairTranslationsForDisplay()) }
    }

    @Test
    fun automaticResolvesEachLineIndependently() {
        val mode = LyricHighlightMode.AUTO
        assertEquals(LyricHighlightMode.WORD, mode.effectiveFor(timed))
        assertEquals(LyricHighlightMode.LINE, mode.effectiveFor(plain))
        assertEquals("自动 · 逐字", mode.statusLabel(timed))
        assertEquals("自动 · 逐句", mode.statusLabel(plain))
    }

    @Test
    fun wordModeShowsFallbackOnlyForLinesWithoutWords() {
        val mode = LyricHighlightMode.WORD
        assertEquals(LyricHighlightMode.LINE, mode.effectiveFor(plain))
        assertEquals("逐字（已回退逐句）", mode.statusLabel(plain))
        assertEquals(LyricHighlightMode.WORD, mode.effectiveFor(timed))
        assertEquals("逐字", mode.statusLabel(timed))
    }

    @Test
    fun lineModeNeverSweepsEvenWithWordTiming() {
        val mode = LyricHighlightMode.LINE
        listOf(plain, timed).forEach { line ->
            assertEquals(LyricHighlightMode.LINE, mode.effectiveFor(line))
            assertEquals("逐句", mode.statusLabel(line))
        }
    }

    @Test
    fun automaticByDefaultAndForUnknownValues() {
        assertEquals(LyricHighlightMode.AUTO, AppSettings().lyricHighlightMode)
        listOf(null, "", "future-mode").forEach {
            assertEquals(LyricHighlightMode.AUTO, LyricHighlightMode.fromValue(it))
        }
    }

    @Test
    fun stableValuesRoundTripThroughBackupSettings() {
        assertEquals(listOf("auto", "word", "line"), LyricHighlightMode.entries.map { it.value })
        LyricHighlightMode.entries.forEach { mode ->
            val json = AppRepository.settingsToJson(AppSettings(lyricHighlightMode = mode))
            assertEquals(mode.value, json.getString("lyricHighlightMode"))
            assertEquals(mode, AppRepository.jsonToSettings(json).lyricHighlightMode)
        }
    }

    @Test
    fun oldBackupsKeepLocalChoiceAndUnknownModesUseAutomatic() {
        val local = AppSettings(lyricHighlightMode = LyricHighlightMode.LINE)
        assertEquals(LyricHighlightMode.AUTO, AppRepository.jsonToSettings(JSONObject()).lyricHighlightMode)
        assertEquals(LyricHighlightMode.LINE, AppRepository.jsonToSettings(JSONObject(), local).lyricHighlightMode)
        val newer = JSONObject().put("lyricHighlightMode", "future-mode")
        assertEquals(LyricHighlightMode.AUTO, AppRepository.jsonToSettings(newer, local).lyricHighlightMode)
    }
}
