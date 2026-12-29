package com.gomusicdl.android

import com.gomusicdl.android.engine.CryptoUtils
import com.gomusicdl.android.engine.JooxProvider
import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.QqProvider
import com.gomusicdl.android.engine.SodaProvider
import com.gomusicdl.android.engine.extractBalancedJsonAfter
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * v1.7.5 专项测试：
 * - 12 平台能力矩阵与实现对齐
 * - 跨源换源 11 平台候选池 & 时长容差/候选筛选
 * - 汽水音乐 CENC 文件流式解密（含 subsample、stsd 修补、失败拦截）
 * - 汽水分享页 SSR 解析、时长归一、免费完整曲/VIP 试听判定
 * - JOOX base64 歌词解码、QQ CgiGetVkey 请求体与 purl 选择
 */
class V175FeaturesTest {

    // ==================== 1. Capability matrix & fallback pool ====================

    @Test
    fun crossSourcePoolCoversElevenNonPreviewPlatforms() {
        val pool = MusicAggregator.CROSS_SOURCE_FALLBACK_POOL
        assertEquals(11, pool.size)
        assertFalse(pool.contains(MusicSource.APPLE))
        assertFalse(pool.contains(MusicSource.LOCAL))
        assertEquals(MusicSource.onlineSources.size - 1, pool.size)
        assertEquals(pool.size, pool.toSet().size)
    }

    @Test
    fun durationCompatibleToleranceRules() {
        assertTrue(MusicAggregator.durationCompatible(240, 250))
        assertTrue(MusicAggregator.durationCompatible(240, 240))
        assertTrue(MusicAggregator.durationCompatible(0, 600))
        assertTrue(MusicAggregator.durationCompatible(240, 0))
        assertFalse(MusicAggregator.durationCompatible(240, 300))
        assertFalse(MusicAggregator.durationCompatible(240, 10))
        // 长曲目也不能多出一分钟，短片段收紧到三秒。
        assertTrue(MusicAggregator.durationCompatible(600, 610))
        assertFalse(MusicAggregator.durationCompatible(600, 611))
        assertFalse(MusicAggregator.durationCompatible(600, 660))
        assertFalse(MusicAggregator.durationCompatible(600, 700))
        assertTrue(MusicAggregator.durationCompatible(30, 33))
        assertFalse(MusicAggregator.durationCompatible(30, 34))
    }

    @Test
    fun selectFallbackCandidateRejectsLongVideoDurationMismatch() {
        val target = Song(
            id = "1", name = "晴天", artist = "周杰伦", duration = 269,
            source = MusicSource.NETEASE.id,
        )
        val longVideo = Song(
            id = "BV1", name = "周杰伦 晴天 4K修复", artist = "某UP主", duration = 600,
            source = MusicSource.BILIBILI.id,
        )
        val exact = Song(
            id = "2", name = "晴天", artist = "周杰伦", duration = 270,
            source = MusicSource.QQ.id,
        )
        assertEquals(exact, MusicAggregator.selectFallbackCandidate(target, listOf(longVideo, exact)))
        // 唯一候选是 10 分钟视频时直接放弃，而不是错配播放
        assertNull(MusicAggregator.selectFallbackCandidate(target, listOf(longVideo)))
        // 缺失时长时仍需匹配歌手和录音版本。
        val unknownDuration = Song(
            id = "3", name = "晴天 (Live)", artist = "翻唱合集", duration = 0,
            source = MusicSource.KUWO.id,
        )
        assertNull(MusicAggregator.selectFallbackCandidate(target, listOf(longVideo, unknownDuration)))
        val sameRecording = exact.copy(duration = 0)
        assertEquals(sameRecording, MusicAggregator.selectFallbackCandidate(target, listOf(unknownDuration, sameRecording)))
    }

