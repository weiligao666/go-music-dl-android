package com.gomusicdl.android

import com.gomusicdl.android.data.LocalAudioSearch
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.data.selectedLocalAudio
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAudioSearchTest {
    private val first = Song(
        id = "ms_1", name = "海风", artist = "River", album = "夏日合辑",
        source = MusicSource.LOCAL.id, isLocal = true,
        extra = LocalMusicScanner.fileExtras("track-02.FLAC", relativePath = "Music/Live/", mimeType = "audio/flac"),
    )
    private val second = first.copy(
        id = "ms_2", name = "雨声", artist = "Stone",
        extra = LocalMusicScanner.fileExtras("track-01.mp3"),
    )
    private val third = first.copy(
        id = "file_3", name = "夜风", album = "独奏",
        extra = mapOf("file_path" to "/Music/private/take-07.m4a"),
    )
    private val library = listOf(first, second, third)
    private val search = LocalAudioSearch(library)

    @Test
    fun wordsCanMatchDifferentFieldsWithCaseAndWhitespaceDifferences() {
        assertEquals(listOf(first), search.filter("  夏日　RIVER  海\t02.flac "))
        assertEquals(listOf(first, second), search.filter("合辑"))
        assertEquals(listOf(third), search.filter("take-07"))
        assertTrue(search.filter("private").isEmpty())
        assertTrue(search.filter("River 雨声").isEmpty())
    }

    @Test
    fun searchPreservesQueueOrderAndClearingRestoresTheUnfilteredLibrary() {
        assertEquals(listOf(first, third), search.filter("风"))
        assertSame(library, search.filter("  \t　"))
        assertSame(library, search.filter(""))
        assertTrue(LocalAudioSearch(emptyList()).filter("any").isEmpty())
    }

    @Test
    fun batchSelectionNeverIncludesHiddenOrRemovedFiles() {
        val all = library.mapTo(hashSetOf()) { it.uniqueKey }
        val visible = search.filter("River")
        assertEquals(listOf(first, third), selectedLocalAudio(visible, all))
        assertEquals(listOf(third), selectedLocalAudio(visible, setOf(second.uniqueKey, third.uniqueKey)))
        assertTrue(selectedLocalAudio(search.filter("空结果"), all).isEmpty())
        assertTrue(selectedLocalAudio(listOf(first), setOf(second.uniqueKey)).isEmpty())
    }

    @Test
    fun privateFilesWithTheSameNameRemainIndependentlySelectable() {
        val music = first.copy(id = LocalMusicScanner.privateFileId("A.mp3", inDownloads = false))
        val downloads = first.copy(id = LocalMusicScanner.privateFileId("A.mp3", inDownloads = true))
        assertEquals("file_A.mp3", music.id)
        assertNotEquals(music.uniqueKey, downloads.uniqueKey)
        assertEquals(listOf(downloads), selectedLocalAudio(listOf(music, downloads), setOf(downloads.uniqueKey)))
    }

    @Test
    fun publicMetadataUsesRelativePathsAndDoesNotInventAbsolutePaths() {
        assertEquals("track-02.FLAC", first.extra["display_name"])
        assertEquals("Music/Live/", first.extra["relative_path"])
        assertEquals("audio/flac", first.extra["mime_type"])
        assertFalse(first.extra.containsKey("file_path"))
        assertFalse(second.extra.containsKey("relative_path"))
    }

    @Test
    fun usesMeasuredBitrateBeforeEstimatingFromMilliseconds() {
        assertEquals(320, LocalMusicScanner.bitrateKbps(320_000, 24_000, 1500))
        assertEquals(128, LocalMusicScanner.bitrateKbps(0, 24_000, 1500))
        assertEquals(0, LocalMusicScanner.bitrateKbps(0, 24_000, 0))
        assertEquals(0, LocalMusicScanner.bitrateKbps(0, 0, 1500))
    }
}
