package com.gomusicdl.android

import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.components.OfficialSongPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialSongPageTest {
    private fun song(source: String, id: String) = Song(
        id = id,
        name = "示例",
        artist = "甲",
        source = source,
        url = "https://media.invalid/sample.mp3?token=private",
        link = "https://wrong.invalid/redirect",
        extra = mapOf("country" to "US", "session" to "private"),
    )

    @Test
    fun buildsPublicPagesOnlyFromTheChosenPlatformAndTrackId() {
        val hash = "0123456789abcdef0123456789ABCDEF"
        val cases = listOf(
            song("netease", "123") to "https://music.163.com/#/song?id=123",
            song("qq", "abc123") to "https://y.qq.com/n/ryqq/songDetail/abc123",
            song("kugou", hash) to "https://www.kugou.com/song/#hash=$hash",
            song("kuwo", "42") to "https://www.kuwo.cn/play_detail/42",
            song("migu", "100|2|HQ") to "https://music.migu.cn/v3/music/song/100",
            song("bilibili", "BV1234567890|123") to "https://www.bilibili.com/video/BV1234567890",
            song("soda", "123") to "https://www.qishui.com/track/123",
            song("fivesing", "234|yc") to "https://5sing.kugou.com/yc/234.html",
            song("qianqian", "TS01") to "https://music.91q.com/song/TS01",
            song("jamendo", "45") to "https://www.jamendo.com/track/45",
            song("joox", "A_x+2=") to "https://www.joox.com/hk/single/A_x%2B2%3D",
            song("apple", "12") to "https://music.apple.com/us/song/12",
            song("apple", "12").copy(albumId = "23") to "https://music.apple.com/us/album/23?i=12",
        )
        cases.forEach { (song, expected) ->
            assertEquals(song.source, expected, OfficialSongPage.from(song)?.url)
        }
    }

    @Test
    fun onlyOpensAnApplePodcastEpisodeWhoseIdMatchesAndDropsExtraParameters() {
        val episode = song("podcast", "12")
        val link = "https://podcasts.apple.com/gb/podcast/example/id34?i=12&token=private"
        assertEquals(
            "https://podcasts.apple.com/gb/podcast/id34?i=12",
            OfficialSongPage.from(episode.copy(link = link))?.url,
        )
        assertNull(OfficialSongPage.from(episode.copy(link = link.replace("i=12", "i=13"))))
        assertNull(OfficialSongPage.from(episode.copy(link = link.replace(".com/", ".com.invalid/"))))
        assertNull(OfficialSongPage.from(episode.copy(link = episode.url)))
    }

    @Test
    fun rejectsLocalFilesUnknownSourcesAndInvalidIdentifiers() {
        listOf(
            song("local", "12"),
            song("qq", "abc").copy(isLocal = true),
            song("unknown", "12"),
            song("netease", "123&redirect=abc"),
            song("kuwo", "12/../xyz"),
            song("kugou", "123"),
            song("qq", "a%2Fb"),
            song("fivesing", "12|other"),
            song("migu", "123|2|HQ?token=private"),
            song("apple", "12").copy(extra = mapOf("country" to "us/redirect")),
        ).forEach { assertNull(it.uniqueKey, OfficialSongPage.from(it)) }
    }

    @Test
    fun triesOfficialClientFirstAndStopsWhenHandled() {
        val page = checkNotNull(OfficialSongPage.from(song("qq", "abc")))
        val attempts = mutableListOf<String?>()
        assertTrue(page.launch { attempts.add(it) })
        assertEquals(listOf("com.tencent.qqmusic"), attempts)
        attempts.clear()
        assertTrue(page.launch { attempts.add(it); it == null })
        assertEquals(listOf("com.tencent.qqmusic", null), attempts)
        assertFalse(page.launch { false })
    }
}
