package com.gomusicdl.android.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SurroundPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SurroundRuntimeState(
    val isPipelineAttached: Boolean = false,
    val sampleRateHz: Int = 0,
    val inputChannelCount: Int = 0,
    val enabled: Boolean = false,
    val preset: SurroundPreset = SurroundPreset.SURROUND_51,
    val strengthPercent: Int = AppSettings.DEFAULT_SURROUND_STRENGTH,
    val levels: SurroundChannelLevels = SurroundChannelLevels(),
)

/**
 * Media3 ExoPlayer [AudioProcessor] hosting [SurroundDspEngine] directly in the PCM render pipeline.
 *
 * Stays registered in `AudioProcessingPipeline` for all supported PCM formats so toggling
 * "沉浸环绕声 (Surround Audio)" mid-song performs a seamless 45 ms wet/dry crossfade without
 * pausing, seeking, or rebuffering. When disabled and ramped down, 2-channel 16-bit PCM uses
 * a direct bulk buffer copy with near-zero CPU cost.
 */
@OptIn(UnstableApi::class)
class SurroundAudioProcessor : BaseAudioProcessor() {

    // Set by the sink on the same render thread, before a buffer enters the pipeline.
    internal var presentationUs = -1L
    internal var streamOffsetUs = 0L

    private fun publishWaveform(output: ByteBuffer, rate: Int) {
        if (presentationUs < 0L) return
        PlaybackWaveform.capture(output, rate, presentationUs, streamOffsetUs)
        presentationUs += output.remaining() / 4 * 1_000_000L / rate
    }

    private val engine = SurroundDspEngine()
    private var scratchIn: FloatArray = FloatArray(4096)
    private var scratchOut: FloatArray = FloatArray(4096)

    fun applySettings(settings: AppSettings) {
        engine.updateParameters(
            enabled = settings.surroundEnabled,
            preset = settings.surroundPreset,
            strengthPercent = settings.normalizedSurroundStrength,
        )
        publishRuntimeState(levels = if (settings.surroundEnabled) engine.channelLevels() else SurroundChannelLevels())
    }

    override fun onConfigure(pendingInputAudioFormat: AudioFormat): AudioFormat {
        val sr = pendingInputAudioFormat.sampleRate
        val ch = pendingInputAudioFormat.channelCount
        val enc = pendingInputAudioFormat.encoding
        if (sr !in 8_000..384_000 || ch !in 1..8 || !isSupportedEncoding(enc)) {
            return AudioFormat.NOT_SET
        }
        return AudioFormat(sr, 2, C.ENCODING_PCM_16BIT)
    }

    override fun onFlush() {
        if (inputAudioFormat != AudioFormat.NOT_SET) {
            engine.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
            publishRuntimeState(
                attached = true,
                sampleRate = inputAudioFormat.sampleRate,
                channels = inputAudioFormat.channelCount,
                levels = SurroundChannelLevels(),
            )
        }
    }

