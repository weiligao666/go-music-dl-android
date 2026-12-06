package com.gomusicdl.android.player

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Log
import com.gomusicdl.android.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

data class AudioEffectsRuntimeInfo(
    val attachedSessionId: Int = 0,
    val isEqualizerSupported: Boolean = false,
    val bandCenterFreqHz: List<Int> = DEFAULT_BAND_FREQS_HZ,
    val minBandLevelMb: Int = -1200,
    val maxBandLevelMb: Int = 1200,
    val hasBassBoost: Boolean = false,
    val hasLevelingEngine: Boolean = false,
) {
    companion object {
        val DEFAULT_BAND_FREQS_HZ: List<Int> = listOf(60, 230, 910, 3600, 14000)
    }
}

/**
 * Manages Android native AudioEffects attached to ExoPlayer's audio session:
 * - Multi-band Equalizer (maps 5-band UI curves onto any device's hardware band count)
 * - BassBoost (0..1000 strength)
 * - Cross-track Volume Leveling (DynamicsProcessing gentle limiter + makeup gain on API 28+,
 *   gracefully falling back to LoudnessEnhancer on older/OEM devices).
 *
 * Every DSP call is wrapped in [runCatching] so OEM audio driver quirks can never disrupt playback.
 */
class AudioEffectsController {

    private var sessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var lastSettings: AppSettings = AppSettings()