    @Test
    fun capabilityMatrixAlignedWithImplementedProviders() {
        assertEquals(12, MusicSource.onlineSources.size)
        assertTrue(MusicSource.BILIBILI.supportsPlaylist)
        assertTrue(MusicSource.BILIBILI.supportsAlbum)
        assertFalse(MusicSource.SODA.supportsTopList)
        assertFalse(MusicSource.SODA.supportsCategories)
        assertFalse(MusicSource.SODA.supportsUserPlaylists)
        assertTrue(MusicSource.SODA.supportsPlaylist)
        assertTrue(MusicSource.SODA.supportsAlbum)
        assertTrue(MusicSource.FIVESING.supportsPlaylist)
        assertFalse(MusicSource.FIVESING.supportsAlbum)
        assertFalse(MusicSource.QIANQIAN.supportsPlaylist)
        assertFalse(MusicSource.QIANQIAN.supportsCategories)
        assertTrue(MusicSource.QIANQIAN.supportsAlbum)
        assertTrue(MusicSource.JAMENDO.supportsAlbum)
        assertTrue(MusicSource.JAMENDO.supportsPlaylist)
        assertTrue(MusicSource.JOOX.supportsPlaylist)
        assertTrue(MusicSource.JOOX.supportsAlbum)
        assertFalse(MusicSource.JOOX.supportsCategories)
        assertTrue(MusicSource.APPLE.supportsPlaylist)
        assertFalse(MusicSource.APPLE.supportsCategories)
        assertTrue(MusicSource.APPLE.supportsAlbum)
        assertTrue(MusicSource.APPLE.supportsTopList)
    }

    // ==================== 2. Soda share SSR / preview / duration ====================

    @Test
    fun sodaDurationParsingHandlesSecondsAndMillis() {
        val soda = SodaProvider()
        assertEquals(199, soda.parseSodaDurationSec(JSONObject("""{"duration":198.6}""")))
        assertEquals(173, soda.parseSodaDurationSec(JSONObject("""{"duration":172.92}""")))
        assertEquals(184, soda.parseSodaDurationSec(JSONObject("""{"duration":184300}""")))
        assertEquals(0, soda.parseSodaDurationSec(JSONObject("""{"duration":0}""")))
        assertEquals(0, soda.parseSodaDurationSec(JSONObject("{}")))
    }

    @Test
    fun sodaShareStreamDistinguishesFreeFullTrackAndVipPreview() {
        val soda = SodaProvider()
        val freeSong = Song(id = "7711446756395255843", name = "晴天（杰伦）", artist = "哇欣", source = MusicSource.SODA.id)
        val freeOpt = JSONObject(
            """{"url":"https://v26-luna.douyinvod.com/a/file.mp4?a=1","duration":172.92,
               "previewStart":0,"previewEnd":172.92,"group_playable_level":"free"}""",
        )
        val freeStream = soda.buildShareStream(freeOpt, freeSong)
        assertNotNull(freeStream)
        assertFalse(freeStream!!.isPreview)
        assertEquals("m4a", freeStream.ext)
        assertEquals(128, freeStream.bitrate)
        assertEquals("https://v26-luna.douyinvod.com/a/file.mp4?a=1", freeStream.url)

        // 仅下载受限但免费可播的曲目（isVip 旧标记为 true）在 group_playable_level=free 时不应误判试听
        val freeButDownloadVip = soda.buildShareStream(freeOpt, freeSong.copy(isVip = true))
        assertFalse(freeButDownloadVip!!.isPreview)

        // VIP/付费曲：分享页只给 60s 试听窗口，previewStart > 0 且 previewEnd - previewStart 远小于 duration
        val vipSong = Song(id = "7485660908549720080", name = "晴天", artist = "J.sheoy", source = MusicSource.SODA.id, isVip = true)
        val vipOpt = JSONObject(
            """{"url":"https://v5-se-ex-mc-luna.douyinvod.com/b/file.mp4?a=2","duration":198.6,
               "previewStart":52.224,"previewEnd":112.225,"group_playable_level":"pay"}""",
        )
        val vipStream = soda.buildShareStream(vipOpt, vipSong)
        assertNotNull(vipStream)
        assertTrue(vipStream!!.isPreview)

        // 缺少 url 时必须返回 null，避免播放空地址
        assertNull(soda.buildShareStream(JSONObject("""{"duration":100}"""), freeSong))
    }

