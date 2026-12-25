package com.gomusicdl.android

import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.movePlaybackQueueItem
import com.gomusicdl.android.player.sortPlaybackQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class PlaybackQueueSortingTest {

    private fun song(
        id: String,
        name: String,
        artist: String = "Singer",
        duration: Int = 200,
    ) = Song(
        id = id,
        name = name,
        artist = artist,
        duration = duration,
        source = MusicSource.LOCAL.id,
        isLocal = true,
    )

    @Test
    fun movePlaybackQueueItem_tracksCurrentIndexAcrossAllDirections() {
        val a = song("1", "Alpha")
        val b = song("2", "Beta")
        val c = song("3", "Gamma")
        val d = song("4", "Delta")
        val original = listOf(a, b, c, d)

        // Move item before current to after current: current shifts left by 1
        val r1 = movePlaybackQueueItem(original, currentIndex = 1, fromIndex = 0, toIndex = 2)
        assertEquals(listOf(b, c, a, d), r1.queue)
        assertEquals(0, r1.currentIndex)
        assertSame(b, r1.queue[r1.currentIndex])

        // Move current item itself to the end
        val r2 = movePlaybackQueueItem(original, currentIndex = 1, fromIndex = 1, toIndex = 3)
        assertEquals(listOf(a, c, d, b), r2.queue)
        assertEquals(3, r2.currentIndex)
        assertSame(b, r2.queue[r2.currentIndex])

        // Move item after current to top: current shifts right by 1
        val r3 = movePlaybackQueueItem(original, currentIndex = 1, fromIndex = 3, toIndex = 0)
        assertEquals(listOf(d, a, b, c), r3.queue)
        assertEquals(2, r3.currentIndex)
        assertSame(b, r3.queue[r3.currentIndex])

        // Move items both after current: current index unchanged
        val r4 = movePlaybackQueueItem(original, currentIndex = 1, fromIndex = 3, toIndex = 2)
        assertEquals(listOf(a, b, d, c), r4.queue)
        assertEquals(1, r4.currentIndex)
        assertSame(b, r4.queue[r4.currentIndex])

        // Original playlist list remains completely untouched
        assertEquals(listOf(a, b, c, d), original)
    }

    @Test
    fun sortPlaybackQueue_preservesActiveSongAndDoesNotMutateOriginalList() {
        val s1 = song("1", "Charlie", artist = "Zoe", duration = 240)
        val s2 = song("2", "Alpha", artist = "Amy", duration = 180)
        val s3 = song("3", "Bravo", artist = "Bob", duration = 300)
        val playlistSnapshot = listOf(s1, s2, s3)

        // Sort by name A->Z while s1 ("Charlie") is playing at index 0
        val byName = sortPlaybackQueue(playlistSnapshot, currentIndex = 0, order = PlaylistSortOrder.NAME_ASC)
        assertEquals(listOf(s2, s3, s1), byName.queue)
        assertEquals(2, byName.currentIndex)
        assertSame(s1, byName.queue[byName.currentIndex])

        // Sort by duration descending while s2 ("Alpha", 180s) is playing at index 1
        val byDurDesc = sortPlaybackQueue(playlistSnapshot, currentIndex = 1, order = PlaylistSortOrder.DURATION_DESC)
        assertEquals(listOf(s3, s1, s2), byDurDesc.queue)
        assertEquals(2, byDurDesc.currentIndex)
        assertSame(s2, byDurDesc.queue[byDurDesc.currentIndex])

        // Reverse order while s1 is at index 0 -> moves to index 2
        val reversed = sortPlaybackQueue(playlistSnapshot, currentIndex = 0, order = PlaylistSortOrder.REVERSE)
        assertEquals(listOf(s3, s2, s1), reversed.queue)
        assertEquals(2, reversed.currentIndex)
        assertSame(s1, reversed.queue[reversed.currentIndex])

        // Shuffle keeps current song accurately tracked
        val shuffled = sortPlaybackQueue(playlistSnapshot, currentIndex = 2, order = PlaylistSortOrder.SHUFFLE, random = Random(42))
        assertEquals(3, shuffled.queue.size)
        assertSame(s3, shuffled.queue[shuffled.currentIndex])

        // Original list order is never mutated
        assertEquals(listOf(s1, s2, s3), playlistSnapshot)
    }

    @Test
    fun sortPlaybackQueue_tracksExactDuplicateInstanceByReference() {
        val dup1 = song("dup", "SameSong", duration = 100)
        val other = song("other", "OtherSong", duration = 200)
        val dup2 = song("dup", "SameSong", duration = 100)
        val queue = listOf(dup1, other, dup2)

        val reversed = sortPlaybackQueue(queue, currentIndex = 2, order = PlaylistSortOrder.REVERSE)
        assertEquals(0, reversed.currentIndex)
        assertSame(dup2, reversed.queue[reversed.currentIndex])
    }
}
