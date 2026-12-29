package com.gomusicdl.android

import com.gomusicdl.android.data.LocalAudioMatch
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackLyricLoader
import com.gomusicdl.android.player.PlaybackLyricSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackLyricLoaderTest {
    private val original = Song("1", "样本", "甲", source = "a")
    private val alternate = original.copy(source = "b")
    private val manual = original.copy(source = "c")
    private val sourceA = PlaybackLyricSource(original.uniqueKey, original)
    private val sourceB = PlaybackLyricSource(original.uniqueKey, alternate)
    private val file = LocalAudioMatch("content://test/1", "/test/1.mp3", "mp3", 120L)
    private val events = mutableListOf<Pair<ParsedLyrics, Boolean>>()

    private fun lyrics(text: String, start: Long = 0L) =
        ParsedLyrics(lines = listOf(LyricLine(start, start + 900L, text)))

    private fun CoroutineScope.loader(
        readLocal: suspend (Song, LocalAudioMatch?) -> ParsedLyrics? = { _, _ -> error("Unexpected local read") },
        fetch: suspend (Song) -> ParsedLyrics = { error("Unexpected online request") },
        fetchExact: suspend (Song) -> ParsedLyrics = { error("Unexpected manual request") },
        translate: suspend (ParsedLyrics, String) -> ParsedLyrics = { _, _ -> error("Unexpected translation") },
    ) = PlaybackLyricLoader(this, readLocal, fetch, fetchExact, translate)

    private fun PlaybackLyricLoader.start(target: PlaybackLyricSource, choice: Song? = null, online: Boolean = true) {
        load(target, choice, online) { result, translating -> events.add(result to translating) }
    }

    @Test
    fun applePreviewDoesNotUseAnUnknownFullSongClockOrAlterManualSelections() = runTest {
        val full = lyrics("完整录音", 13000L)
        val target = sourceA.copy(actualSong = original.copy(source = "apple"))
        val loader = loader(fetch = { full }, fetchExact = { full })
        loader.start(target)
        advanceUntilIdle()
        val shown = events.single().first
        assertFalse(shown.isTimed)
        assertEquals(-1, shown.activeLineIndex(15000))
        assertEquals("完整录音", shown.lines.single().text)
        loader.start(target, manual)
        advanceUntilIdle()
        assertEquals(full, events.last().first)
    }

    @Test
    fun importedTimelineFollowsQueueOwnerAndDoesNotTriggerNetworkOrTranslation() = runTest {
        val imported = lyrics("An imported caption", 2400L)
        val loader = PlaybackLyricLoader(
            this, { _, _ -> error("Unexpected local read") }, { error("Unexpected online fetch") },
            { error("Unexpected manual fetch") }, { _, _ -> error("Unexpected translation") },
            readImported = { key -> assertEquals(original.uniqueKey, key); imported },
        )
        loader.start(sourceB, manual)
        advanceUntilIdle()
        loader.start(sourceA.copy(localMatch = file), online = false)
        advanceUntilIdle()
        assertEquals(listOf(imported to false, imported to false), events)
    }

    @Test
    fun switchingBackToOriginalKeepsOwnerButChangesRecordingAndTimeline() = runTest {
        val a = lyrics("原录音", 400L)
        val b = lyrics("另一录音", 2600L)
        val requests = mutableListOf<Song>()
        val loader = loader(fetch = { song ->
            requests.add(song)
            if (song == original) a else b
        })
        loader.start(sourceB)
        runCurrent()
        assertEquals(sourceB, loader.source)
        loader.start(sourceA)
        advanceUntilIdle()
        assertEquals(sourceA, loader.source)
        assertEquals(listOf(alternate, original), requests)
        assertEquals(listOf(b to false, a to false), events)
    }

    @Test
    fun lateFetchForSameOwnerCannotReplaceNewRecording() = runTest {
        val fresh = lyrics("新版本")
        var oldReturned = false
        val loader = loader(fetch = { song ->
            if (song == alternate) withContext(NonCancellable) {
                delay(100)
                oldReturned = true
                lyrics("旧版本")
            } else fresh
        })
        loader.start(sourceB)
        runCurrent()
        assertTrue(loader.isLoading)
        loader.start(sourceA)
        advanceUntilIdle()
        assertTrue(oldReturned)
        assertFalse(loader.isLoading)
        assertEquals(listOf(fresh to false), events)
    }

    @Test
    fun lateTranslationCannotOverwriteReplacementEvenWithSameOwner() = runTest {
        val english = lyrics("Sample B")
        val fresh = lyrics("新版本")
        var oldReturned = false
        val loader = loader(
            fetch = { if (it == alternate) english else fresh },
            translate = { parsed, key ->
                assertEquals(english, parsed)
                assertEquals(alternate.uniqueKey, key)
                withContext(NonCancellable) {
                    delay(100)
                    oldReturned = true
                    lyrics("旧译文")
                }
            },
        )
        loader.start(sourceB)
        runCurrent()
        assertEquals(listOf(english to true), events)
        loader.start(sourceA)
        advanceUntilIdle()
        assertTrue(oldReturned)
        assertEquals(listOf(english to true, fresh to false), events)
    }

    @Test
    fun matchedFileTakesPriorityEvenWhileOnline() = runTest {
        val local = lyrics("本地时间轴")
        val loader = loader(readLocal = { song, match ->
            assertEquals(alternate, song)
            assertEquals(file, match)
            local
        })
        loader.start(sourceB.copy(localMatch = file))
        advanceUntilIdle()
        assertEquals(listOf(local to false), events)
    }

    @Test
    fun manualSelectionBeatsLocalAndOwnsTranslationCache() = runTest {
        val chosen = lyrics("Manual sample")
        val translated = lyrics("手选译文")
        val loader = loader(
            fetchExact = { assertEquals(manual, it); chosen },
            translate = { parsed, key ->
                assertEquals(chosen, parsed)
                assertEquals(manual.uniqueKey, key)
                translated
            },
        )
        loader.start(sourceB.copy(localMatch = file), choice = manual)
        advanceUntilIdle()
        assertEquals(listOf(chosen to true, translated to false), events)
    }

    @Test
    fun missingManualAndLocalLyricsFallBackToActualRecording() = runTest {
        val calls = mutableListOf<String>()
        val result = lyrics("Recording sample")
        val translated = lyrics("录音译文")
        val loader = loader(
            fetchExact = { calls.add(it.uniqueKey); ParsedLyrics() },
            readLocal = { _, match -> calls.add(checkNotNull(match).uri); ParsedLyrics() },
            fetch = { calls.add(it.uniqueKey); result },
            translate = { _, key ->
                assertEquals(alternate.uniqueKey, key)
                translated
            },
        )
        loader.start(sourceB.copy(localMatch = file), choice = manual)
        advanceUntilIdle()
        assertEquals(listOf(manual.uniqueKey, file.uri, alternate.uniqueKey), calls)
        assertEquals(listOf(result to true, translated to false), events)
    }

    @Test
    fun offlineSkipsManualFetchTranslationAndNetworkFallback() = runTest {
        val english = lyrics("Local sample")
        val localSong = original.copy(isLocal = true)
        val loader = loader(readLocal = { song, match ->
            assertEquals(localSong, song)
            assertEquals(null, match)
            english
        })
        loader.start(sourceA.copy(actualSong = localSong), choice = manual, online = false)
        runCurrent()
        loader.start(sourceB, choice = manual, online = false)
        advanceUntilIdle()
        assertEquals(listOf(english to false, ParsedLyrics() to false), events)
    }
}