    @Test
    fun extractBalancedJsonParsesSodaRouterDataWithBracesInStrings() {
        val html = """<html><script>_ROUTER_DATA = {"loaderData":{"track_page":{"audioWithLyricsOption":""" +
            """{"url":"https://x.test/a.m4a","trackName":"a}b{c","duration":100.5,"group_playable_level":"free"}}}};</script></html>"""
        val parsed = extractBalancedJsonAfter(html, "_ROUTER_DATA")
        assertNotNull(parsed)
        val opt = parsed!!.optJSONObject("loaderData")
            ?.optJSONObject("track_page")
            ?.optJSONObject("audioWithLyricsOption")
        assertNotNull(opt)
        assertEquals("https://x.test/a.m4a", opt!!.optString("url"))
        assertEquals("a}b{c", opt.optString("trackName"))
    }

    // ==================== 3. JOOX lyrics & QQ vkey payload ====================

    @Test
    fun jooxTrackSecretMatchesKnownSignedRequestVector() {
        val params = listOf(
            "country" to "sg",
            "lang" to "zh_cn",
            "lyric" to "1",
            "fs" to "1",
            "im" to "0",
            "uid" to "142420656",
            "usk" to "2a5d97d05dc8fe238150184eaf3519ad",
            "id" to "bLnv0PqDX_qAlIqapc+Okw==",
        )
        assertEquals("bLnv0PqDX_qAlIqapc%2BOkw%3D%3D", CryptoUtils.jooxPercentEncode(params.last().second))
        assertEquals("49a06dff0a4a426f3e3162adf1f5e0ad", CryptoUtils.jooxTrackSecret(params))
    }

    @Test
    fun jooxLyricDecodesBase64AndKeepsPlainLrc() {
        val joox = JooxProvider()
        val lrc = "[00:01.00]晴天\n[00:05.00]故事的小黄花"
        val encoded = CryptoUtils.base64Encode(lrc.toByteArray(Charsets.UTF_8))
        assertEquals(lrc, joox.decodeJooxLyric(encoded))
        assertEquals(lrc, joox.decodeJooxLyric(lrc))
    }

    @Test
    fun qqVkeyRequestUsesCgiGetVkeyAndPicksPurlByQuality() {
        val qq = QqProvider()
        val candidates = listOf(Triple("M800", "mp3", 320), Triple("M500", "mp3", 128))
        val mid = "0039MnYb0qxYhV"
        val req = qq.buildVkeyRequest(mid, candidates, "1234567890", "0")
        assertEquals("0", req.optString("loginUin"))
        val comm = req.optJSONObject("comm")!!
        assertEquals("0", comm.optString("uin"))
        assertEquals("json", comm.optString("format"))
        assertEquals(24, comm.optInt("ct"))
        assertEquals(0, comm.optInt("cv"))
        val req1 = req.optJSONObject("req_1")!!
        assertEquals("vkey.GetVkeyServer", req1.optString("module"))
        assertEquals("CgiGetVkey", req1.optString("method"))
        val param = req1.optJSONObject("param")!!
        assertEquals("1234567890", param.optString("guid"))
        assertEquals("0", param.optString("uin"))
        assertEquals(1, param.optInt("loginflag"))
        assertEquals("20", param.optString("platform"))
        val names = param.optJSONArray("filename")!!
        assertEquals("M800${mid}${mid}.mp3", names.optString(0))
        assertEquals("M500${mid}${mid}.mp3", names.optString(1))

        val resp = """{"req_1":{"data":{"sip":["http://aqqmusic.tc.qq.com/"],"midurlinfo":[""" +
            """{"filename":"M800${mid}${mid}.mp3","purl":""},""" +
            """{"filename":"M500${mid}${mid}.mp3","purl":"M500${mid}.mp3?vkey=abc"}]}}}"""
        val stream = qq.pickStreamFromVkeyResponse(resp, mid, candidates)
        assertNotNull(stream)
        assertEquals("https://ws.stream.qqmusic.qq.com/M500${mid}.mp3?vkey=abc", stream!!.url)
        assertEquals("mp3", stream.ext)
        assertEquals(128, stream.bitrate)
        // 全部 purl 为空（VIP 未登录）时返回 null
        assertNull(
            qq.pickStreamFromVkeyResponse(
                """{"req_1":{"data":{"midurlinfo":[{"filename":"M500${mid}${mid}.mp3","purl":""}]}}}""",
                mid,
                candidates,
            ),
        )
    }