    @Synchronized
    fun attach(audioSessionId: Int, settings: AppSettings) {
        lastSettings = settings
        if (audioSessionId <= 0) return
        if (sessionId == audioSessionId && (equalizer != null || dynamicsProcessing != null || loudnessEnhancer != null)) {
            applySettings(settings)
            return
        }
        releaseInternal()
        sessionId = audioSessionId

        var eqSupported = false
        var minMb = -1200
        var maxMb = 1200
        var freqHz = AudioEffectsRuntimeInfo.DEFAULT_BAND_FREQS_HZ

        runCatching {
            val eq = Equalizer(0, audioSessionId)
            val bands = eq.numberOfBands.toInt()
            if (bands > 0) {
                val range = eq.bandLevelRange
                if (range != null && range.size >= 2) {
                    minMb = range[0].toInt()
                    maxMb = range[1].toInt()
                }
                val deviceFreqs = (0 until bands).map { idx -> (eq.getCenterFreq(idx.toShort()) / 1000).coerceAtLeast(20) }
                if (deviceFreqs.size == 5) {
                    freqHz = deviceFreqs
                }
                equalizer = eq
                eqSupported = true
            } else {
                eq.release()
            }
        }.onFailure {
            Log.w(TAG, "Equalizer init failed: ${it.javaClass.simpleName}")
        }

        val hasBass = runCatching {
            val bb = BassBoost(0, audioSessionId)
            if (bb.strengthSupported) {
                bassBoost = bb
                true
            } else {
                bb.release()
                false
            }
        }.getOrDefault(false)

        var hasLeveler = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            hasLeveler = runCatching {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    1,
                    false, 0,
                    false, 0,
                    false, 0,
                    true,
                ).build()
                val dp = DynamicsProcessing(0, audioSessionId, cfg)
                // Gentle makeup gain + soft peak limiter keeps quiet tracks audible and prevents loud tracks from clipping.
                dp.setInputGainAllChannelsTo(3.0f)
                val limiter = DynamicsProcessing.Limiter(
                    true,  // inUse
                    true,  // enabled
                    0,     // linkGroup
                    5.0f,  // attackTimeMs
                    80.0f, // releaseTimeMs
                    4.0f,  // ratio
                    -2.5f, // thresholdDb
                    0.5f,  // postGainDb
                )
                dp.setLimiterAllChannelsTo(limiter)
                dp.enabled = false
                dynamicsProcessing = dp
                true
            }.onFailure {
                Log.w(TAG, "DynamicsProcessing init failed, falling back: ${it.javaClass.simpleName}")
            }.getOrDefault(false)
        }

        if (!hasLeveler) {
            hasLeveler = runCatching {
                val le = LoudnessEnhancer(audioSessionId)
                le.setTargetGain(250) // +2.5 dB safe boost
                le.enabled = false
                loudnessEnhancer = le
                true
            }.onFailure {
                Log.w(TAG, "LoudnessEnhancer init failed: ${it.javaClass.simpleName}")
            }.getOrDefault(false)
        }

        _runtimeInfo.value = AudioEffectsRuntimeInfo(
            attachedSessionId = audioSessionId,
            isEqualizerSupported = eqSupported,
            bandCenterFreqHz = freqHz,
            minBandLevelMb = minMb,
            maxBandLevelMb = maxMb,
            hasBassBoost = hasBass,
            hasLevelingEngine = hasLeveler,
        )
        applySettings(settings)
    }

    @Synchronized
    fun applySettings(settings: AppSettings) {
        lastSettings = settings
        val eq = equalizer
        if (eq != null) {
            runCatching {
                val bands = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val minMb = range?.getOrNull(0)?.toInt() ?: -1200
                val maxMb = range?.getOrNull(1)?.toInt() ?: 1200
                if (settings.eqEnabled && bands > 0) {
                    val mapped = mapFiveBandLevelsToDeviceBands(
                        fiveBandsMb = settings.normalizedEqBands,
                        deviceBandCount = bands,
                        minMb = minMb,
                        maxMb = maxMb,
                    )
                    for (i in 0 until bands) {
                        eq.setBandLevel(i.toShort(), mapped[i])
                    }
                }
                eq.enabled = settings.eqEnabled
            }.onFailure {
                Log.w(TAG, "Equalizer apply failed: ${it.javaClass.simpleName}")
            }
        }

        val bb = bassBoost
        if (bb != null) {
            runCatching {
                val strength = settings.bassBoostStrength.coerceIn(0, 1000)
                val active = settings.eqEnabled && strength > 0
                if (active) {
                    bb.setStrength(strength.toShort())
                }
                bb.enabled = active
            }.onFailure {
                Log.w(TAG, "BassBoost apply failed: ${it.javaClass.simpleName}")
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dynamicsProcessing?.let { dp ->
                runCatching { dp.enabled = settings.volumeLevelingEnabled }
            }
        }
        loudnessEnhancer?.let { le ->
            runCatching {
                if (settings.volumeLevelingEnabled) le.setTargetGain(250)
                le.enabled = settings.volumeLevelingEnabled
            }
        }
    }

    @Synchronized
    fun release() {
        releaseInternal()
        _runtimeInfo.value = AudioEffectsRuntimeInfo()
    }

    private fun releaseInternal() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dynamicsProcessing?.release() }
        }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        dynamicsProcessing = null
        loudnessEnhancer = null
        sessionId = 0
    }

    companion object {
        private const val TAG = "GoMusicAudioFx"

        private val _runtimeInfo = MutableStateFlow(AudioEffectsRuntimeInfo())
        val runtimeInfo: StateFlow<AudioEffectsRuntimeInfo> = _runtimeInfo.asStateFlow()

        /**
         * Maps standardized 5-band millibel curves onto a device's actual Equalizer band count
         * using smooth linear interpolation, clamped to hardware [minMb, maxMb].
         */
        fun mapFiveBandLevelsToDeviceBands(
            fiveBandsMb: List<Int>,
            deviceBandCount: Int,
            minMb: Int,
            maxMb: Int,
        ): List<Short> {
            if (deviceBandCount <= 0) return emptyList()
            val src = List(5) { idx -> (fiveBandsMb.getOrNull(idx) ?: 0).coerceIn(minMb, maxMb) }
            if (deviceBandCount == 5) {
                return src.map { it.toShort() }
            }
            if (deviceBandCount == 1) {
                return listOf(src[2].toShort())
            }
            return List(deviceBandCount) { i ->
                val pos = i.toFloat() * 4f / (deviceBandCount - 1).toFloat()
                val lo = pos.toInt().coerceIn(0, 4)
                val hi = (lo + 1).coerceIn(0, 4)
                val frac = pos - lo
                val interp = src[lo] + (src[hi] - src[lo]) * frac
                interp.roundToInt().coerceIn(minMb, maxMb).toShort()
            }
        }

        fun formatFreqLabel(hz: Int): String = when {
            hz >= 1000 -> {
                val khz = hz / 1000.0
                if (hz % 1000 == 0) "${hz / 1000}kHz" else String.format(java.util.Locale.ROOT, "%.1fkHz", khz)
            }
            else -> "${hz}Hz"
        }
    }
}
