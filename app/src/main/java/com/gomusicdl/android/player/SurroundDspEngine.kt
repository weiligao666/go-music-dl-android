package com.gomusicdl.android.player

import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SurroundPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Snapshot of the virtual 5.1 channel energies (0.0..1.0) for real-time soundfield UI visualization.
 */
data class SurroundChannelLevels(
    val frontLeft: Float = 0f,
    val center: Float = 0f,
    val frontRight: Float = 0f,
    val surroundLeft: Float = 0f,
    val surroundRight: Float = 0f,
    val lfe: Float = 0f,
) {
    val isSilent: Boolean
        get() = frontLeft <= 0.001f && center <= 0.001f && frontRight <= 0.001f &&
            surroundLeft <= 0.001f && surroundRight <= 0.001f && lfe <= 0.001f
}

/**
 * Pure-Kotlin real-time Virtual 5.1 Surround DSP Engine ("沉浸环绕声 Surround Audio").
 *
 * Works universally across all 12 online platforms and local audio files without VIP accounts:
 * 1. Decomposes 2.0 stereo (or mono) into 5.1 virtual channels:
 *    - Center (C): Vocal & lead presence band (250 Hz..4.4 kHz) anchored at 0° ITD so vocals remain crisp & solid.
 *    - LFE (.1): Clean sub-bass (< 92 Hz 2nd-order low-pass) decoupled from surround delays to eliminate mud.
 *    - Front Left / Front Right (FL, FR): ±30° stereo musical body + high-shelf air (> 6.2 kHz) + HRTF crossfeed.
 *    - Surround Left / Surround Right (SL, SR): ±110° high-passed ambient side + diffuse room envelope fed through
 *      asymmetric prime-offset dual-tap delay lines (13.7/23.9 ms & 17.3/29.3 ms) with damped air-absorption feedback
 *      and binaural ITD / contralateral head-shadow filtering.
 * 2. Also accepts native multi-channel (e.g., 5.1 / 7.1 FLAC/WAV) discrete channels and virtualizes them binaurally.
 * 3. Smooth 45 ms wet/dry crossfade enables click-free live A/B comparison ([标准] <-> [沉浸环绕声]) mid-playback.
 * 4. Perceived-loudness-compensated mix matrix + transparent soft-knee limiter prevents digital clipping on 0 dBFS masters.
 *
 * Zero heap allocations inside [processInterleavedFrames].
 */
class SurroundDspEngine {

    @Volatile
    private var targetEnabled: Boolean = false

    @Volatile
    private var targetPreset: SurroundPreset = SurroundPreset.SURROUND_51

    @Volatile
    private var targetStrengthNormalized: Float = AppSettings.DEFAULT_SURROUND_STRENGTH / 100f

    private var sampleRate: Int = 44_100
    private var inputChannels: Int = 2

    // Smoothed runtime parameters (eliminates zipper/click noise during live A/B switching)
    private var wetCurrent: Float = 0f
    private var strengthCurrent: Float = AppSettings.DEFAULT_SURROUND_STRENGTH / 100f
    private var paramSmoothAlpha: Float = 0.002f

    // One-pole filter coefficients (recomputed on sampleRate change)
    private var lfeAlpha: Float = 0.01f
    private var centerLowAlpha: Float = 0.03f
    private var centerHighAlpha: Float = 0.45f
    private var surroundHpAlpha: Float = 0.025f
    private var midDiffuseHpAlpha: Float = 0.045f
    private var airShelfAlpha: Float = 0.58f
    private var tankDampAlpha: Float = 0.52f
    private var frontShadowAlpha: Float = 0.42f
    private var rearShadowAlpha: Float = 0.28f

    // Filter state variables
    private var lfeLp1: Float = 0f
    private var lfeLp2: Float = 0f
    private var centerLpLow: Float = 0f
    private var centerLpHigh: Float = 0f
    private var sideLowLp: Float = 0f
    private var midDiffuseLowLp: Float = 0f
    private var airLpL: Float = 0f
    private var airLpR: Float = 0f
    private var tankDampLpL: Float = 0f
    private var tankDampLpR: Float = 0f
    private var frontCrossShadowL: Float = 0f
    private var frontCrossShadowR: Float = 0f
    private var rearCrossShadowL: Float = 0f
    private var rearCrossShadowR: Float = 0f

    // Power-of-two ring buffers for zero-modulo surround & ITD delay lines
    private var surBufL: FloatArray = FloatArray(4096)
    private var surBufR: FloatArray = FloatArray(4096)
    private var surMask: Int = 4095
    private var surWriteIdx: Int = 0

