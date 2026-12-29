package com.gomusicdl.android

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.MusicProvider
import com.gomusicdl.android.engine.SourceCircuitBreaker
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricFallbackTest {
    private val track = Song("a", "星图 7", "林舟", duration = 200, source = "qq")
    private val match = track.copy(id = "b", source = "kuwo")
    private val timed = ParsedLyrics(listOf(LyricLine(100, 500, "timed fixture")))
    private val plain = ParsedLyrics(listOf(LyricLine(0, 0, "plain fixture")), isTimed = false)
    private val blank = ParsedLyrics(listOf(LyricLine(0, 500, " \t\u3000\uFEFF\u200B")))

    private class Fake(
        override val source: MusicSource,
        private val rows: List<Song> = emptyList(),
        private val fetch: (Song) -> ParsedLyrics,
    ) : MusicProvider {
        val fetched = mutableListOf<String>()
        var searches = 0

        override fun searchSongs(keyword: String, limit: Int, page: Int): List<Song> {
            searches++
            return rows.take(limit)
        }

        override fun getLyrics(song: Song): ParsedLyrics {
            fetched += song.id
            return fetch(song)
        }
    }

    private fun engine(vararg sources: Fake) = MusicAggregator(SourceCircuitBreaker(), sources.associateBy { it.source })

    @Test
    fun allMusicSourcesRecoverFromPlaceholderWithoutConfusingLyricsAndPlayback() = runBlocking {
        val missing = ParsedLyrics(listOf(LyricLine(0, 4000, "暂无歌词")))
        val sources = MusicSource.entries.filter { it != MusicSource.PODCAST }
        for (src in sources) {
            val alt = if (src == MusicSource.QQ) MusicSource.NETEASE else MusicSource.QQ
            val original = Fake(src) { missing }
            val other = Fake(alt, listOf(match.copy(source = alt.id))) { timed }
            val engine = engine(original, other)
            val song = track.copy(source = src.id)
            assertTrue(engine.getLyricsExact(song).isEmpty)
            assertEquals(src.id, timed, engine.getLyrics(song))
            assertEquals(listOf("b"), other.fetched)
        }
    }

    @Test
    fun bilibiliUsesExplicitSongCreditsAndDoesNotDropVersionOrDuration() = runBlocking {
        val source = track.copy(source = "bilibili", name = "【官方MV】林舟 - 星图 7", artist = "视频上传者")
        val other = Fake(MusicSource.KUWO, listOf(match)) { timed }
        val engine = engine(other)
        assertEquals(timed, engine.getLyrics(source))
        assertEquals(timed, engine.getLyrics(source.copy(name = "林舟《星图 7》【歌词版】")))
        for (invalid in listOf(source.copy(name = "林舟 - 星图 7 (Live)"), source.copy(duration = 211),
            source.copy(name = "星图 7"), source.copy(name = "【翻唱】林舟 - 星图 7"))) {
            assertTrue(engine.getLyrics(invalid).isEmpty)
        }
        assertEquals(2, other.fetched.size)
    }

    @Test
    fun retriesOnlyTheNextDistinctStrictMatchWithoutSearchingAgain() = runBlocking {
        val rows = listOf(
            match.copy(id = "live", name = "星图 7 (Live)"), match.copy(id = "other", artist = "乙"),
            match.copy(id = "far", duration = 204), match.copy(id = "c", duration = 202), match, match,
        )
        for (miss in listOf(ParsedLyrics(), blank, plain)) {
            val original = Fake(MusicSource.QQ) { blank }
            val provider = Fake(MusicSource.KUWO, rows) { if (it.id == "c") timed else miss }
            assertEquals(timed, engine(original, provider).getLyrics(track))
            assertEquals(listOf("a"), original.fetched)
            assertEquals(0, original.searches)
            assertEquals(listOf("b", "c"), provider.fetched)
            assertEquals(1, provider.searches)
        }
    }

    @Test
    fun limitsAttemptsAndRetainsTheBestPlainText() = runBlocking {
        val rows = listOf(match, match.copy(id = "c"), match.copy(id = "d"))
        val provider = Fake(MusicSource.KUWO, rows) { if (it.id == "b") plain else blank }
        assertEquals(plain, engine(provider).getLyrics(track))
        assertEquals(listOf("b", "c"), provider.fetched)

        val original = Fake(MusicSource.QQ) { plain }
        val other = Fake(MusicSource.KUWO, rows) { timed.copy(isTimed = false) }
        assertEquals(plain, engine(original, other).getLyrics(track))
        val synced = Fake(MusicSource.KUWO, rows) { timed }
        assertEquals(timed, engine(original, synced).getLyrics(track))
        assertEquals(listOf("b"), synced.fetched)
    }

    @Test
    fun manualPodcastAndExplicitInstrumentalResultsNeverTriggerVocalLookup() = runBlocking {
        val other = Fake(MusicSource.KUWO, listOf(match)) { timed }
        val exact = engine(Fake(MusicSource.QQ) { blank }, other)
        assertTrue(exact.getLyricsExact(track).isEmpty)
        val podcast = engine(Fake(MusicSource.PODCAST) { plain }, other)
        assertEquals(plain, podcast.getLyrics(track.copy(source = "podcast")))
        for (text in listOf("纯音乐，请欣赏", "此歌曲为没有填词的纯音乐，请您欣赏", "Instrumental")) {
            val notice = ParsedLyrics(listOf(LyricLine(0, 0, text)), isTimed = false)
            assertEquals(notice, engine(Fake(MusicSource.QQ) { notice }, other).getLyrics(track))
        }
        assertEquals(0, other.searches)
    }

    @Test
    fun instrumentalNoticeIsNotAnUpgradeForRealPlainText() = runBlocking {
        val notice = ParsedLyrics(listOf(LyricLine(0, 100, "纯音乐，请欣赏")))
        val other = Fake(MusicSource.KUWO, listOf(match, match.copy(id = "c"))) { notice }
        assertEquals(plain, engine(Fake(MusicSource.QQ) { plain }, other).getLyrics(track))
        assertEquals(listOf("b"), other.fetched)
        assertEquals(notice, engine(other).getLyrics(track))
    }

    @Test
    fun deadlineKeepsPartialLyricsEvenDuringAnotherFetch() = runTest {
        val wave = listOf(MusicSource.NETEASE, MusicSource.KUWO)
        var slowCompleted = false
        val result = MusicAggregator.findLyricFallback(wave, ParsedLyrics()) { source, report ->
            if (source == MusicSource.KUWO) report(plain)
            delay(20_000)
            slowCompleted = true
        }
        assertEquals(plain, result)
        assertFalse(slowCompleted)
    }

    @Test
    fun timedResultCancelsTheSlowerPeerAndSkipsLaterWaves() = runTest {
        var slowCompleted = false
        val visited = mutableListOf<MusicSource>()
        val result = MusicAggregator.findLyricFallback(MusicAggregator.LYRIC_PROVIDERS, plain) { source, report ->
            visited += source
            if (source == MusicSource.KUWO) report(timed) else {
                delay(5_000)
                slowCompleted = true
            }
        }
        assertEquals(timed, result)
        assertFalse(slowCompleted)
        assertEquals(listOf(MusicSource.NETEASE, MusicSource.KUWO), visited)
    }

    @Test(expected = CancellationException::class)
    fun providerCancellationIsNotTreatedAsAnEmptyResponse() = runBlocking<Unit> {
        val provider = Fake(MusicSource.KUWO, listOf(match, match.copy(id = "c"))) {
            if (it.id == "b") plain else throw CancellationException("cancelled")
        }
        engine(provider).getLyrics(track)
    }

    @Test
    fun skipsIncorrectFirstResultsAndOnlyAcceptsExactTitleAndArtistTokens() {
        val invalid = listOf(
            match.copy(name = "星图 70"),
            match.copy(artist = "小林舟"),
            match.copy(artist = ""),
            match.copy(duration = 220),
        )
        assertNull(MusicAggregator.selectLyricFallbackCandidate(track, invalid))
        assertEquals(match, MusicAggregator.selectLyricFallbackCandidate(track, invalid + match))
        assertNull(MusicAggregator.selectLyricFallbackCandidate(track.copy(artist = ""), listOf(match)))
        assertNull(MusicAggregator.selectLyricFallbackCandidate(track.copy(name = ""), listOf(match)))
    }

    @Test
    fun checksVersionInBothDirectionsBeforeRemovingBrackets() {
        for (tag in listOf("Ｌｉｖｅ", "翻唱", "DJ", "混音", "伴奏", "加速版", "片段", "串烧")) {
            val variant = match.copy(name = "星图 7（$tag）")
            assertNull(MusicAggregator.selectLyricFallbackCandidate(track, listOf(variant)))
            assertNull(MusicAggregator.selectLyricFallbackCandidate(variant, listOf(track)))
        }
        val live = track.copy(name = "星图 7 (Live)")
        val sameVersion = match.copy(name = "星图７［现场版］")
        assertEquals(sameVersion, MusicAggregator.selectLyricFallbackCandidate(live, listOf(match, sameVersion)))
    }

    @Test
    fun handlesFullWidthCharactersAndReorderedCollaborators() {
        val duet = track.copy(artist = "林舟／祁雨", name = "星图７（电影主题曲）")
        val complete = match.copy(artist = "祁雨 & 林舟")
        assertEquals(match, MusicAggregator.selectLyricFallbackCandidate(duet, listOf(match)))
        assertEquals(complete, MusicAggregator.selectLyricFallbackCandidate(duet, listOf(match, complete)))
    }

    @Test
    fun acceptsThreeSecondsButRejectsLargerDifferencesAndPrefersKnownClosestTime() {
        val unknown = match.copy(duration = 0)
        val near = match.copy(duration = 197)
        val closer = match.copy(duration = 201)
        assertNull(MusicAggregator.selectLyricFallbackCandidate(track, listOf(match.copy(duration = 204))))
        assertEquals(near, MusicAggregator.selectLyricFallbackCandidate(track, listOf(unknown, near)))
        assertEquals(closer, MusicAggregator.selectLyricFallbackCandidate(track, listOf(near, unknown, closer)))
        assertEquals(unknown, MusicAggregator.selectLyricFallbackCandidate(track, listOf(unknown)))
    }
}
