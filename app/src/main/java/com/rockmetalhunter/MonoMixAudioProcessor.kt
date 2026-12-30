package com.rockmetalhunter

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Mixes left and right stereo channels to mono and routes the mixed signal
 * to the selected physical output channel. Mode 0 keeps normal stereo.
 */
@UnstableApi
class MonoMixAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var mode: Int = 0
        set(value) { field = value.coerceIn(0, 2) }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.channelCount == 2 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
             inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        val currentMode = mode

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                inputBuffer.order(ByteOrder.nativeOrder())
                while (inputBuffer.remaining() >= 4) {
                    val left = inputBuffer.short.toInt()
                    val right = inputBuffer.short.toInt()
                    if (currentMode == 0) {
                        output.putShort(left.toShort())
                        output.putShort(right.toShort())
                    } else {
                        // Averaging avoids clipping while retaining content panned
                        // exclusively to either side of the original stereo mix.
                        val mono = ((left + right) / 2).toShort()
                        output.putShort(if (currentMode == 1) mono else 0)
                        output.putShort(if (currentMode == 2) mono else 0)
                    }
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                inputBuffer.order(ByteOrder.nativeOrder())
                while (inputBuffer.remaining() >= 8) {
                    val left = inputBuffer.float
                    val right = inputBuffer.float
                    if (currentMode == 0) {
                        output.putFloat(left)
                        output.putFloat(right)
                    } else {
                        val mono = ((left + right) * 0.5f).coerceIn(-1f, 1f)
                        output.putFloat(if (currentMode == 1) mono else 0f)
                        output.putFloat(if (currentMode == 2) mono else 0f)
                    }
                }
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }
}