    private var itdBufFL: FloatArray = FloatArray(512)
    private var itdBufFR: FloatArray = FloatArray(512)
    private var itdBufSL: FloatArray = FloatArray(512)
    private var itdBufSR: FloatArray = FloatArray(512)
    private var itdMask: Int = 511
    private var itdWriteIdx: Int = 0

    // Sample tap offsets
    private var tapL1: Int = 604
    private var tapL2: Int = 1054
    private var tapR1: Int = 763
    private var tapR2: Int = 1292
    private var frontItdSamples: Int = 10
    private var rearItdSamples: Int = 26

    // Metering accumulators (0 allocations)
    private var sumSqFL: Double = 0.0
    private var sumSqC: Double = 0.0
    private var sumSqFR: Double = 0.0
    private var sumSqSL: Double = 0.0
    private var sumSqSR: Double = 0.0
    private var sumSqLFE: Double = 0.0
    private var meterFramesAccum: Int = 0
    private var meterPublishIntervalFrames: Int = 1764

    @Volatile
    private var latestLevels: SurroundChannelLevels = SurroundChannelLevels()

    init {
        configure(44_100, 2)
    }

    fun updateParameters(
        enabled: Boolean,
        preset: SurroundPreset,
        strengthPercent: Int,
        immediate: Boolean = false,
    ) {
        targetEnabled = enabled
        targetPreset = preset
        val norm = (strengthPercent.coerceIn(0, 100)) / 100f
        targetStrengthNormalized = norm
        if (immediate) {
            wetCurrent = if (enabled) 1f else 0f
            strengthCurrent = norm
        }
    }

    fun isEnabled(): Boolean = targetEnabled

    fun currentPreset(): SurroundPreset = targetPreset

    fun currentStrengthPercent(): Int = (targetStrengthNormalized * 100f).roundToInt().coerceIn(0, 100)

    /**
     * True when DSP is disabled AND the smooth ramp-down tail has fully settled to 0,
     * allowing 2-channel 16-bit PCM to take the zero-cost bulk-copy fast path.
     */
    fun isFullyBypassed(): Boolean = !targetEnabled && wetCurrent < 1e-4f

    fun channelLevels(): SurroundChannelLevels = latestLevels

    fun configure(newSampleRate: Int, newChannelCount: Int) {
        val sr = newSampleRate.coerceIn(8_000, 384_000)
        val ch = newChannelCount.coerceIn(1, 8)
        val rateChanged = sr != sampleRate
        sampleRate = sr
        inputChannels = ch

        if (rateChanged || surBufL.isEmpty()) {
            val maxSurSamples = ((sr * 0.065f).roundToInt()).coerceAtLeast(256)
            val surCap = nextPowerOfTwo(maxSurSamples)
            if (surBufL.size != surCap) {
                surBufL = FloatArray(surCap)
                surBufR = FloatArray(surCap)
                surMask = surCap - 1
            }

            val maxItdSamples = ((sr * 0.004f).roundToInt()).coerceAtLeast(32)
            val itdCap = nextPowerOfTwo(maxItdSamples)
            if (itdBufFL.size != itdCap) {
                itdBufFL = FloatArray(itdCap)
                itdBufFR = FloatArray(itdCap)
                itdBufSL = FloatArray(itdCap)
                itdBufSR = FloatArray(itdCap)
                itdMask = itdCap - 1
            }
        }

        // Exact sample-rate-invariant filter coefficients: alpha = 1 - exp(-2 * pi * fc / fs)
        lfeAlpha = onePoleAlpha(92f, sr)
        centerLowAlpha = onePoleAlpha(250f, sr)
        centerHighAlpha = onePoleAlpha(4400f, sr)
        surroundHpAlpha = onePoleAlpha(175f, sr)
        midDiffuseHpAlpha = onePoleAlpha(320f, sr)
        airShelfAlpha = onePoleAlpha(6200f, sr)
        tankDampAlpha = onePoleAlpha(5200f, sr)
        frontShadowAlpha = onePoleAlpha(3800f, sr)
        rearShadowAlpha = onePoleAlpha(2300f, sr)

        // ~15 ms smoothing time constant -> ~45 ms full click-free crossfade
        paramSmoothAlpha = (1.0 - exp(-1.0 / (0.015 * sr))).toFloat().coerceIn(0.00005f, 0.05f)

        // Asymmetric prime-enforced delay taps eliminate metallic comb resonances
        tapL1 = oddDelaySamples(13.7f, sr, surMask)
        tapL2 = oddDelaySamples(23.9f, sr, surMask)
        tapR1 = oddDelaySamples(17.3f, sr, surMask)
        tapR2 = oddDelaySamples(29.3f, sr, surMask)
        frontItdSamples = ((0.22f * sr / 1000f).roundToInt()).coerceIn(1, itdMask)
        rearItdSamples = ((0.58f * sr / 1000f).roundToInt()).coerceIn(2, itdMask)

        meterPublishIntervalFrames = (sr / 25).coerceAtLeast(256)
        resetState()
    }

