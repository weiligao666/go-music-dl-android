package com.gomusicdl.android

import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.components.audioCopyName
import com.gomusicdl.android.ui.components.scannedCopySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SaveAudioCopyTest {
    private val local = Song(
        id = "ms_42", name = "Test", artist = "Demo", source = MusicSource.LOCAL.id,
        isLocal = true, localUri = "content://media/external/audio/media/42",
        extra = mapOf("display_name" to "Track.v2.flac"),
    )

    @Test
    fun onlyUsesTheScannedObjectAndIgnoresImportedMetadata() {
        val imported = local.copy(
            extra = mapOf("file_path" to "/other/secret.mp3", "display_name" to "other.mp3"),
            url = "https://example.invalid/file.mp3?signature=hidden",
        )
        assertNull(scannedCopySource(imported, emptyList()))
        assertSame(local, scannedCopySource(imported, listOf(local)))
        assertNull(scannedCopySource(local.copy(id = "ms_1"), listOf(local)))
        assertNull(scannedCopySource(local.copy(isLocal = false), listOf(local)))
    }

    @Test
    fun refusesNonAudioProvidersAndSignedAddresses() {
        for (uri in listOf(
            "https://example.invalid/file.mp3?signature=hidden",
            "content://media/external/images/media/42",
            "content://media/external/audio/media/42?signature=hidden",
            "content://other/external/audio/media/42",
            "content://media/external/audio/media/43",
            "file:///other/secret.mp3",
        )) {
            val invalid = local.copy(localUri = uri)
            assertNull(scannedCopySource(invalid, listOf(invalid)))
        }
    }

    @Test
    fun privateFolderCandidatesRequireAScannedAudioLeafName() {
        val file = local.copy(id = "file_Download/Track.v2.flac", localUri = "file:///app/Download/GoMusicDL/Track.v2.flac")
        assertSame(file, scannedCopySource(file, listOf(file)))
        for (name in listOf("../other.mp3", "nested/other.mp3", "other.txt", "file\\x.wav", "")) {
            val invalid = file.copy(id = "file_$name", extra = mapOf("display_name" to name))
            assertNull(scannedCopySource(invalid, listOf(invalid)))
        }
    }

    @Test
    fun copyNameKeepsTheActualExtension() {
        assertEquals("Track.v2 - 副本.flac", audioCopyName("Track.v2.flac"))
        assertEquals("录音 - 副本", audioCopyName("录音"))
    }
}