    override fun onReset() {
        engine.resetState()
        publishRuntimeState(
            attached = false,
            sampleRate = 0,
            channels = 0,
            levels = SurroundChannelLevels(),
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val inFormat = inputAudioFormat
        val inChannels = inFormat.channelCount
        val bytesPerSample = bytesPerSample(inFormat.encoding)
        val frameSize = bytesPerSample * inChannels
        if (frameSize <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val frameCount = remaining / frameSize
        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val outBytes = frameCount * 4 // 2 channels * 2 bytes (PCM 16-bit)
        val outBuf = replaceOutputBuffer(outBytes)

        // Ultra-fast zero-DSP bulk copy when disabled, settled, and already 16-bit stereo
        if (engine.isFullyBypassed() && inChannels == 2 && inFormat.encoding == C.ENCODING_PCM_16BIT) {
            val exactBytes = frameCount * 4
            if (remaining == exactBytes) {
                outBuf.put(inputBuffer)
            } else {
                val oldLimit = inputBuffer.limit()
                inputBuffer.limit(inputBuffer.position() + exactBytes)
                outBuf.put(inputBuffer)
                inputBuffer.limit(oldLimit)
                inputBuffer.position(oldLimit)
            }
            outBuf.flip()
            publishWaveform(outBuf, inFormat.sampleRate)
            return
        }

        ensureScratchCapacity(frameCount, inChannels)
        decodeToFloat(inputBuffer, inFormat.encoding, frameCount * inChannels, scratchIn)
        // Consume any trailing fractional byte alignment defensively
        if (inputBuffer.hasRemaining()) {
            inputBuffer.position(inputBuffer.limit())
        }

        engine.processInterleavedFrames(scratchIn, scratchOut, frameCount)

        outBuf.order(ByteOrder.LITTLE_ENDIAN)
        val totalOutSamples = frameCount * 2
        for (i in 0 until totalOutSamples) {
            outBuf.putShort(SurroundDspEngine.floatToPcm16(scratchOut[i]))
        }
        outBuf.flip()
        publishWaveform(outBuf, inFormat.sampleRate)

        publishRuntimeState(
            attached = true,
            sampleRate = inFormat.sampleRate,
            channels = inChannels,
            levels = engine.channelLevels(),
        )
    }

    private fun ensureScratchCapacity(frameCount: Int, inChannels: Int) {
        val neededIn = frameCount * inChannels
        if (scratchIn.size < neededIn) {
            scratchIn = FloatArray(neededIn + 1024)
        }
        val neededOut = frameCount * 2
        if (scratchOut.size < neededOut) {
            scratchOut = FloatArray(neededOut + 1024)
        }
    }

    private fun decodeToFloat(
        buf: ByteBuffer,
        encoding: Int,
        sampleCount: Int,
        dest: FloatArray,
    ) {
        val prevOrder = buf.order()
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                buf.order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until sampleCount) {
                    dest[i] = (buf.short / 32768f).coerceIn(-1f, 1f)
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                buf.order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until sampleCount) {
                    val v = buf.float
                    dest[i] = if (v.isFinite()) v.coerceIn(-1.25f, 1.25f) else 0f
                }
            }
            C.ENCODING_PCM_24BIT -> {
                for (i in 0 until sampleCount) {
                    val b0 = buf.get().toInt() and 0xFF
                    val b1 = buf.get().toInt() and 0xFF
                    val b2 = buf.get().toInt() // sign-extended MSB
                    val s24 = (b2 shl 16) or (b1 shl 8) or b0
                    dest[i] = (s24 / 8_388_608f).coerceIn(-1f, 1f)
                }
            }
            C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
                for (i in 0 until sampleCount) {
                    val b2 = buf.get().toInt() // sign-extended MSB
                    val b1 = buf.get().toInt() and 0xFF
                    val b0 = buf.get().toInt() and 0xFF
                    val s24 = (b2 shl 16) or (b1 shl 8) or b0
                    dest[i] = (s24 / 8_388_608f).coerceIn(-1f, 1f)
                }
            }
            C.ENCODING_PCM_32BIT -> {
                buf.order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until sampleCount) {
                    dest[i] = (buf.int / 2_147_483_648f).coerceIn(-1f, 1f)
                }
            }
            C.ENCODING_PCM_32BIT_BIG_ENDIAN -> {
                buf.order(ByteOrder.BIG_ENDIAN)
                for (i in 0 until sampleCount) {
                    dest[i] = (buf.int / 2_147_483_648f).coerceIn(-1f, 1f)
                }
            }
            else -> {
                for (i in 0 until sampleCount) dest[i] = 0f
            }
        }
        buf.order(prevOrder)
    }

    private fun publishRuntimeState(
        attached: Boolean = _runtimeState.value.isPipelineAttached,
        sampleRate: Int = _runtimeState.value.sampleRateHz,
        channels: Int = _runtimeState.value.inputChannelCount,
        levels: SurroundChannelLevels = _runtimeState.value.levels,
    ) {
        _runtimeState.value = SurroundRuntimeState(
            isPipelineAttached = attached,
            sampleRateHz = sampleRate,
            inputChannelCount = channels,
            enabled = engine.isEnabled(),
            preset = engine.currentPreset(),
            strengthPercent = engine.currentStrengthPercent(),
            levels = levels,
        )
    }

    companion object {
        private val _runtimeState = MutableStateFlow(SurroundRuntimeState())
        val runtimeState: StateFlow<SurroundRuntimeState> = _runtimeState.asStateFlow()

        fun isSupportedEncoding(encoding: Int): Boolean = when (encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_24BIT_BIG_ENDIAN,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_32BIT_BIG_ENDIAN,
            C.ENCODING_PCM_FLOAT -> true
            else -> false
        }

        fun bytesPerSample(encoding: Int): Int = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
    }
}
