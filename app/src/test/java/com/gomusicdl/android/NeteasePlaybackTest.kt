package com.gomusicdl.android

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.NeteaseProvider
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.ResolvedStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class NeteasePlaybackTest {
    private val signedIn = NeteaseProvider("MUSIC_U=local-session-fixture")
    private val preview = ResolvedStream(url = "fixture:preview", isPreview = true)
    private val full = ResolvedStream(url = "fixture:whole", ext = "flac", bitrate = 920)

    @Test
    fun signedInAutoChoosesAnIntermediateFullTierAfterHigherPreviews() {
        val visited = mutableListOf<String>()
        val result = signedIn.selectStreamForQuality(
            AudioQuality.AUTO,
            nowNs = { 0L },
            fetch = { level, _ ->
                visited.add(level)
                when (level) {
                    "lossless" -> full
                    "hires" -> null
                    else -> preview
                }
            },
            fallback = { error("Full recording already found") },
        )
        assertSame(full, result)
        assertEquals(listOf("jymaster", "sky", "jyeffect", "hires", "lossless"), visited)
    }

    @Test
    fun signedOutAndExplicitQualityKeepTheirShortPreviewPath() {
        for ((provider, quality) in listOf(
            NeteaseProvider("os=pc") to AudioQuality.AUTO,
            signedIn to AudioQuality.MASTER,
        )) {
            val visited = mutableListOf<String>()
            val result = provider.selectStreamForQuality(
                quality,
                nowNs = { 0L },
                fetch = { level, _ ->
                    visited.add(level)
                    if (level == "standard") full else preview
                },
                fallback = { error("Standard is already playable") },
            )
            assertSame(full, result)
            assertEquals(listOf("jymaster", "standard"), visited)
        }
    }

    @Test
    fun previewStaysMarkedUnlessTheServerActuallyReturnsAFullFallback() {
        fun choose(alternate: ResolvedStream?) = signedIn.selectStreamForQuality(
            AudioQuality.AUTO,
            nowNs = { 0L },
            fetch = { _, _ -> preview },
            fallback = { alternate },
        )
        assertSame(preview, choose(null))
        assertSame(preview, choose(preview.copy(url = "fixture:other-clip")))
        assertTrue(preview.isPreview)
        assertSame(full, choose(full))
    }

    @Test
    fun slowPremiumRequestLeavesOneStandardAttemptWithinTheOriginalDeadline() {
        var now = 0L
        val visited = mutableListOf<String>()
        val result = signedIn.selectStreamForQuality(
            AudioQuality.AUTO,
            nowNs = { now },
            fetch = { level, deadline ->
                assertTrue(deadline > now)
                visited.add(level)
                now = deadline
                if (level == "standard") null else preview
            },
            fallback = { error("Expired requests must stop") },
        )
        assertSame(preview, result)
        assertEquals(listOf("jymaster", "standard"), visited)
        assertTrue(now < TimeUnit.MILLISECONDS.toNanos(MusicAggregator.RESOLVE_PROVIDER_TIMEOUT_MS))
    }

    @Test
    fun recommendationsRequireAMusicSessionForVipAndStillRejectUnavailableItems() {
        val vip = JSONObject().put("fee", 1)
        val nestedVip = JSONObject().put("privilege", JSONObject().put("fee", 1))
        assertTrue(signedIn.allowsSimilarTrack(vip))
        assertTrue(signedIn.allowsSimilarTrack(nestedVip))
        for (cookie in listOf("", "os=pc", "MUSIC_U=", "MUSIC_U=null")) {
            val provider = NeteaseProvider(cookie)
            assertFalse(provider.allowsSimilarTrack(vip))
            assertFalse(provider.allowsSimilarTrack(nestedVip))
            assertTrue(provider.allowsSimilarTrack(JSONObject().put("fee", 0)))
        }
        assertFalse(signedIn.allowsSimilarTrack(JSONObject().put("fee", 4)))
        assertFalse(signedIn.allowsSimilarTrack(JSONObject().put("fee", 1).put("privilege", JSONObject().put("fee", 4))))
        assertFalse(signedIn.allowsSimilarTrack(JSONObject().put("fee", 1).put("st", -1)))
        assertFalse(signedIn.allowsSimilarTrack(JSONObject().put("privilege", JSONObject().put("st", -1))))
        assertFalse(signedIn.allowsSimilarTrack(JSONObject().put("noCopyrightRcmd", JSONObject())))
        signedIn.updateCookie("")
        assertFalse(signedIn.allowsSimilarTrack(vip))
    }
}
