package com.rockmetalhunter

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Folds stereo PCM toward one ear without changing ExoPlayer's global volume.
 * At the center the original stereo signal is passed through unchanged.
 */
@OptIn(UnstableApi::class)
class StereoChannelProcessor : AudioProcessor {
    @Volatile
    var balance: Float = 0f
        set(value) { field = value.coerceIn(-1f, 1f) }

    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        outputFormat = if (
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.channelCount == 2
        ) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
        return outputFormat
    }

    override fun isActive(): Boolean = outputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!isActive() || !inputBuffer.hasRemaining()) return
        val bytes = inputBuffer.remaining()
        val output = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        val input = inputBuffer.slice().order(ByteOrder.nativeOrder())
        val amount = balance
        if (outputFormat.encoding == C.ENCODING_PCM_FLOAT) {
            while (input.remaining() >= 8) {
                val left = input.float
                val right = input.float
                if (amount == 0f) {
                    output.putFloat(left)
                    output.putFloat(right)
                } else {
                    val mono = (left + right) / 2f
                    val t = kotlin.math.abs(amount)
                    val outLeft: Float
                    val outRight: Float
                    if (amount < 0f) {
                        outLeft = left * (1f - t) + mono * t
                        outRight = right * (1f - t)
                    } else {
                        outLeft = left * (1f - t)
                        outRight = right * (1f - t) + mono * t
                    }
                    output.putFloat(outLeft.coerceIn(-1f, 1f))
                    output.putFloat(outRight.coerceIn(-1f, 1f))
                }
            }
        } else {
            while (input.remaining() >= 4) {
                val left = input.short.toInt()
                val right = input.short.toInt()
                if (amount == 0f) {
                    output.putShort(left.toShort())
                    output.putShort(right.toShort())
                } else {
                    val mono = (left + right) / 2f
                    val t = kotlin.math.abs(amount)
                    val outLeft: Float
                    val outRight: Float
                    if (amount < 0f) {
                        outLeft = left * (1f - t) + mono * t
                        outRight = right * (1f - t)
                    } else {
                        outLeft = left * (1f - t)
                        outRight = right * (1f - t) + mono * t
                    }
                    output.putShort(outLeft.roundToInt().coerceIn(-32768, 32767).toShort())
                    output.putShort(outRight.roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
        outputBuffer = output
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val output = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return output
    }

    override fun isEnded(): Boolean = inputEnded && !outputBuffer.hasRemaining()

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
    }

    override fun reset() {
        flush()
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
        balance = 0f
    }
}
