package com.gomusicdl.android

import com.gomusicdl.android.data.DownloadFiles
import com.gomusicdl.android.data.LibraryDatabase
import com.gomusicdl.android.data.LocalMusicScanner
import com.gomusicdl.android.data.OfflinePlaybackMatcher
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.MediaBrowseTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadPreviewTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val song = Song(id = "7", name = "Test", artist = "A", source = "qq", duration = 236)
    private val sample = DownloadTask(
        id = "sample",
        song = song,
        status = DownloadStatus.COMPLETED_WITH_WARNING,
        savedPath = "Music/GoMusicDL/A - Test.mp3",
        savedUri = "content://media/external_primary/audio/media/42",
        ext = "mp3",
        isPreview = true,
    )
    private val full = sample.copy(
        id = "full",
        savedPath = "Music/GoMusicDL/A - Test [完整版].mp3",
        savedUri = "content://media/external/audio/media/43",
        status = DownloadStatus.COMPLETED,
        isPreview = false,
    )

    @Test
    fun previewFlagSurvivesPersistenceAndOldWarningsAreRecognized() {
        val json = LibraryDatabase.downloadTaskToJson(sample)
        assertTrue(LibraryDatabase.jsonToDownloadTask(json)!!.isPreview)
        json.remove("isPreview")
        json.put("warning", "已自动换源至其他平台；当前为试听片段；WebDAV 上传失败")
        assertTrue(LibraryDatabase.jsonToDownloadTask(json)!!.isPreview)
        json.put("warning", "WebDAV 上传失败")
        assertFalse(LibraryDatabase.jsonToDownloadTask(json)!!.isPreview)
    }

    @Test
    fun sameUriSkippedRowsDoNotReintroduceLegacySamples() {
        val skipped = sample.copy(
            id = "skip", status = DownloadStatus.SKIPPED, isPreview = false,
            savedUri = "content://media/external/audio/media/42",
        )
        val restored = DownloadFiles.markPreviewAliases(listOf(skipped, sample, full))
        assertTrue(restored.first().isPreview)
        assertFalse(restored.last().isPreview)
        val excluded = DownloadFiles.previewUris(restored)
        assertTrue(DownloadFiles.isPreviewUri(skipped.savedUri, excluded))
        assertFalse(DownloadFiles.isPreviewUri(full.savedUri, excluded))
    }

    @Test
    fun automaticMatchingIgnoresExactAndCrossPlatformSamples() {
        val other = song.copy(source = "kuwo", id = "99")
        assertNull(OfflinePlaybackMatcher.findPlayableTaskMatch(song, listOf(sample), exactOnly = true))
        assertNull(OfflinePlaybackMatcher.findPlayableTaskMatch(other, listOf(sample), exactOnly = false))
        val tasks = listOf(sample, full)
        assertEquals(full, OfflinePlaybackMatcher.findPlayableTaskMatch(song, tasks, exactOnly = true))
        assertEquals(full, OfflinePlaybackMatcher.findPlayableTaskMatch(other, tasks, exactOnly = false))
        assertEquals(listOf(full.savedUri), MediaBrowseTree.buildAutoDownloadedSongs(tasks).map { it.localUri })
    }

    @Test
    fun ordinaryFullAndSampleFilesHaveDifferentNamesEvenWithoutHistory() {
        val base = "A - Test"
        val clip = DownloadFiles.outputStem(base, preview = true, tasks = emptyList())
        val ordinary = DownloadFiles.outputStem(base, preview = false, tasks = emptyList())
        assertEquals(base, ordinary)
        assertNotEquals(ordinary, clip)
        assertFalse(clip in DownloadFiles.fullStems(base))
        assertFalse(clip in DownloadFiles.fullStems(clip))
        assertNotEquals(DownloadFiles.partName("same", true), DownloadFiles.partName("same", false))
    }

    @Test
    fun downloadingFullSongPreservesOldSampleAndItsLyrics() {
        val base = "A - Test"
        val complete = DownloadFiles.outputStem(base, preview = false, tasks = listOf(sample))
        assertNotEquals(base, complete)
        assertTrue(complete in DownloadFiles.fullStems(base))
        assertNotEquals(DownloadFiles.outputStem(base, true, listOf(sample)), complete)
    }

    @Test
    fun manualSamplePlaybackUsesIndependentIdentityAndDoesNotClaimFullDuration() {
        val selected = sample.asLocalSong()
        assertTrue(selected.isLocal)
        assertEquals(sample.savedUri, selected.localUri)
        assertEquals("true", selected.extra["is_preview"])
        assertNotEquals(song.uniqueKey, selected.uniqueKey)
        assertEquals(0, selected.duration)
        assertEquals(song.uniqueKey, full.asLocalSong().uniqueKey)
    }

    @Test
    fun scannedSamplesKeepTheirFlagInPublicAndPrivateFolders() {
        val publicFile = LocalMusicScanner.fileExtras("A - Test [试听].mp3")
        assertEquals("true", publicFile["is_preview"])
        val name = "A - Test [试听] (2).m4a"
        val privateFile = LocalMusicScanner.fileExtras(name, "/Music/$name")
        assertEquals("true", privateFile["is_preview"])
        assertEquals(name, privateFile["display_name"])
        assertEquals("/Music/$name", privateFile["file_path"])
        assertNull(LocalMusicScanner.fileExtras("A - Test [完整版].flac")["is_preview"])
        assertNull(LocalMusicScanner.fileExtras("A [试听] - Test.mp3")["is_preview"])
    }

    @Test
    fun unmarkedPartsRestartAndRenewingAnAddressPreservesVerifiedProgress() {
        val part = temporaryFolder.newFile(DownloadFiles.partName("task", false))
        val stream = ResolvedStream(url = "https://example.invalid/old", bitrate = 128, size = 500)
        part.writeText("legacy")
        DownloadFiles.preparePart(part, song, stream)
        assertFalse(part.exists())
        part.writeText("partial")
        DownloadFiles.preparePart(part, song, stream.copy(url = "https://example.invalid/new"))
        assertEquals("partial", part.readText())
        assertFalse(DownloadFiles.markerFor(part).readText().contains("example.invalid"))
    }

    @Test
    fun anotherRecordingOrEncodingCannotAppendToThePreviousPart() {
        val part = temporaryFolder.newFile(DownloadFiles.partName("task", false))
        val stream = ResolvedStream(url = "https://example.invalid/track", ext = "mp3", bitrate = 128, size = 500)
        val alternatives = listOf(
            song.copy(source = "other") to stream,
            song.copy(id = "another") to stream,
            song to stream.copy(ext = "m4a"),
            song to stream.copy(bitrate = 320),
            song to stream.copy(size = 1000),
            song to stream.copy(isPreview = true),
        )
        alternatives.forEach { (nextSong, nextStream) ->
            DownloadFiles.preparePart(part, song, stream)
            part.writeText("partial")
            DownloadFiles.preparePart(part, nextSong, nextStream)
            assertFalse(part.exists())
        }
    }

    @Test
    fun preparingATrialDoesNotTouchTheFullCheckpoint() {
        val fullPart = temporaryFolder.newFile(DownloadFiles.partName("task", false))
        val trialPart = temporaryFolder.newFile(DownloadFiles.partName("task", true))
        val stream = ResolvedStream(url = "https://example.invalid/track", bitrate = 128)
        DownloadFiles.preparePart(fullPart, song, stream)
        fullPart.writeText("full progress")
        DownloadFiles.preparePart(trialPart, song, stream.copy(isPreview = true))
        DownloadFiles.preparePart(fullPart, song, stream)
        assertEquals("full progress", fullPart.readText())
    }
}
