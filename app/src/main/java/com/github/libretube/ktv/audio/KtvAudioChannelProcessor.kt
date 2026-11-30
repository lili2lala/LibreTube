package com.github.libretube.ktv.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * KTV stereo channel / vocal routing mode executed in real time inside ExoPlayer's audio pipeline.
 *
 * - [STEREO]: Original unmodified stereo mix.
 * - [LEFT_ONLY]: Routes Left channel to both L+R (common for dual-channel KTV tracks).
 * - [RIGHT_ONLY]: Routes Right channel to both L+R (common for dual-channel KTV tracks).
 * - [VOCAL_REDUCE]: Center-channel phase cancellation ((L - R) / 2) to attenuate lead vocals
 *   on standard stereo music videos without restarting playback.
 */
enum class KtvAudioChannelMode {
    STEREO,
    LEFT_ONLY,
    RIGHT_ONLY,
    VOCAL_REDUCE;

    fun next(): KtvAudioChannelMode = when (this) {
        STEREO -> VOCAL_REDUCE
        VOCAL_REDUCE -> LEFT_ONLY
        LEFT_ONLY -> RIGHT_ONLY
        RIGHT_ONLY -> STEREO
    }

    companion object {
        fun fromStoredName(name: String?): KtvAudioChannelMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: STEREO
        }
    }
}

/**
 * Lightweight, zero-latency Media3 [BaseAudioProcessor] supporting instant KTV channel switching
 * and real-time center-channel vocal attenuation across Android 5.0+ (API 21–36).
 */
@OptIn(UnstableApi::class)
class KtvAudioChannelProcessor : BaseAudioProcessor() {

    @Volatile
    var channelMode: KtvAudioChannelMode = KtvAudioChannelMode.STEREO

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        // Keep the processor active for stereo 16-bit PCM so runtime mode changes take effect
        // instantaneously without rebuilding the ExoPlayer audio sink or interrupting playback.
        return if (
            inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount == 2
        ) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val currentMode = channelMode
        val outputBuffer = replaceOutputBuffer(remaining)

        if (currentMode == KtvAudioChannelMode.STEREO) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        // Process 2-channel 16-bit little-endian PCM frames (4 bytes per frame: L_lo, L_hi, R_lo, R_hi).
        var position = inputBuffer.position()
        val limit = inputBuffer.limit()
        while (position + 3 < limit) {
            val left = inputBuffer.getShort(position).toInt()
            val right = inputBuffer.getShort(position + 2).toInt()

            val outLeft: Short
            val outRight: Short
            when (currentMode) {
                KtvAudioChannelMode.LEFT_ONLY -> {
                    val sample = left.toShort()
                    outLeft = sample
                    outRight = sample
                }

                KtvAudioChannelMode.RIGHT_ONLY -> {
                    val sample = right.toShort()
                    outLeft = sample
                    outRight = sample
                }

                KtvAudioChannelMode.VOCAL_REDUCE -> {
                    // Subtract center-panned vocals: (L - R) / 2, clamped to 16-bit signed range.
                    val diff = ((left - right) / 2).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    val sample = diff.toShort()
                    outLeft = sample
                    outRight = sample
                }

                KtvAudioChannelMode.STEREO -> {
                    outLeft = left.toShort()
                    outRight = right.toShort()
                }
            }

            outputBuffer.putShort(outLeft)
            outputBuffer.putShort(outRight)
            position += 4
        }

        // Copy any trailing partial bytes safely if present.
        while (position < limit) {
            outputBuffer.put(inputBuffer.get(position))
            position++
        }

        inputBuffer.position(limit)
        outputBuffer.flip()
    }
}
