package com.gomusicdl.android

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingMatchTest {
    private val original = Song("a", "星环 17", "林舟", duration = 200, source = "qq")
    private val other = original.copy(id = "b", source = "kuwo")

    private fun expectBoth(target: Song, expected: Song?, vararg candidates: Song) {
        val choices = candidates.toList()
        val message = "${target.name} / ${target.artist} → ${choices.map { it.name to it.artist }}"
        assertEquals(message, expected, MusicAggregator.selectFallbackCandidate(target, choices))
        assertEquals(message, expected, MusicAggregator.selectLyricFallbackCandidate(target, choices))
    }

    @Test
    fun rejectsDifferentRecordingsInBothDirectionsEvenAsOnlyResult() {
        for (label in listOf(
            "Live", "現場版", "演唱会", "Cover", "翻唱", "伴奏版", "纯音乐", "ＫＴＶ",
            "重制版", "重录", "Remastered", "DJ", "Remix", "不插电", "Demo", "Sped Up",
            "降调版", "粤语版", "片段", "串烧", "Radio Edit", "合唱版", "现场版伴奏",
        )) {
            val variant = other.copy(name = "星环 17（$label）")
            expectBoth(original, null, variant)
            expectBoth(variant, null, original)
            expectBoth(original, other, variant, other)
        }
    }

    @Test
    fun distinguishesDetailsWithinTheSameVersionFamily() {
        for ((first, second) in listOf(
            "2019 Live" to "2024 Live",
            "南站现场版" to "北站现场版",
            "2030 Remaster" to "2029 Remaster",
            "远山 Remix" to "朝云 Remix",
            "升调版" to "降调版",
            "加速版" to "慢速版",
            "现场" to "现场伴奏",
            "上篇" to "下篇",
        )) {
            val target = original.copy(name = "星环 17 ($first)")
            val different = other.copy(name = "星环 17 ($second)")
            expectBoth(target, null, different)
        }
    }

    @Test
    fun acceptsEquivalentLabelsAndHarmlessFormattingChanges() {
        for ((first, second) in listOf(
            "Ｌｉｖｅ" to "现场版",
            "Cover" to "翻唱",
            "Instrumental" to "伴奏",
            "Remix" to "混音版",
            "2023 Remastered" to "2023 重制版",
        )) {
            val target = original.copy(name = "星环 17（$first）")
            val correct = other.copy(name = "星环１７［$second］")
            expectBoth(target, correct, other, correct)
        }
        assertTrue(MusicAggregator.detectedVariantTags("Alive Discovery Delivery").isEmpty())
        expectBoth(original.copy(name = "星环１７ (电影主题曲)"), other, other)
        expectBoth(original.copy(album = "Live Forever"), other, other)
        expectBoth(original.copy(album = "单曲合集"), other, other)
    }

    @Test
    fun readsExplicitVersionMetadataWhenTitleIsBare() {
        for (release in listOf("巡回演唱会", "星环 (Live)", "星环 [Remastered]", "星环 伴奏版")) {
            val different = other.copy(album = release)
            expectBoth(original, null, different)
            expectBoth(different, null, original)
        }
        val five = other.copy(source = MusicSource.FIVESING.id)
        expectBoth(original, null, five.copy(extra = mapOf("songtype" to "fc")))
        expectBoth(original, null, five.copy(id = "17|bz"))
        val studio = five.copy(id = "17|yc")
        expectBoth(original, studio, studio)
    }

    @Test
    fun requiresFullTitleAndArtistIdentity() {
        for (different in listOf(
            other.copy(name = "星环 170"),
            other.copy(name = "星环"),
            other.copy(artist = "小林舟"),
            other.copy(artist = "林舟 / 祁雨"),
            other.copy(artist = "祁雨"),
            other.copy(artist = ""),
        )) {
            expectBoth(original, null, different)
        }
        for (unknown in listOf("未知歌手", "<unknown>", "群星", "Various Artists")) {
            expectBoth(original.copy(artist = unknown), null, other.copy(artist = unknown))
        }
    }

    @Test
    fun excludesGuestOnlyMatchesAndConflictingDuets() {
        val duet = original.copy(artist = "林舟／祁雨")
        expectBoth(duet, null, other.copy(artist = "祁雨"), other.copy(artist = "林舟/祁风"))
        expectBoth(duet, null, other.copy(duration = 0))
        expectBoth(duet, null, other.copy(duration = 204))
        expectBoth(duet, other, other)
        val full = other.copy(artist = "祁雨 & 林舟", duration = 201)
        expectBoth(duet, full, other, full)
        expectBoth(original.copy(name = "星环 17 (feat. 祁雨)"), full, full)
    }

    @Test
    fun prefersKnownClosestTimeAndAppliesStrictTimingForLyricsAndVip() {
        val unknown = other.copy(duration = 0)
        val near = other.copy(duration = 202)
        val far = other.copy(duration = 207)
        expectBoth(original, near, unknown, far, near)
        expectBoth(original, unknown, unknown)
        assertEquals(far, MusicAggregator.selectFallbackCandidate(original, listOf(far)))
        assertNull(MusicAggregator.selectLyricFallbackCandidate(original, listOf(far)))
        expectBoth(original.copy(isVip = true), null, far)
    }
}