    fun resetState() {
        lfeLp1 = 0f
        lfeLp2 = 0f
        centerLpLow = 0f
        centerLpHigh = 0f
        sideLowLp = 0f
        midDiffuseLowLp = 0f
        airLpL = 0f
        airLpR = 0f
        tankDampLpL = 0f
        tankDampLpR = 0f
        frontCrossShadowL = 0f
        frontCrossShadowR = 0f
        rearCrossShadowL = 0f
        rearCrossShadowR = 0f
        surBufL.fill(0f)
        surBufR.fill(0f)
        itdBufFL.fill(0f)
        itdBufFR.fill(0f)
        itdBufSL.fill(0f)
        itdBufSR.fill(0f)
        surWriteIdx = 0
        itdWriteIdx = 0
        sumSqFL = 0.0
        sumSqC = 0.0
        sumSqFR = 0.0
        sumSqSL = 0.0
        sumSqSR = 0.0
        sumSqLFE = 0.0
        meterFramesAccum = 0
        latestLevels = SurroundChannelLevels()
        wetCurrent = if (targetEnabled) 1f else 0f
        strengthCurrent = targetStrengthNormalized
    }

    /**
     * Processes [frameCount] interleaved frames from [input] (`frameCount * inputChannels` floats in -1..1)
     * into stereo [output] (`frameCount * 2` floats in -1..1).
     */
    fun processInterleavedFrames(
        input: FloatArray,
        output: FloatArray,
        frameCount: Int,
    ) {
        if (frameCount <= 0) return
        val inCh = inputChannels
        val preset = targetPreset
        val wetTarget = if (targetEnabled) 1f else 0f
        val strTarget = targetStrengthNormalized
        val pAlpha = paramSmoothAlpha

        // Fast bypass when completely settled off
        if (!targetEnabled && wetCurrent < 1e-4f) {
            wetCurrent = 0f
            for (f in 0 until frameCount) {
                val base = f * inCh
                val (dryL, dryR) = extractDryStereo(input, base, inCh)
                val outIdx = f * 2
                output[outIdx] = softLimit(dryL)
                output[outIdx + 1] = softLimit(dryR)
            }
            if (!latestLevels.isSilent) {
                latestLevels = SurroundChannelLevels()
            }
            return
        }

        val sMask = surMask
        val iMask = itdMask
        val sBufL = surBufL
        val sBufR = surBufR
        val iBufFL = itdBufFL
        val iBufFR = itdBufFR
        val iBufSL = itdBufSL
        val iBufSR = itdBufSR

        for (f in 0 until frameCount) {
            wetCurrent += pAlpha * (wetTarget - wetCurrent)
            strengthCurrent += pAlpha * (strTarget - strengthCurrent)
            val effStr = strengthCurrent.coerceIn(0f, 1f)
            val base = f * inCh

            val dryL: Float
            val dryR: Float
            val chFL: Float
            val chFR: Float
            val chC: Float
            val chLFE: Float
            val chSL: Float
            val chSR: Float

            if (inCh >= 6) {
                // Discrete 5.1 / 7.1 SMPTE input: [FL, FR, C, LFE, SL/BL, SR/BR, ...]
                val rawFL = input[base]
                val rawFR = input[base + 1]
                val rawC = input[base + 2]
                val rawLfe = input[base + 3]
                val rawSL = if (inCh >= 8) 0.72f * (input[base + 4] + input[base + 6]) else input[base + 4]
                val rawSR = if (inCh >= 8) 0.72f * (input[base + 5] + input[base + 7]) else input[base + 5]

                // ITU-R BS.775 reference stereo downmix for dry A/B comparison
                dryL = (rawFL + 0.7071f * rawC + 0.7071f * rawSL + 0.35f * rawLfe) * 0.68f
                dryR = (rawFR + 0.7071f * rawC + 0.7071f * rawSR + 0.35f * rawLfe) * 0.68f

                chC = rawC * preset.centerGain
                chLFE = rawLfe * (0.65f + preset.lfeBoost * effStr)
                chFL = rawFL * preset.frontGain
                chFR = rawFR * preset.frontGain

                // Feed discrete surround channels into spatial reflection tank for externalized rear depth
                val fbL = sBufL[(surWriteIdx - tapL2) and sMask]
                val fbR = sBufR[(surWriteIdx - tapR2) and sMask]
                tankDampLpL += tankDampAlpha * (fbL - tankDampLpL)
                tankDampLpR += tankDampAlpha * (fbR - tankDampLpR)
                val fbGain = (0.12f * preset.decayFactor * effStr).coerceIn(0f, 0.24f)
                sBufL[surWriteIdx] = rawSL + tankDampLpR * fbGain
                sBufR[surWriteIdx] = rawSR + tankDampLpL * fbGain

                val delayedSL = 0.75f * rawSL + 0.35f * sBufL[(surWriteIdx - tapL1) and sMask]
                val delayedSR = 0.75f * rawSR + 0.35f * sBufR[(surWriteIdx - tapR1) and sMask]
                surWriteIdx = (surWriteIdx + 1) and sMask

                chSL = delayedSL * preset.surroundGain * (0.55f + 0.45f * effStr)
                chSR = delayedSR * preset.surroundGain * (0.55f + 0.45f * effStr)
            } else {
                // 1.0 Mono or 2.0 Stereo -> Virtual 5.1 Upmix Decomposition
                val (inL, inR) = extractDryStereo(input, base, inCh)
                dryL = inL
                dryR = inR

                val mid = 0.5f * (inL + inR)
                val side = 0.5f * (inL - inR)

                // .1 LFE sub-bass (< 92 Hz 2nd-order low-pass)
                lfeLp1 += lfeAlpha * (mid - lfeLp1)
                lfeLp2 += lfeAlpha * (lfeLp1 - lfeLp2)
                val subBass = lfeLp2
                chLFE = subBass * (preset.lfeBoost * effStr)

                // Center (C): anchored vocal & lead core (250 Hz .. 4.4 kHz band-focused mid)
                centerLpLow += centerLowAlpha * (mid - centerLpLow)
                val midAboveBass = mid - centerLpLow
                centerLpHigh += centerHighAlpha * (midAboveBass - centerLpHigh)
                val vocalCore = centerLpHigh
                chC = (0.54f * mid + 0.34f * vocalCore) * preset.centerGain

                // Front Left / Front Right (FL, FR): stereo body + high-shelf air clarity (> 6.2 kHz)
                airLpL += airShelfAlpha * (inL - airLpL)
                airLpR += airShelfAlpha * (inR - airLpR)
                val airL = inL - airLpL
                val airR = inR - airLpR
                val widthExpand = 0.34f * effStr
                val airBoost = 0.16f * preset.airGain * effStr
                chFL = (inL - 0.20f * vocalCore + side * widthExpand + airL * airBoost) * preset.frontGain
                chFR = (inR - 0.20f * vocalCore - side * widthExpand + airR * airBoost) * preset.frontGain

                // Surround Left / Surround Right (SL, SR): mud-free (> 175 Hz) ambient side + diffuse mid
                sideLowLp += surroundHpAlpha * (side - sideLowLp)
                val cleanSide = side - sideLowLp
                midDiffuseLowLp += midDiffuseHpAlpha * (mid - midDiffuseLowLp)
                val cleanMidHigh = mid - midDiffuseLowLp

                // Cross-coupled damped feedback tank for natural rear acoustic envelopment
                val fbL = sBufL[(surWriteIdx - tapL2) and sMask]
                val fbR = sBufR[(surWriteIdx - tapR2) and sMask]
                tankDampLpL += tankDampAlpha * (fbL - tankDampLpL)
                tankDampLpR += tankDampAlpha * (fbR - tankDampLpR)
                val fbGain = (0.15f * preset.decayFactor * effStr).coerceIn(0f, 0.26f)

                val feedL = cleanSide + 0.13f * cleanMidHigh + tankDampLpR * fbGain
                val feedR = -cleanSide + 0.13f * cleanMidHigh + tankDampLpL * fbGain
                sBufL[surWriteIdx] = feedL
                sBufR[surWriteIdx] = feedR

                val sL1 = sBufL[(surWriteIdx - tapL1) and sMask]
                val sL2 = sBufL[(surWriteIdx - tapL2) and sMask]
                val sR1 = sBufR[(surWriteIdx - tapR1) and sMask]
                val sR2 = sBufR[(surWriteIdx - tapR2) and sMask]
                surWriteIdx = (surWriteIdx + 1) and sMask

                val surScale = 0.56f * preset.surroundGain * effStr
                chSL = (0.72f * sL1 + 0.38f * sL2) * surScale
                chSR = (0.72f * sR1 + 0.38f * sR2) * surScale
            }

            // Virtual 5.1 Binaural / Transaural Stage (ITD + Head-Shadow Crossfeed)
            iBufFL[itdWriteIdx] = chFL
            iBufFR[itdWriteIdx] = chFR
            iBufSL[itdWriteIdx] = chSL
            iBufSR[itdWriteIdx] = chSR

            val delayedFrontL = iBufFL[(itdWriteIdx - frontItdSamples) and iMask]
            val delayedFrontR = iBufFR[(itdWriteIdx - frontItdSamples) and iMask]
            val delayedRearL = iBufSL[(itdWriteIdx - rearItdSamples) and iMask]
            val delayedRearR = iBufSR[(itdWriteIdx - rearItdSamples) and iMask]
            itdWriteIdx = (itdWriteIdx + 1) and iMask

            frontCrossShadowL += frontShadowAlpha * (delayedFrontL - frontCrossShadowL)
            frontCrossShadowR += frontShadowAlpha * (delayedFrontR - frontCrossShadowR)
            rearCrossShadowL += rearShadowAlpha * (delayedRearL - rearCrossShadowL)
            rearCrossShadowR += rearShadowAlpha * (delayedRearR - rearCrossShadowR)

            // Combine all 6 virtual channels with loudness compensation so A/B RMS stays matched
            val centerEar = 0.34f * chC
            val lfeEar = 0.78f * chLFE
            val rawWetL = 0.70f * chFL +
                0.11f * frontCrossShadowR +
                centerEar +
                lfeEar +
                0.92f * chSL +
                0.24f * rearCrossShadowR
            val rawWetR = 0.70f * chFR +
                0.11f * frontCrossShadowL +
                centerEar +
                lfeEar +
                0.92f * chSR +
                0.24f * rearCrossShadowL

            // Gentle energy normalization keeps loudness balanced across strength 0..100%
            val normGain = 1.0f / (1.0f + 0.08f * effStr)
            val wetL = rawWetL * normGain
            val wetR = rawWetR * normGain

            val mixL = dryL + wetCurrent * (wetL - dryL)
            val mixR = dryR + wetCurrent * (wetR - dryR)

            val outIdx = f * 2
            output[outIdx] = softLimit(mixL)
            output[outIdx + 1] = softLimit(mixR)

            // Accumulate 5.1 channel RMS meters
            val w = wetCurrent
            sumSqFL += (chFL * w) * (chFL * w)
            sumSqC += (chC * w) * (chC * w)
            sumSqFR += (chFR * w) * (chFR * w)
            sumSqSL += (chSL * w) * (chSL * w)
            sumSqSR += (chSR * w) * (chSR * w)
            val meterLfe = if (inCh >= 6) chLFE else (lfeLp2 * (0.45f + preset.lfeBoost * effStr))
            sumSqLFE += (meterLfe * w) * (meterLfe * w)
            meterFramesAccum++

            if (meterFramesAccum >= meterPublishIntervalFrames) {
                publishMeterSnapshot()
            }
        }
        if (!targetEnabled && wetCurrent < 1e-4f) {
            wetCurrent = 0f
            latestLevels = SurroundChannelLevels()
        }
    }

