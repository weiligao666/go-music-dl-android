package com.gomusicdl.android

import com.gomusicdl.android.data.LocalAudioDeleter
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.prunePlaybackQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalAudioDeletionTest {

    private fun localSong(
        id: String,
        name: String,
        size: Long = 0L,
        localUri: String = "content://media/external/audio/media/$id",
        extra: Map<String, String> = emptyMap(),
    ) = Song(
        id = id,
        name = name,
        artist = "测试歌手",
        source = MusicSource.LOCAL.id,
        size = size,
        isLocal = true,
        localUri = localUri,
        extra = extra,
    )

    @Test
    fun formatFileSize_formatsKbMbGb() {
        assertEquals("", LocalAudioDeleter.formatFileSize(0L))
        assertEquals("1 KB", LocalAudioDeleter.formatFileSize(512L))
        assertEquals("512 KB", LocalAudioDeleter.formatFileSize(512L * 1024L))
        assertEquals("12.5 MB", LocalAudioDeleter.formatFileSize((12.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", LocalAudioDeleter.formatFileSize((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun buildDeleteConfirmMessage_handlesSingleAndBatch() {
        val single = localSong(
            id = "ms_1",
            name = "譬如我",
            size = 4L * 1024 * 1024,
            extra = mapOf("display_name" to "譬如我.flac"),
        )
        val singleMsg = LocalAudioDeleter.buildDeleteConfirmMessage(listOf(single))
        assertTrue(singleMsg.contains("譬如我"))
        assertTrue(singleMsg.contains("譬如我.flac"))
        assertTrue(singleMsg.contains("4.0 MB"))

        val batch = listOf(
            single,
            localSong(id = "ms_2", name = "失控", size = 6L * 1024 * 1024),
        )
        val batchMsg = LocalAudioDeleter.buildDeleteConfirmMessage(batch)
        assertTrue(batchMsg.contains("2 个本地音频"))
        assertTrue(batchMsg.contains("10.0 MB"))
    }

    @Test
    fun buildDeleteResultToast_coversAllOutcomes() {
        val s1 = localSong("ms_1", "譬如我")
        val s2 = localSong("ms_2", "失控")
        assertEquals("已删除「譬如我」", LocalAudioDeleter.buildDeleteResultToast(listOf(s1)))
        assertEquals("已删除 2 个本地音频", LocalAudioDeleter.buildDeleteResultToast(listOf(s1, s2)))
        assertEquals("已取消删除", LocalAudioDeleter.buildDeleteResultToast(emptyList(), cancelledCount = 2))
        assertEquals(
            "已删除 1 个，其余 2 个已取消",
            LocalAudioDeleter.buildDeleteResultToast(listOf(s1), cancelledCount = 2),
        )
        assertEquals(
            "已删除 1 个，1 个删除失败",
            LocalAudioDeleter.buildDeleteResultToast(listOf(s1), failedCount = 1),
        )
        assertEquals(
            "删除本地音频失败，请检查文件权限",
            LocalAudioDeleter.buildDeleteResultToast(emptyList(), failedCount = 1),
        )
    }

    @Test
    fun deleteDirectFileAndAdjacentLrc_removesAudioAndSidecar() {
        val dir = Files.createTempDirectory("gomusic-del-test").toFile()
        try {
            val audio = File(dir, "Artist - Song.flac").apply { writeText("audio-bytes") }
            val lrc = File(dir, "Artist - Song.lrc").apply { writeText("[00:01.00]hello") }
            val other = File(dir, "Other.mp3").apply { writeText("keep") }

            val ok = LocalAudioDeleter.deleteDirectFileAndAdjacentLrc(
                localUri = audio.toURI().toString(),
                explicitFilePath = audio.absolutePath,
            )
            assertTrue(ok)
            assertFalse(audio.exists())
            assertFalse(lrc.exists())
            assertTrue(other.exists())

            assertNull(LocalAudioDeleter.resolveDirectFile("content://media/external/audio/media/42", ""))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun prunePlaybackQueue_updatesIndexAndCurrentSongAccurately() {
        val s1 = localSong("ms_1", "A")
        val s2 = localSong("ms_2", "B")
        val s3 = localSong("ms_3", "C")
        val queue = listOf(s1, s2, s3)

        // Removing a track before current shifts currentIndex left without stopping current playback.
        val removeBefore = prunePlaybackQueue(queue, currentIndex = 1, currentSong = s2, removeKeys = setOf(s1.uniqueKey))
        assertEquals(listOf(s2, s3), removeBefore.queue)
        assertEquals(0, removeBefore.currentIndex)
        assertEquals(s2, removeBefore.currentSong)
        assertFalse(removeBefore.currentSongRemoved)
        assertEquals(1, removeBefore.removedCount)

        // Removing the current track selects the next surviving track and marks currentSongRemoved.
        val removeCurrent = prunePlaybackQueue(queue, currentIndex = 1, currentSong = s2, removeKeys = setOf(s2.uniqueKey))
        assertEquals(listOf(s1, s3), removeCurrent.queue)
        assertEquals(1, removeCurrent.currentIndex)
        assertEquals(s3, removeCurrent.currentSong)
        assertTrue(removeCurrent.currentSongRemoved)

        // Removing all tracks empties the queue cleanly.
        val removeAll = prunePlaybackQueue(
            queue,
            currentIndex = 0,
            currentSong = s1,
            removeKeys = setOf(s1.uniqueKey, s2.uniqueKey, s3.uniqueKey),
        )
        assertTrue(removeAll.queue.isEmpty())
        assertEquals(-1, removeAll.currentIndex)
        assertNull(removeAll.currentSong)
        assertTrue(removeAll.currentSongRemoved)
        assertEquals(3, removeAll.removedCount)
    }
}
