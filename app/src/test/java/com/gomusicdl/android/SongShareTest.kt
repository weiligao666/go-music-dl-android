package com.gomusicdl.android

import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.components.SongShareInfo
import com.gomusicdl.android.ui.components.SongShareTarget
import org.junit.Assert.*
import org.junit.Test

class SongShareTest {
    private val song = Song(
        "123", "星河漫游", "甲 / 乙", source = "netease", duration = 222,
        url = "https://stream.invalid/private", link = "https://redirect.invalid/private",
        cover = "https://cover.invalid/private", localUri = "content://private",
        extra = mapOf("cookie" to "private", "file_path" to "/sdcard/private"),
    )

    @Test fun publicTextOnlyContainsDisplayFieldsAndPublicPage() {
        val info = SongShareInfo.from(song)
        assertEquals("《星河漫游》 · 甲 / 乙\nhttps://music.163.com/#/song?id=123", info.text)
        assertEquals("03:42", info.duration)
        assertFalse(info.toString().contains("private"))
        assertFalse(SongShareTarget.WECHAT.needsImage(info))
        assertFalse(SongShareTarget.QQ.needsImage(info))
        assertTrue(SongShareTarget.MOMENTS.needsImage(info))
        assertTrue(SongShareTarget.QZONE.needsImage(info))
    }

    @Test fun localAndPrivateFeedsDoNotAdvertiseAnyLink() {
        listOf(song.copy(isLocal = true), song.copy(source = "local"), song.copy(source = "podcast"),
            song.copy(source = "invalid"), song.copy(id = "123&token=private")).forEach {
            val info = SongShareInfo.from(it)
            assertNull(info.url)
            assertEquals("《星河漫游》 · 甲 / 乙", info.text)
            assertTrue(SongShareTarget.entries.all { target -> target.needsImage(info) })
        }
    }

    @Test fun scrubImportedPathsAndUnsafeMetadata() {
        for (title in listOf("/sdcard/private", "file:///private", "C:\\private", "name\nhttps://private",
            "name Cookie: private", "access_token=private", "content://private")) {
            val info = SongShareInfo.from(song.copy(isLocal = true, name = title, artist = title))
            assertFalse(info.text.contains("private"))
        }
        assertEquals("甲 乙", SongShareInfo.from(song.copy(artist = " 甲\n乙 \t")).artist)
        val title = SongShareInfo.from(song.copy(name = "🎵".repeat(120))).title
        assertEquals(100, title.codePointCount(0, title.length))
        assertTrue(title.endsWith("…"))
    }

    @Test fun jooxRetainsVerifiedRegionAndDropsUnrelatedParameters() {
        val track = song.copy(source = "joox", id = "a+b=", link = "https://www.joox.com/my/single/a%2Bb%3D?token=private")
        assertEquals("https://www.joox.com/my/single/a%2Bb%3D", SongShareInfo.from(track).url)
        assertEquals("https://www.joox.com/th/single/a%2Bb%3D", SongShareInfo.from(track.copy(extra = mapOf("country" to "TH"))).url)
        listOf("https://www.joox.com/my/single/other", "https://evil.joox.com/my/single/a+b=").forEach {
            assertEquals("https://www.joox.com/hk/single/a%2Bb%3D", SongShareInfo.from(track.copy(link = it)).url)
        }
    }

    @Test fun feedAndFriendsCannotBeConfused() {
        val wx = "com.tencent.mm"
        val qq = "com.tencent.mobileqq"
        assertTrue(SongShareTarget.MOMENTS.matches(wx, "ShareToTimeLineUI", "微信"))
        assertFalse(SongShareTarget.WECHAT.matches(wx, "ShareToTimeLineUI", "朋友圈"))
        assertTrue(SongShareTarget.WECHAT.matches(wx, "ShareImgUI", "微信"))
        assertFalse(SongShareTarget.MOMENTS.matches(wx, "ShareImgUI", "发送给朋友"))
        assertTrue(SongShareTarget.QQ.matches(qq, "JumpActivity", "QQ"))
        assertFalse(SongShareTarget.QZONE.matches(qq, "JumpActivity", "QQ"))
        assertTrue(SongShareTarget.QZONE.matches(qq, "Open", "发表到QQ空间"))
        assertFalse(SongShareTarget.QQ.matches(qq, "JumpActivity", "发表说说"))
        assertFalse(SongShareTarget.QZONE.matches("unrelated", "QZone", "QQ空间"))
    }
}