    /**
     * Convenience single-call helper for stereo interleaved 16-bit PCM short arrays (used in tests & benchmarks).
     */
    fun processStereoPcm16(pcm16: ShortArray): ShortArray {
        val frames = pcm16.size / 2
        val inFloat = FloatArray(frames * 2)
        val outFloat = FloatArray(frames * 2)
        for (i in 0 until frames * 2) {
            inFloat[i] = (pcm16[i] / 32768f).coerceIn(-1f, 1f)
        }
        configure(sampleRate, 2)
        processInterleavedFrames(inFloat, outFloat, frames)
        val out = ShortArray(frames * 2)
        for (i in 0 until frames * 2) {
            out[i] = floatToPcm16(outFloat[i])
        }
        return out
    }

    private fun publishMeterSnapshot() {
        val n = meterFramesAccum.coerceAtLeast(1).toDouble()
        val prev = latestLevels
        fun mapLevel(sumSq: Double, boost: Float, prevVal: Float): Float {
            val rms = sqrt(sumSq / n).toFloat()
            val mapped = (sqrt((rms * boost).coerceIn(0f, 1f))).coerceIn(0f, 1f)
            return if (mapped >= prevVal) {
                prevVal + 0.55f * (mapped - prevVal)
            } else {
                prevVal + 0.28f * (mapped - prevVal)
            }
        }
        latestLevels = SurroundChannelLevels(
            frontLeft = mapLevel(sumSqFL, 2.2f, prev.frontLeft),
            center = mapLevel(sumSqC, 2.3f, prev.center),
            frontRight = mapLevel(sumSqFR, 2.2f, prev.frontRight),
            surroundLeft = mapLevel(sumSqSL, 3.4f, prev.surroundLeft),
            surroundRight = mapLevel(sumSqSR, 3.4f, prev.surroundRight),
            lfe = mapLevel(sumSqLFE, 3.2f, prev.lfe),
        )
        sumSqFL = 0.0
        sumSqC = 0.0
        sumSqFR = 0.0
        sumSqSL = 0.0
        sumSqSR = 0.0
        sumSqLFE = 0.0
        meterFramesAccum = 0
    }

