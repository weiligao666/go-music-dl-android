package com.gomusicdl.android

import com.gomusicdl.android.model.PlaylistSortOrder
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class PlaylistSorterTest {

    private fun song(
        id: String,
        name: String,
        artist: String = "Artist",
        album: String = "",
        duration: Int = 180,
        source: String = "netease",
    ) = Song(
        id = id,
        name = name,
        artist = artist,
        album = album,
        duration = duration,
        source = source,
    )

    @Test
    fun sortsByNameArtistAlbumDurationSourceAndReverse() {
        val s1 = song("1", "晴天", artist = "周杰伦", album = "叶惠美", duration = 269, source = "qq")
        val s2 = song("2", "爱在西元前", artist = "周杰伦", album = "范特西", duration = 234, source = "netease")
        val s3 = song("3", "Blue", artist = "", album = "", duration = 0, source = "kugou")
        val s4 = song("4", "夜曲", artist = "阿杜", album = "十一月的萧邦", duration = 226, source = "netease")
        val list = listOf(s1, s2, s3, s4)

        // Name asc (Blue -> 爱 -> 晴 -> 夜 in Chinese Pinyin locale)
        val byNameAsc = PlaylistSorter.sort(list, PlaylistSortOrder.NAME_ASC).map { it.id }
        assertEquals(listOf("3", "2", "1", "4"), byNameAsc)

        // Name desc
        val byNameDesc = PlaylistSorter.sort(list, PlaylistSortOrder.NAME_DESC).map { it.id }
        assertEquals(listOf("4", "1", "2", "3"), byNameDesc)

        // Artist asc (blank artist goes last)
        val byArtist = PlaylistSorter.sort(list, PlaylistSortOrder.ARTIST_ASC).map { it.id }
        assertEquals("3", byArtist.last())
        assertEquals("4", byArtist.first())

        // Duration asc (unknown 0 goes last)
        val byDurAsc = PlaylistSorter.sort(list, PlaylistSortOrder.DURATION_ASC).map { it.id }
        assertEquals(listOf("4", "2", "1", "3"), byDurAsc)

        // Duration desc (unknown 0 still goes last)
        val byDurDesc = PlaylistSorter.sort(list, PlaylistSortOrder.DURATION_DESC).map { it.id }
        assertEquals(listOf("1", "2", "4", "3"), byDurDesc)

        // Reverse
        assertEquals(listOf("4", "3", "2", "1"), PlaylistSorter.sort(list, PlaylistSortOrder.REVERSE).map { it.id })

        // Deterministic shuffle changes order
        val shuffled = PlaylistSorter.sort(list, PlaylistSortOrder.SHUFFLE, Random(42)).map { it.id }
        assertEquals(list.map { it.id }.toSet(), shuffled.toSet())
        assertNotEquals(list.map { it.id }, shuffled)
    }

    @Test
    fun movesItemsAndGeneratesStableUniqueRowKeys() {
        val a = song("a", "A")
        val b = song("b", "B")
        val c = song("c", "C")
        val list = listOf(a, b, c)

        assertEquals(listOf(b, a, c), PlaylistSorter.moveItem(list, 0, 1))
        assertEquals(listOf(c, a, b), PlaylistSorter.moveToTop(list, 2))
        assertEquals(list, PlaylistSorter.moveItem(list, -1, 1))
        assertEquals(list, PlaylistSorter.moveItem(list, 1, 1))

        val dupKeys = PlaylistSorter.stableRowKeys(listOf(a, b, a))
        assertEquals(listOf("netease::a#1", "netease::b#1", "netease::a#2"), dupKeys)
    }
}
