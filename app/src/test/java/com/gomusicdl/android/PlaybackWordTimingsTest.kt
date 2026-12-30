package com.gomusicdl.android

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackLyricLoader
import com.gomusicdl.android.player.PlaybackLyricSource
import com.gomusicdl.android.player.PlaybackWordTimings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackWordTimingsTest {
    private val track = Song("a", "录音样本", "测试甲", duration = 195, source = "qq")
    private val hit = track.copy(id = "same", source = "kuwo")
    private val primary = ParsedLyrics(listOf(
        LyricLine(1_000L, 3_000L, "小窗，", translation = "one", romaji = "a"),
        LyricLine(3_000L, 6_000L, "松柏"),
    ), rawLrc = "unedited source")

    private fun timed(line: LyricLine, source: String = ""): LyricLine = line.copy(
        words = listOf(
            LyricWord(line.startMs + 20, line.startMs + 400, line.text.take(1)),
            LyricWord(line.startMs + 600, line.startMs + 1100, line.text.drop(1)),
        ), wordTimingSource = source,
    )

    private class Fixture(
        override val source: MusicSource,
        val hits: List<Song>,
        val read: (Song) -> ParsedLyrics,
    ) : MusicProvider {
        var searches = 0
        val requests = mutableListOf<String>()
        override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
            searches++
            return hits
        }
        override fun getLyrics(song: Song): ParsedLyrics {
            requests += song.id
            return read(song)
        }
    }

    private fun engine(vararg providers: Fixture) = MusicAggregator(SourceCircuitBreaker(), providers.associateBy { it.source })

    @Test fun searchesOnlyMatchingVersionsTriesSecondIdAndCachesVerifiedClock() = runBlocking {
        val original = Fixture(MusicSource.QQ, emptyList()) { primary }
        val other = Fixture(MusicSource.KUWO, listOf(
            hit.copy(id = "concert", name = "录音样本 (Live)"), hit.copy(id = "guest", artist = "测试乙"),
            hit.copy(id = "long", duration = 199), hit, hit.copy(id = "word", duration = 197),
        )) { song ->
            if (song.id == "same") primary else ParsedLyrics(primary.lines.map { timed(it.copy(translation = "other", romaji = "b")) })
        }
        val aggregator = engine(original, other)
        val raw = aggregator.getLyrics(track)
        assertEquals(primary, raw)
        assertEquals(0, other.searches)
        val expected = primary.copy(lines = primary.lines.map { timed(it, "kuwo") })
        assertEquals(expected, aggregator.matchWordTimings(track, raw))
        assertEquals(expected, aggregator.matchWordTimings(track, raw))
        assertEquals(listOf("same", "word"), other.requests)
        assertEquals(1, other.searches)
        assertEquals(0, original.searches)
        assertEquals(primary, aggregator.getLyricsExact(track))
        assertTrue(raw.lines.all { it.words.isEmpty() })
        aggregator.updateCookie("kuwo", "")
        assertEquals(expected, aggregator.matchWordTimings(track, raw))
        assertEquals(2, other.searches)
    }

    @Test fun complementaryDonorsFillGapsWithoutReplacingNativeRows() = runBlocking {
        val native = timed(LyricLine(7_000, 9_000, "合声"))
        val base = primary.copy(lines = primary.lines + native)
        val left = Fixture(MusicSource.KUWO, listOf(hit)) { base.copy(lines = listOf(timed(base.lines[0]), base.lines[1], native)) }
        val right = Fixture(MusicSource.NETEASE, listOf(hit.copy(source = MusicSource.NETEASE.id))) {
            base.copy(lines = listOf(base.lines[0], timed(base.lines[1]), native))
        }
        val result = engine(left, right).matchWordTimings(track, base)
        assertEquals(listOf("kuwo", "netease", ""), result.lines.map { it.wordTimingSource })
        assertSame(native, result.lines.last())
    }

    @Test fun nativeUntimedInstrumentalAndPodcastsNeverStartARequest() = runBlocking {
        val other = Fixture(MusicSource.KUWO, listOf(hit)) { error("No requests expected") }
        val engine = engine(other)
        for (input in listOf(primary.copy(isTimed = false), ParsedLyrics(),
            ParsedLyrics(listOf(LyricLine(0, 8000, "纯音乐，请欣赏"))),
            ParsedLyrics(listOf(LyricLine(0, 900, "编曲：甲"), timed(primary.lines[0]))),
            primary.copy(lines = primary.lines.map { timed(it) }))) {
            assertSame(input, engine.matchWordTimings(track, input))
        }
        assertSame(primary, engine.matchWordTimings(track.copy(source = "podcast"), primary))
        assertEquals(0, other.searches)
    }

    @Test fun temporaryEstimateIsLabelledAndOnlyVerifiedRowsUpgrade() = runBlocking {
        val results = mutableListOf<ParsedLyrics>()
        val timings = PlaybackWordTimings(flowOf(true), { 3_800L }) { song, raw ->
            assertEquals(track, song)
            assertSame(primary, raw)
            assertTrue(results.single().lines.all { it.simulated })
            raw.copy(lines = listOf(timed(raw.lines.first(), "kuwo"), raw.lines.last()))
        }
        timings.enrich(track, primary, true) { results += it }
        assertEquals(2, results.size)
        val (real, simulated) = results.last().lines
        assertEquals(timed(primary.lines[0], "kuwo"), real)
        assertTrue(simulated.simulated)
        assertEquals(3_800L, simulated.words.last().endMs)
        assertEquals("酷我逐字", LyricHighlightMode.WORD.statusLabel(real))
        assertEquals("自动 · 模拟逐字", LyricHighlightMode.AUTO.statusLabel(simulated))
        assertEquals("模拟逐字", LyricHighlightMode.WORD.statusLabel(simulated))
        assertEquals(LyricHighlightMode.WORD, LyricHighlightMode.AUTO.effectiveFor(simulated))
        for (line in listOf(real, simulated)) {
            assertEquals("逐句", LyricHighlightMode.LINE.statusLabel(line))
            assertEquals(LyricHighlightMode.LINE, LyricHighlightMode.LINE.effectiveFor(line))
        }
    }

    @Test fun offlineOrProviderFailureKeepsAUsableEstimateButNoFakeUntimedTrack() = runBlocking {
        var requests = 0
        val timings = PlaybackWordTimings(flowOf(true), { 0L }) { _, _ -> requests++; error("offline") }
        val results = mutableListOf<ParsedLyrics>()
        for (online in listOf(false, true)) timings.enrich(track, primary, online) { results += it }
        timings.enrich(track, primary.copy(isTimed = false), true) { results += it }
        timings.enrich(track.copy(source = "podcast"), primary, true) { results += it }
        timings.enrich(track, ParsedLyrics(listOf(LyricLine(0, 3000, "纯音乐，请欣赏"))), true) { results += it }
        assertEquals(2, results.size)
        assertEquals(1, requests)
        assertEquals(results.first(), results.last())
        assertTrue(results.first().lines.all { it.simulated })
    }

    @Test fun importedManualAndLocalLyricsKeepTextWithoutTimingNetworkCalls() = runBlocking {
        var requests = 0
        val results = mutableListOf<ParsedLyrics>()
        for (mode in listOf("imported", "local", "manual", "manual-now")) coroutineScope {
            val loader = PlaybackLyricLoader(this, { _, _ -> primary }, { error("unexpected fetch") }, { primary },
                readImported = { primary.takeIf { mode == "imported" } },
                timings = PlaybackWordTimings(flowOf(true), { 0L }) { _, _ -> requests++; primary })
            if (mode == "manual-now") loader.showManual(track, primary) { results += it }
            else loader.load(PlaybackLyricSource(track.uniqueKey, track.copy(isLocal = mode == "local")),
                hit.takeIf { mode == "manual" }, online = true) { result, _ -> results += result }
        }
        assertEquals(0, requests)
        assertEquals(8, results.size)
        for ((raw, display) in results.chunked(2)) {
            assertEquals(primary, raw)
            assertEquals(raw.rawLrc, display.rawLrc)
            assertTrue(display.lines.all { it.simulated && it.words.joinToString("") { w -> w.text } == it.text })
        }
    }

    @Test fun translationAndClockCanFinishInEitherOrder() = runBlocking {
        val raw = ParsedLyrics(listOf(LyricLine(0, 2_000, "test")))
        for (timingFirst in listOf(true, false)) withTimeout(5_000) {
            val gotTiming = CompletableDeferred<Unit>()
            val gotTranslation = CompletableDeferred<Unit>()
            val results = mutableListOf<Pair<ParsedLyrics, Boolean>>()
            coroutineScope {
                val loader = PlaybackLyricLoader(this, { _, _ -> null }, { raw }, { error("manual") },
                    translate = { lyrics, _ ->
                        if (timingFirst) gotTiming.await()
                        lyrics.copy(lines = listOf(lyrics.lines.first().copy(translation = "测试")))
                    }, timings = PlaybackWordTimings(flowOf(true), { 0L }) { _, original ->
                        if (!timingFirst) gotTranslation.await()
                        original.copy(lines = listOf(timed(original.lines.first(), "kuwo")))
                    })
                loader.load(PlaybackLyricSource(track.uniqueKey, track), null, true) { current, translating ->
                    results += current to translating
                    if (!translating) gotTranslation.complete(Unit)
                    if (current.lines.single().wordTimingSource == "kuwo") gotTiming.complete(Unit)
                }
            }
            assertEquals(raw to true, results.first())
            assertFalse(results.last().second)
            assertEquals(timed(raw.lines.single(), "kuwo").copy(translation = "测试"), results.last().first.lines.single())
        }
    }

    @Test fun lineModeDefersWorkAndSwitchingSongsDiscardsLateDonor() = runBlocking {
        val results = mutableListOf<ParsedLyrics>()
        val replacement = primary.copy(lines = listOf(timed(LyricLine(0, 1700, "替换"))))
        withTimeout(5_000) {
            val enabled = MutableStateFlow(false)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val first = CompletableDeferred<Unit>()
            val loader = PlaybackLyricLoader(this, { _, _ -> null }, { if (it == track) primary else replacement },
                { error("manual") }, timings = PlaybackWordTimings(enabled, { 0L }) { _, _ ->
                    started.complete(Unit)
                    withContext(NonCancellable) { withTimeout(3_000) { release.await() } }
                    primary.copy(lines = primary.lines.map { timed(it, "kuwo") })
                })
            loader.load(PlaybackLyricSource(track.uniqueKey, track), null, true) { shown, _ -> results += shown; first.complete(Unit) }
            first.await()
            assertFalse(started.isCompleted)
            assertEquals(listOf(primary), results)
            enabled.value = true
            started.await()
            assertFalse(loader.isLoading)
            assertTrue(results.last().lines.all { it.simulated })
            loader.load(PlaybackLyricSource(track.uniqueKey, hit), null, true) { shown, _ -> results += shown }
            release.complete(Unit)
        }
        assertEquals(3, results.size)
        assertEquals(replacement, results.last())
    }
}