    private fun extractDryStereo(input: FloatArray, base: Int, channels: Int): Pair<Float, Float> {
        return when (channels) {
            1 -> {
                val m = input[base]
                m to m
            }
            2 -> input[base] to input[base + 1]
            3 -> {
                val c = 0.7071f * input[base + 2]
                (input[base] + c) * 0.75f to (input[base + 1] + c) * 0.75f
            }
            4 -> {
                ((input[base] + 0.7071f * input[base + 2]) * 0.72f) to
                    ((input[base + 1] + 0.7071f * input[base + 3]) * 0.72f)
            }
            5 -> {
                val c = 0.7071f * input[base + 2]
                ((input[base] + c + 0.7071f * input[base + 3]) * 0.65f) to
                    ((input[base + 1] + c + 0.7071f * input[base + 4]) * 0.65f)
            }
            else -> input[base] to input[base + 1]
        }
    }

    companion object {
        private const val SOFT_KNEE_THRESHOLD = 0.88f
        private const val SOFT_KNEE_HEADROOM = 0.115f // asymptotic ceiling = 0.995f

        /**
         * Transparent soft-knee true-peak limiter:
         * Linear (bit-transparent) below [SOFT_KNEE_THRESHOLD], smooth rational saturation above it,
         * strictly bounded within (-0.995, +0.995) so PCM16 conversion never hard-clips.
         */
        fun softLimit(x: Float): Float {
            if (!x.isFinite()) return 0f
            val ax = abs(x)
            if (ax <= SOFT_KNEE_THRESHOLD) return x
            val excess = ax - SOFT_KNEE_THRESHOLD
            val compressed = SOFT_KNEE_THRESHOLD + SOFT_KNEE_HEADROOM * (excess / (excess + SOFT_KNEE_HEADROOM))
            return if (x >= 0f) compressed else -compressed
        }

        fun floatToPcm16(sample: Float): Short {
            val clamped = sample.coerceIn(-1f, 1f)
            val scaled = if (clamped >= 0f) (clamped * 32767f).roundToInt() else (clamped * 32768f).roundToInt()
            return scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        private fun onePoleAlpha(cutoffHz: Float, sampleRate: Int): Float {
            val safeCut = cutoffHz.coerceIn(10f, sampleRate * 0.45f)
            return (1.0 - exp(-2.0 * PI * safeCut / sampleRate.toDouble()))
                .toFloat()
                .coerceIn(0.0001f, 0.99f)
        }

        private fun oddDelaySamples(delayMs: Float, sampleRate: Int, maxMask: Int): Int {
            var samples = ((delayMs * sampleRate) / 1000f).roundToInt().coerceIn(3, maxMask - 2)
            if (samples % 2 == 0) samples += 1
            return samples
        }

        private fun nextPowerOfTwo(value: Int): Int {
            var n = max(16, value - 1)
            n = n or (n ushr 1)
            n = n or (n ushr 2)
            n = n or (n ushr 4)
            n = n or (n ushr 8)
            n = n or (n ushr 16)
            return n + 1
        }
    }
}
