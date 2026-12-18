package com.gomusicdl.android

import androidx.media3.common.C
import com.gomusicdl.android.data.AppBackupPayload
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.data.BackupManager
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SurroundPreset
import com.gomusicdl.android.player.SurroundAudioProcessor
import com.gomusicdl.android.player.SurroundDspEngine
import com.gomusicdl.android.ui.navigation.AppBackStackResolver
import com.gomusicdl.android.ui.navigation.BackNavigationAction
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class V172FeaturesTest {

    // ==================== 1. Bypass Transparency & Anti-Clipping Limiter ====================

    @Test
    fun surroundDspEngine_bypassPassesStereoCleanlyAndSettlesToZeroOverhead() {
        val engine = SurroundDspEngine()
        engine.configure(44_100, 2)
        engine.updateParameters(
            enabled = false,
            preset = SurroundPreset.SURROUND_51,
            strengthPercent = 80,
            immediate = true,
        )
        assertTrue(engine.isFullyBypassed())

        val frames = 1024
        val input = FloatArray(frames * 2)
        val output = FloatArray(frames * 2)
        for (f in 0 until frames) {
            input[f * 2] = 0.5f * sin(2.0 * PI * 440.0 * f / 44_100.0).toFloat()
            input[f * 2 + 1] = -0.35f * sin(2.0 * PI * 880.0 * f / 44_100.0).toFloat()
        }

        engine.processInterleavedFrames(input, output, frames)
        for (i in input.indices) {
            assertEquals(input[i], output[i], 1e-6f)
        }
        assertTrue(engine.channelLevels().isSilent)
    }

    @Test
    fun surroundDspEngine_softLimiterPreventsClippingOnFullScaleHotSignals() {
        assertEquals(0.5f, SurroundDspEngine.softLimit(0.5f), 1e-6f)
        assertEquals(-0.5f, SurroundDspEngine.softLimit(-0.5f), 1e-6f)
        assertTrue(SurroundDspEngine.softLimit(2.5f) < 1.0f)
        assertTrue(SurroundDspEngine.softLimit(-2.5f) > -1.0f)
        assertEquals(0f, SurroundDspEngine.softLimit(Float.NaN), 1e-6f)

        val engine = SurroundDspEngine()
        engine.configure(48_000, 2)
        engine.updateParameters(
            enabled = true,
            preset = SurroundPreset.CINEMA_BASS,
            strengthPercent = 100,
            immediate = true,
        )

        val frames = 4096
        val input = FloatArray(frames * 2)
        val output = FloatArray(frames * 2)
        for (f in 0 until frames) {
            // Hot brickwalled dual-tone stereo signal at 1.0 full scale
            input[f * 2] = sin(2.0 * PI * 65.0 * f / 48_000.0).toFloat()
            input[f * 2 + 1] = -sin(2.0 * PI * 1200.0 * f / 48_000.0).toFloat()
        }
        engine.processInterleavedFrames(input, output, frames)
        for (sample in output) {
            assertTrue("Expected strictly bounded sample, got $sample", sample in -0.996f..0.996f)
        }
    }

    // ==================== 2. Virtual 5.1 Center Vocal Lock, Surround Width & LFE Presets ====================

    @Test
    fun surroundDspEngine_anchorsCenterVocalSymmetricallyAndExpandsSideSurround() {
        val sr = 44_100
        val frames = 4096
        val engine = SurroundDspEngine()
        engine.configure(sr, 2)
        engine.updateParameters(
            enabled = true,
            preset = SurroundPreset.VOCAL_STAGE,
            strengthPercent = 75,
            immediate = true,
        )

        // 1 kHz pure center vocal signal (L == R)
        val vocalIn = FloatArray(frames * 2)
        val vocalOut = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val v = 0.45f * sin(2.0 * PI * 1000.0 * f / sr).toFloat()
            vocalIn[f * 2] = v
            vocalIn[f * 2 + 1] = v
        }
        engine.processInterleavedFrames(vocalIn, vocalOut, frames)

        var sumSqL = 0.0
        var sumSqR = 0.0
        for (f in 1024 until frames) {
            val l = vocalOut[f * 2]
            val r = vocalOut[f * 2 + 1]
            sumSqL += l * l
            sumSqR += r * r
        }
        val rmsL = sqrt(sumSqL / (frames - 1024)).toFloat()
        val rmsR = sqrt(sumSqR / (frames - 1024)).toFloat()
        assertTrue("Center vocal must remain present, rmsL=$rmsL", rmsL > 0.20f)
        assertEquals("Center vocal L/R balance must stay anchored", rmsL, rmsR, 0.015f)
        assertTrue("Center meter must light up", engine.channelLevels().center > 0.25f)

        // Out-of-phase ambient side instrument burst (L = -R at 900 Hz) -> excites surround channels
        engine.configure(sr, 2)
        engine.updateParameters(
            enabled = true,
            preset = SurroundPreset.CONCERT_LIVE,
            strengthPercent = 90,
            immediate = true,
        )
        val sideIn = FloatArray(frames * 2)
        val sideOut = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val s = 0.40f * sin(2.0 * PI * 900.0 * f / sr).toFloat()
            sideIn[f * 2] = s
            sideIn[f * 2 + 1] = -s
        }
        engine.processInterleavedFrames(sideIn, sideOut, frames)
        val levels = engine.channelLevels()
        assertTrue("Surround Left meter must respond to ambient side", levels.surroundLeft > 0.20f)
        assertTrue("Surround Right meter must respond to ambient side", levels.surroundRight > 0.20f)
    }

    @Test
    fun surroundDspEngine_lfeSubBassRespondsHigherInCinemaBassThanVocalStage() {
        val sr = 44_100
        val frames = 4096
        val subBassIn = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val sub = 0.40f * sin(2.0 * PI * 55.0 * f / sr).toFloat()
            subBassIn[f * 2] = sub
            subBassIn[f * 2 + 1] = sub
        }

        fun measureOutputRms(preset: SurroundPreset): Float {
            val eng = SurroundDspEngine()
            eng.configure(sr, 2)
            eng.updateParameters(enabled = true, preset = preset, strengthPercent = 90, immediate = true)
            val out = FloatArray(frames * 2)
            eng.processInterleavedFrames(subBassIn, out, frames)
            var sumSq = 0.0
            for (f in 1024 until frames) {
                val l = out[f * 2]
                sumSq += l * l
            }
            return sqrt(sumSq / (frames - 1024)).toFloat()
        }

        val cinemaSubRms = measureOutputRms(SurroundPreset.CINEMA_BASS)
        val vocalSubRms = measureOutputRms(SurroundPreset.VOCAL_STAGE)
        assertTrue(
            "Cinema Bass 5.1 ($cinemaSubRms) should deliver stronger .1 LFE sub-bass than Vocal Stage ($vocalSubRms)",
            cinemaSubRms > vocalSubRms * 1.08f,
        )
    }

    // ==================== 3. Discrete 5.1 Multi-Channel Virtualization & Click-Free Live A/B ====================

    @Test
    fun surroundDspEngine_virtualizesDiscrete51SixChannelInputToBinauralStereo() {
        val sr = 48_000
        val frames = 3000
        val engine = SurroundDspEngine()
        engine.configure(sr, 6)
        engine.updateParameters(
            enabled = true,
            preset = SurroundPreset.SURROUND_51,
            strengthPercent = 80,
            immediate = true,
        )

        // Feed discrete Surround Left (channel index 4 in SMPTE [FL, FR, C, LFE, SL, SR])
        val in51 = FloatArray(frames * 6)
        val outStereo = FloatArray(frames * 2)
        for (f in 0 until frames) {
            in51[f * 6 + 4] = 0.5f * sin(2.0 * PI * 600.0 * f / sr).toFloat()
        }
        engine.processInterleavedFrames(in51, outStereo, frames)

        var sumL = 0.0
        var sumR = 0.0
        for (f in 1500 until frames) {
            sumL += outStereo[f * 2] * outStereo[f * 2]
            sumR += outStereo[f * 2 + 1] * outStereo[f * 2 + 1]
        }
        val rmsL = sqrt(sumL / 1500).toFloat()
        val rmsR = sqrt(sumR / 1500).toFloat()
        assertTrue("Left ear must carry primary SL energy ($rmsL)", rmsL > 0.15f)
        assertTrue("Right ear must receive subtle HRTF head-shadow crossfeed ($rmsR)", rmsR > 0.015f)
        assertTrue("SL localization must remain left-dominant", rmsL > rmsR * 2.0f)
    }

    @Test
    fun surroundDspEngine_liveAbToggleRampsSmoothlyWithoutStepDiscontinuity() {
        val sr = 44_100
        val engine = SurroundDspEngine()
        engine.configure(sr, 2)
        engine.updateParameters(enabled = false, preset = SurroundPreset.SURROUND_51, strengthPercent = 85, immediate = true)

        val blockFrames = 512
        val inBlock = FloatArray(blockFrames * 2)
        val outBlock = FloatArray(blockFrames * 2)
        var phase = 0L

        fun fillContinuousAudio() {
            for (f in 0 until blockFrames) {
                val t = (phase + f).toDouble() / sr
                inBlock[f * 2] = 0.45f * sin(2.0 * PI * 440.0 * t).toFloat()
                inBlock[f * 2 + 1] = 0.35f * sin(2.0 * PI * 660.0 * t).toFloat()
            }
            phase += blockFrames
        }

        fillContinuousAudio()
        engine.processInterleavedFrames(inBlock, outBlock, blockFrames)
        var prevL = outBlock[(blockFrames - 1) * 2]

        // Toggle Surround ON mid-stream (immediate = false -> smooth ~45 ms crossfade)
        engine.updateParameters(enabled = true, preset = SurroundPreset.SURROUND_51, strengthPercent = 85, immediate = false)
        assertFalse(engine.isFullyBypassed())

        var maxStepL = 0f
        repeat(6) {
            fillContinuousAudio()
            engine.processInterleavedFrames(inBlock, outBlock, blockFrames)
            for (f in 0 until blockFrames) {
                val curL = outBlock[f * 2]
                val step = abs(curL - prevL)
                if (step > maxStepL) maxStepL = step
                prevL = curL
            }
        }
        assertTrue("Live A/B switch must not produce click step discontinuity (maxStep=$maxStepL)", maxStepL < 0.12f)

        // Toggle Surround OFF and let it ramp down to full zero-DSP bypass
        engine.updateParameters(enabled = false, preset = SurroundPreset.SURROUND_51, strengthPercent = 85, immediate = false)
        repeat(20) {
            fillContinuousAudio()
            engine.processInterleavedFrames(inBlock, outBlock, blockFrames)
        }
        assertTrue("Engine should return to zero-DSP bypass after smooth ramp-down", engine.isFullyBypassed())
    }

    // ==================== 4. AudioProcessor Encodings, Settings Persistence & Navigation ====================

    @Test
    fun surroundAudioProcessor_supportsAllStandardLinearAndFloatPcmEncodings() {
        assertTrue(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_PCM_16BIT))
        assertTrue(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_PCM_24BIT))
        assertTrue(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_PCM_24BIT_BIG_ENDIAN))
        assertTrue(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_PCM_32BIT))
        assertTrue(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_PCM_32BIT_BIG_ENDIAN))
        assertTrue(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_PCM_FLOAT))
        assertFalse(SurroundAudioProcessor.isSupportedEncoding(C.ENCODING_AC3))

        assertEquals(2, SurroundAudioProcessor.bytesPerSample(C.ENCODING_PCM_16BIT))
        assertEquals(3, SurroundAudioProcessor.bytesPerSample(C.ENCODING_PCM_24BIT))
        assertEquals(4, SurroundAudioProcessor.bytesPerSample(C.ENCODING_PCM_32BIT))
        assertEquals(4, SurroundAudioProcessor.bytesPerSample(C.ENCODING_PCM_FLOAT))
    }

    @Test
    fun surroundSettings_roundTripThroughBackupJsonAndPreserveLegacyDefaults() {
        val custom = AppSettings(
            surroundEnabled = true,
            surroundPreset = SurroundPreset.CONCERT_LIVE,
            surroundStrength = 85,
        )
        val encoded = BackupManager.encodeBackupJson(
            AppBackupPayload(settings = custom, appVersion = "1.7.2"),
        )
        val decoded = BackupManager.decodeBackupJson(encoded).getOrThrow().settings!!
        assertTrue(decoded.surroundEnabled)
        assertEquals(SurroundPreset.CONCERT_LIVE, decoded.surroundPreset)
        assertEquals(85, decoded.normalizedSurroundStrength)

        // Legacy v1.7.0 / v1.7.1 backup without surround fields falls back cleanly
        val legacySettings = AppRepository.jsonToSettings(JSONObject("""{"eqEnabled":true}"""))
        assertFalse(legacySettings.surroundEnabled)
        assertEquals(SurroundPreset.SURROUND_51, legacySettings.surroundPreset)
        assertEquals(AppSettings.DEFAULT_SURROUND_STRENGTH, legacySettings.normalizedSurroundStrength)

        // Out-of-range strength is clamped safely
        assertEquals(100, AppSettings(surroundStrength = 180).normalizedSurroundStrength)
        assertEquals(0, AppSettings(surroundStrength = -20).normalizedSurroundStrength)
        assertEquals(SurroundPreset.SURROUND_51, SurroundPreset.fromValue("unknown_preset"))
    }

    @Test
    fun backStackResolver_closesSurroundSheetBeforeEqualizerAndNowPlaying() {
        assertEquals(
            BackNavigationAction.CLOSE_SURROUND_SHEET,
            AppBackStackResolver.resolveBackAction(
                showSurroundSheet = true,
                showEqualizerSheet = true,
                showNowPlaying = true,
            ),
        )
        assertEquals(
            BackNavigationAction.CLOSE_DIAGNOSTIC_VIEWER,
            AppBackStackResolver.resolveBackAction(
                diagnosticViewerVisible = true,
                showSurroundSheet = true,
            ),
        )
    }
}