    // ==================== 4. Soda CENC streaming file decrypt ====================

    private val keyHex = "00112233445566778899aabbccddeeff"
    private val keyBytes = CryptoUtils.fromHex(keyHex)
    private val plainSample1 = ByteArray(48) { (it * 3 + 1).toByte() }
    private val plainSample2 = ByteArray(64) { (it * 5 + 2).toByte() }
    private val iv1 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    private val iv2 = byteArrayOf(9, 10, 11, 12, 13, 14, 15, 16)

    @Test
    fun sodaCencFileDecryptMatchesInMemoryDecryptAndPatchesStsd() {
        val playAuth = makeSodaPlayAuth(keyHex)
        assertArrayEquals(keyBytes, CryptoUtils.sodaExtractAesKey(playAuth))

        val encryptedMp4 = buildEncryptedSodaMp4(includeSenc = true)
        val dir = File(System.getProperty("java.io.tmpdir"), "soda_cenc_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val rawInput = File(dir, "encrypted.raw").apply { writeBytes(encryptedMp4) }
            val decryptedOut = File(dir, "plain.m4a")
            assertTrue(CryptoUtils.decryptSodaMp4File(rawInput, decryptedOut, playAuth))
            assertTrue(decryptedOut.exists())

            val fileOut = decryptedOut.readBytes()
            val memOut = CryptoUtils.decryptSodaMp4(encryptedMp4, playAuth)
            assertArrayEquals(memOut, fileOut)

            // mdat payload must equal clear sample1 + sample2 (full sample & subsample both decrypted correctly)
            val expectedMdat = concat(plainSample1, plainSample2)
            assertArrayEquals(expectedMdat, extractMdatPayload(fileOut))

            // stsd sample entry must be patched from enca -> frma (mp4a)
            assertEquals(-1, indexOf(fileOut, "enca".toByteArray(Charsets.US_ASCII)))
            assertTrue(indexOf(fileOut, "mp4a".toByteArray(Charsets.US_ASCII)) >= 0)
            // source fixture must stay untouched
            assertArrayEquals(encryptedMp4, rawInput.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sodaCencFileDecryptInterceptsEncryptedContainerWithoutSenc() {
        val playAuth = makeSodaPlayAuth(keyHex)
        val noSencMp4 = buildEncryptedSodaMp4(includeSenc = false)
        val dir = File(System.getProperty("java.io.tmpdir"), "soda_cenc_fail_${System.nanoTime()}").apply { mkdirs() }
        try {
            val rawInput = File(dir, "no_senc.raw").apply { writeBytes(noSencMp4) }
            val decryptedOut = File(dir, "should_not_exist.m4a")
            assertFalse(CryptoUtils.decryptSodaMp4File(rawInput, decryptedOut, playAuth))
            assertFalse(decryptedOut.exists())

            // invalid playAuth must also fail closed without leaving a partial output file
            val badOut = File(dir, "bad_auth.m4a")
            assertFalse(CryptoUtils.decryptSodaMp4File(rawInput, badOut, "not-a-valid-auth"))
            assertFalse(badOut.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Craft a valid Soda playAuth that sodaExtractAesKey() decodes back to [keyHex]
     * (32 lowercase hex chars). We pick tmpBuff[0] = '0' (skipBytes = 0) so inner length = 33.
     */
    private fun makeSodaPlayAuth(keyHex: String): String {
        val tmp = ByteArray(33)
        tmp[0] = '0'.code.toByte()
        for (i in keyHex.indices) tmp[i + 1] = keyHex[i].code.toByte()
        val inner = ByteArray(33)
        for (i in tmp.indices) {
            val x = (tmp[i].toInt() and 0xFF) + Integer.bitCount(i) + 21
            val prev = when (i) {
                0 -> 0xFA
                1 -> 0x55
                else -> inner[i - 2].toInt() and 0xFF
            }
            inner[i] = (x xor prev).toByte()
        }
        val b0 = (48 xor (inner[0].toInt() and 0xFF) xor (inner[1].toInt() and 0xFF)).toByte()
        return CryptoUtils.base64Encode(byteArrayOf(b0) + inner)
    }

    private fun buildEncryptedSodaMp4(includeSenc: Boolean): ByteArray {
        val ct1 = ctrCipher(iv1).doFinal(plainSample1)
        val encPart = ctrCipher(iv2).update(plainSample2, 4, 40)
        val ct2 = plainSample2.copyOf()
        System.arraycopy(encPart, 0, ct2, 4, encPart.size)

        val sinf = box(
            "sinf",
            box("frma", "mp4a".toByteArray(Charsets.ISO_8859_1)),
            box("schi", fullBox("tenc", 0, 0, byteArrayOf(0, 0, 1, 8))),
        )
        // AudioSampleEntry payload before children = 6 + 2 + 8 + 2 + 2 + 2 + 2 + 4 = 28 bytes
        val enca = box(
            "enca",
            ByteArray(6),
            u16(1),
            ByteArray(8),
            u16(2),
            u16(16),
            u16(0),
            u16(0),
            u32(44100 shl 16),
            sinf,
        )
        val stsd = fullBox("stsd", 0, 0, u32(1), enca)
        val stsz = fullBox("stsz", 0, 0, u32(0), u32(2), u32(plainSample1.size), u32(plainSample2.size))
        val senc = if (includeSenc) {
            val entry1 = concat(iv1, u16(1), u16(0), u32(plainSample1.size))
            val entry2 = concat(iv2, u16(2), u16(4), u32(40), u16(20), u32(0))
            fullBox("senc", 0, 0x2, u32(2), entry1, entry2)
        } else null
        val stblParts = listOfNotNull(stsd, stsz, senc).toTypedArray()
        val stbl = box("stbl", *stblParts)
        val minf = box("minf", stbl)
        val mdia = box("mdia", minf)
        val trak = box("trak", mdia)
        val moov = box("moov", trak)
        val ftyp = box("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1), u32(0), "isom".toByteArray(Charsets.ISO_8859_1))
        val mdat = box("mdat", ct1, ct2)
        return concat(ftyp, moov, mdat)
    }

    private fun ctrCipher(iv: ByteArray): Cipher {
        val fullIv = ByteArray(16)
        System.arraycopy(iv, 0, fullIv, 0, minOf(16, iv.size))
        return Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(fullIv))
        }
    }

    private fun extractMdatPayload(mp4: ByteArray): ByteArray {
        var ptr = 0
        while (ptr + 8 <= mp4.size) {
            val size = ByteBuffer.wrap(mp4, ptr, 4).order(ByteOrder.BIG_ENDIAN).int
            val type = String(mp4, ptr + 4, 4, Charsets.ISO_8859_1)
            if (size < 8 || ptr + size > mp4.size) break
            if (type == "mdat") return mp4.copyOfRange(ptr + 8, ptr + size)
            ptr += size
        }
        error("mdat box not found")
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty()) return 0
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun concat(vararg parts: ByteArray): ByteArray =
        ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()

    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val payload = concat(*parts)
        return concat(u32(payload.size + 8), type.toByteArray(Charsets.ISO_8859_1), payload)
    }

    private fun fullBox(type: String, version: Int, flags: Int, vararg parts: ByteArray): ByteArray {
        val vf = u32((version shl 24) or (flags and 0x00FFFFFF))
        return box(type, vf, *parts)
    }

    private fun u16(v: Int): ByteArray =
        ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(v.toShort()).array()

    private fun u32(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()
}
