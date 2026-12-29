package com.gomusicdl.android

import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.engine.NeteaseProvider
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricLine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class PlatformLyricParserTest {
    @Test fun sameWordsSurviveAbsoluteRelativeAndDurationOnlyClocks() {
        val samples = listOf(
            "[2000,700](2000,300,0)甲(2300,400,0)乙",
            "[2000,700]甲(2000,300)乙(2300,400)",
            "[2000,700]<0,300,0>甲<300,400,0>乙",
            "[2000,700]<2000,300>甲<2300,400>乙",
            "[00:02]<0,300>甲<300,400>乙",
            "[00:02]<300>甲<400>乙",
            "[00:02]<00:02>甲<00:02.300>乙<00:02.700>",
        )
        for (sample in samples) {
            val line = LyricParser.parseMusic("\uFEFF[offset:+125]\n$sample").lines.single()
            assertEquals(sample, "甲乙", line.text)
            assertEquals(sample, 1875L, line.startMs)
            assertEquals(sample, listOf(1875L, 2175L), line.words.map { it.startMs })
            assertEquals(sample, listOf(2175L, 2575L), line.words.map { it.endMs })
            assertEquals(LyricHighlightMode.WORD, LyricHighlightMode.AUTO.effectiveFor(line))
            assertEquals(LyricHighlightMode.LINE, LyricHighlightMode.LINE.effectiveFor(line))
        }
    }

    @Test fun invalidWordTimingLeavesCompleteLineIncludingBrackets() {
        val input = "[2000,700](2200,100,0)A (test) (2100,200,0)B\n[4000,300](4000,0,0)C"
        val rows = LyricParser.parseMusic(input).lines
        assertEquals(listOf("A (test) B", "C"), rows.map { it.text })
        assertTrue(rows.all { LyricHighlightMode.WORD.effectiveFor(it) == LyricHighlightMode.LINE })
    }

    @Test fun xmlEntitiesAndSuffixWordTagsDoNotLosePunctuation() {
        val xml = """<Lyric_1 LyricContent='[2000,1000]A (x)(2000,200) &amp; B(2200,400)!&#10;[4000,1000]C' />"""
        val rows = LyricParser.parseMusic(xml).lines
        assertEquals(listOf("A (x) & B!", "C"), rows.map { it.text })
        assertEquals(rows.first().text, rows.first().words.joinToString("") { it.text })
    }

    @Test fun krcLanguageTablesCanCountSilentRowsIndependently() {
        val json = """{"content":[{"type":1,"lyricContent":[["甲","一"],["乙"]]},
            {"type":0,"lyricContent":[["r1"],[],["r2"]]}]}"""
        val meta = Base64.getEncoder().encodeToString(json.toByteArray())
        val body = "[1000,500]<0,500,0>test1\n[1600,200]\n[2000,400]<0,400,0>test2"
        val rows = LyricParser.parseMusic("[language:$meta]\n$body").lines
        assertEquals(listOf("甲一", "乙"), rows.map { it.translation })
        assertEquals(listOf("r1", "r2"), rows.map { it.romaji })
        assertEquals(listOf(1000L, 2000L), rows.map { it.words.single().startMs })
        assertEquals(2, LyricParser.parseMusic("[language:???]\n$body").lines.size)
    }

    @Test fun lrcxTracksCanPrecedeOrFollowWordsAndKeepFileOffset() {
        val raw = "[offset:-250]\n[00:01.900]<0,0>译文\n[00:02]<0,250>サ<250,300>ン\n[00:02.050]<0,0>san"
        val row = LyricParser.parseMusic(raw).lines.single()
        assertEquals(2250L, row.startMs)
        assertEquals(listOf(2250L, 2500L), row.words.map { it.startMs })
        assertEquals("译文", row.translation)
        assertEquals("san", row.romaji)
    }

    @Test fun mixedKuwoMarkersPreserveStandaloneLinesWithoutDuplicatingCaptions() {
        val body = "[00:01]<0,0>前奏说明\n[00:04]<0,300>テ<300,200>スト\n" +
            "[00:04.900]<0,0>译文\n[00:07]<0,0>Test B\n[00:10]<0,0>尾句"
        val lyrics = LyricParser.parseMusic(body)
        assertEquals(listOf("前奏说明", "テスト", "Test B", "尾句"), lyrics.lines.map { it.text })
        assertEquals(listOf("", "译文", "", ""), lyrics.lines.map { it.translation })
        assertEquals(listOf(0, 2, 0, 0), lyrics.lines.map { it.words.size })
        assertEquals(2, lyrics.activeLineIndex(7500))
    }

    @Test fun unknownPreviewOriginStripsFullClockInSidecarAndPreservesAllText() {
        val primary = LyricParser.parseMusic("[00:15]<100>テ<200>スト")
        val full = primary.copy(lines = listOf(primary.lines.single().copy(translation = "样本", romaji = "tesuto")))
        val preview = LyricParser.withoutTimeline(full)
        val exported = LyricParser.exportMusic(preview, "样本名", "作者", "专辑")
        assertEquals("テスト\ntesuto\n样本", exported)
        assertFalse(LyricParser.parseMusic(exported).isTimed)
        assertTrue(preview.rawLrc.isBlank() && preview.lines.single().words.isEmpty())
        assertEquals(-1, preview.activeLineIndex(15000L))
        assertEquals(2, full.lines.single().words.size)
        assertTrue(LyricParser.exportMusic(full, "", "", "").contains("[00:15.00]"))
    }

    @Test fun sodaUsesCommonUnescapingAndRejectsAnEntirelyClippedWordClock() {
        val body = "[1000,400]&lt;100&gt;A &amp; &lt;300&gt;B<br>[3000,400]&lt;0,400&gt;C"
        val rows = LyricParser.parseSodaLyric("[offset:1500]\n$body").lines
        assertEquals(listOf("A & B", "C"), rows.map { it.text })
        assertEquals(listOf(0L, 1500L), rows.map { it.startMs })
        assertEquals(LyricHighlightMode.LINE, LyricHighlightMode.WORD.effectiveFor(rows.first()))
        assertEquals(1500L, rows.last().words.single().startMs)
        assertTrue(LyricParser.parseMusic("[language:bad]\n[0,400]<0,400,0>//").isEmpty)
    }

    @Test fun rejectEmptyResponsesWithoutInventingTimingForMusicText() {
        for (raw in listOf("\u200B", "暂无歌词", "[00:00.0]暂无歌词", "No lyrics found.", "[ar:测试]",
            "<html><body>504</body></html>", "{\"code\":404}", "https://example.invalid/test.lrc", "[00:10]")) {
            assertTrue(raw, LyricParser.parseMusic(raw).isEmpty)
        }
        val text = "甲<br/>乙<br>R&amp;D"
        val plain = LyricParser.parseMusic(text)
        assertFalse(plain.isTimed)
        assertEquals(listOf("甲", "乙", "R&D"), plain.lines.map { it.text })
        assertTrue(plain.rawLrc.isEmpty())
        assertTrue(LyricParser.parseAuto(text).isEmpty)
        val exported = LyricParser.exportMusic(plain, "样本", "测试者", "")
        assertEquals(plain, LyricParser.parseMusic(exported))
        val legacy = LyricParser.parseMusic("[00:00]甲\n[00:00]乙\n[00:00]丙\n[00:00]丁")
        assertFalse(legacy.isTimed)
        assertEquals(4, legacy.lines.size)
    }

    @Test fun missingWordTrackNoticeCannotOverrideValidNeteaseLines() {
        val payload = JSONObject().put("code", 200)
            .put("yrc", JSONObject().put("lyric", "[0,500]暂无歌词"))
            .put("lrc", JSONObject().put("lyric", "[00:01]A&amp;B<br/>[00:03]C"))
            .put("tlyric", JSONObject().put("lyric", "[00:01]译文"))
        val rows = NeteaseProvider.parseLyrics(payload).lines
        assertEquals(listOf("A&B", "C"), rows.map { it.text })
        assertEquals("译文", rows.first().translation)
    }

    @Test fun subtitleLineWrapIsNotConfusedWithBilingualCaption() {
        val raw = "WEBVTT\n\n00:01.000 --> 00:02.500\n样本\nTest\n\n00:03.000 --> 00:04.000\nRow\nTwo"
        val rows = LyricParser.parseMusic(raw).lines
        assertEquals(listOf("Test", "Row Two"), rows.map { it.text })
        assertEquals(listOf("样本", ""), rows.map { it.translation })
    }

    @Test fun splitSubtitlesAreOwnedOnceAndNeverReplaceExistingCaption() {
        val main = listOf(LyricLine(1000, 1300, "a", "已有"), LyricLine(1300, 3000, "b"), LyricLine(3000, 5000, "c"))
        val captions = listOf(LyricLine(2400, 2900, "乙二"), LyricLine(1280, 2300, "乙一"), LyricLine(1000, 1300, "甲"))
        val rows = LyricParser.mergeBilingualTimedLines(main, captions)
        assertEquals(listOf("已有", "乙一 乙二", ""), rows.map { it.translation })
        assertEquals(main.map { it.startMs }, rows.map { it.startMs })
    }

    @Test fun adjacentFilesUseTheSameEncodingDetectionAsImports() {
        val file = File.createTempFile("mock-lyric", ".lrc")
        try {
            for (encoding in listOf(Charsets.UTF_8, Charsets.UTF_16, charset("GB18030"))) {
                file.writeText("[00:01]测试文本", encoding)
                assertEquals("测试文本", LocalMusicScanner.readSidecar(file)?.lines?.single()?.text)
            }
            file.writeText("正文一\n正文二")
            assertEquals(false, LocalMusicScanner.readSidecar(file)?.isTimed)
        } finally {
            file.delete()
        }
    }
}
