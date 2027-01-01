package com.rockmetalhunter

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.min

/**
 * Six synchronized PCM stems mixed into one AudioTrack clock.
 * Every source is validated before playback so a malformed or truncated stem
 * cannot silently shift the mix.
 */
internal class StemPcmMixer(files: List<File>) : Closeable {
    private data class Wav(val file: RandomAccessFile, val dataOffset: Long, val dataBytes: Long,
                           val sampleRate: Int, val channels: Int, val bits: Int) {
        val frames: Long get() = dataBytes / (channels * (bits / 8))
    }

    private val wavs: List<Wav>
    private val lock = Object()
    private val volumes = FloatArray(6) { 1f }
    private val sampleRate: Int
    private val channels: Int
    private val totalFrames: Long
    private val chunkFrames = 512
    // Keep the existing -6 dB mix headroom, then use a short look-ahead limiter
    // to catch correlated peaks without hard clipping the waveform.
    private val mixHeadroom = 0.5f
    private val limiterCeiling = 0.96f
    private val limiterReleaseSeconds = 0.08f
    private val audioTrack: AudioTrack
    private var worker: Thread? = null
    @Volatile private var playing = false
    @Volatile private var released = false
    private var requestedSeek: Long? = null
    @Volatile private var baseFrame = 0L
    @Volatile private var endReached = false

    init {
        if (files.size != 6) throw IOException("Ожидается ровно шесть WAV-дорожек.")
        val opened = ArrayList<Wav>()
        try {
            files.forEach { opened.add(openWav(it)) }
            val first = opened.first()
            if (first.channels != 2 || first.bits != 16)
                throw IOException("Нужен стерео WAV PCM 16-bit.")
            if (opened.any { it.sampleRate != first.sampleRate || it.channels != first.channels || it.bits != first.bits })
                throw IOException("У дорожек различаются частота, каналы или формат PCM.")
            val minFrames = opened.minOf { it.frames }
            val maxFrames = opened.maxOf { it.frames }
            if (maxFrames - minFrames > 1L)
                throw IOException("Дорожки имеют разную длительность. Воспроизведение остановлено для защиты синхронизации.")
            sampleRate = first.sampleRate
            channels = first.channels
            totalFrames = minFrames
            wavs = opened
        } catch (e: Throwable) {
            opened.forEach { try { it.file.close() } catch (_: Exception) { } }
            throw e
        }

        val minBuffer = AudioTrack.getMinBufferSize(sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) {
            wavs.forEach { it.file.close() }
            throw IOException("Телефон не поддерживает выбранный аудиоформат.")
        }
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(max(minBuffer * 2, chunkFrames * channels * 2 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (audioTrack.state != AudioTrack.STATE_INITIALIZED) {
            audioTrack.release()
            wavs.forEach { it.file.close() }
            throw IOException("Не удалось создать общий аудиовыход.")
        }
        worker = Thread({ mixLoop() }, "StemPcmMixer").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    val duration: Long get() = totalFrames * 1000L / sampleRate
    val currentPosition: Long
        get() {
            val head = audioTrack.playbackHeadPosition.toLong() and 0xffffffffL
            return min(totalFrames, baseFrame + head) * 1000L / sampleRate
        }
    val isPlaying: Boolean get() = playing && !endReached

    fun setVolume(index: Int, value: Int) {
        if (index !in 0..5) return
        synchronized(lock) { volumes[index] = value.coerceIn(0, 100) / 100f }
    }

    fun play() {
        synchronized(lock) {
            if (released || totalFrames <= 0L) return
            if (endReached) requestedSeek = 0L
            endReached = false
            playing = true
            lock.notifyAll()
        }
    }

    fun pause() {
        synchronized(lock) {
            playing = false
            try { audioTrack.pause() } catch (_: Exception) { }
            lock.notifyAll()
        }
    }

    fun seekTo(positionMs: Long) {
        val frame = (positionMs.coerceIn(0L, duration) * sampleRate / 1000L).coerceIn(0L, totalFrames)
        synchronized(lock) {
            requestedSeek = frame
            endReached = false
            lock.notifyAll()
        }
    }

    private fun mixLoop() {
        val limiterLookAheadFrames = (sampleRate * 5L / 1000L).toInt().coerceAtLeast(1)
        val input = Array(6) { ByteArray((chunkFrames + limiterLookAheadFrames) * channels * 2) }
        val output = ShortArray(chunkFrames * channels)
        var limiterGain = 1f
        val releaseCoefficient = (1.0 - kotlin.math.exp(
            -1.0 / (sampleRate.toDouble() * limiterReleaseSeconds)
        )).toFloat()
        try {
            while (!released) {
                val shouldContinue = synchronized(lock) {
                    while (!released && !playing && requestedSeek == null) lock.wait()
                    if (released) {
                        false
                    } else {
                        val seek = requestedSeek
                        if (seek != null) {
                            audioTrack.pause()
                            audioTrack.flush()
                            wavs.forEach { it.file.seek(it.dataOffset + seek * channels * 2L) }
                            baseFrame = seek
                            limiterGain = 1f
                            requestedSeek = null
                            if (playing) audioTrack.play()
                        } else if (playing && audioTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            audioTrack.play()
                        }
                        true
                    }
                }
                if (!shouldContinue) break
                if (!playing) continue
                val cursor = wavs.first().file.filePointer
                val first = wavs.first()
                val frame = ((cursor - first.dataOffset) / (channels * 2L)).coerceAtLeast(0L)
                val count = min(chunkFrames.toLong(), totalFrames - frame).toInt()
                if (count <= 0) {
                    while (!released && playing &&
                        (audioTrack.playbackHeadPosition.toLong() and 0xffffffffL) < totalFrames - baseFrame) {
                        Thread.sleep(10)
                    }
                    synchronized(lock) {
                        if (playing && !released) {
                            playing = false
                            endReached = true
                            audioTrack.pause()
                        }
                    }
                    continue
                }
                val lookAheadReadFrames = min(
                    limiterLookAheadFrames.toLong(),
                    totalFrames - frame - count
                ).toInt()
                val readFrames = count + lookAheadReadFrames
                val byteCount = readFrames * channels * 2
                for (i in wavs.indices) wavs[i].file.readFully(input[i], 0, byteCount)
                val levels = synchronized(lock) { volumes.copyOf() }
                val sampleCount = count * channels

                // Pre-mix the current block plus its look-ahead tail once. A monotonic
                // peak deque then gives the maximum stereo-linked peak in O(n), keeping
                // the limiter light enough for mid-range phones.
                val mixedLeft = FloatArray(readFrames)
                val mixedRight = FloatArray(readFrames)
                val framePeaks = FloatArray(readFrames)
                for (mixFrame in 0 until readFrames) {
                    var left = 0f
                    var right = 0f
                    val byteOffset = mixFrame * channels * 2
                    for (stem in 0 until 6) {
                        val leftSample = ((input[stem][byteOffset].toInt() and 0xff) or
                            (input[stem][byteOffset + 1].toInt() shl 8)).toShort().toInt()
                        val rightSample = ((input[stem][byteOffset + 2].toInt() and 0xff) or
                            (input[stem][byteOffset + 3].toInt() shl 8)).toShort().toInt()
                        left += leftSample * (1f / 32768f) * levels[stem]
                        right += rightSample * (1f / 32768f) * levels[stem]
                    }
                    mixedLeft[mixFrame] = left
                    mixedRight[mixFrame] = right
                    framePeaks[mixFrame] =
                        max(kotlin.math.abs(left), kotlin.math.abs(right)) * mixHeadroom
                }

                val deque = IntArray(readFrames)
                var dequeHead = 0
                var dequeTail = 0
                val initialEnd = min(readFrames - 1, limiterLookAheadFrames)
                for (i in 0..initialEnd) {
                    while (dequeTail > dequeHead &&
                        framePeaks[deque[dequeTail - 1]] <= framePeaks[i]) dequeTail--
                    deque[dequeTail++] = i
                }

                // The limiter sees up to 5 ms ahead, attacks immediately, and releases
                // smoothly over 80 ms. A single gain value for L/R preserves stereo image.
                for (frameIndex in 0 until count) {
                    while (dequeHead < dequeTail && deque[dequeHead] < frameIndex) dequeHead++
                    val lookAheadPeak = framePeaks[deque[dequeHead]]
                    val targetGain = if (lookAheadPeak > limiterCeiling)
                        limiterCeiling / lookAheadPeak else 1f
                    limiterGain = if (targetGain < limiterGain) {
                        targetGain
                    } else {
                        min(targetGain, limiterGain + (targetGain - limiterGain) * releaseCoefficient)
                    }

                    val sampleOffset = frameIndex * channels
                    val outLeft = (mixedLeft[frameIndex] * mixHeadroom * limiterGain)
                        .coerceIn(-1f, 0.9999695f)
                    val outRight = (mixedRight[frameIndex] * mixHeadroom * limiterGain)
                        .coerceIn(-1f, 0.9999695f)
                    output[sampleOffset] = (outLeft * 32768f).toInt().toShort()
                    output[sampleOffset + 1] = (outRight * 32768f).toInt().toShort()

                    val nextIndex = frameIndex + limiterLookAheadFrames + 1
                    if (nextIndex < readFrames) {
                        while (dequeTail > dequeHead &&
                            framePeaks[deque[dequeTail - 1]] <= framePeaks[nextIndex]) dequeTail--
                        deque[dequeTail++] = nextIndex
                    }
                }

                // Look-ahead bytes were read only for peak detection. Rewind that tail so
                // the next block starts at the first frame that has not been output yet.
                if (lookAheadReadFrames > 0) {
                    val rewindBytes = lookAheadReadFrames.toLong() * channels * 2L
                    wavs.forEach { it.file.seek(it.file.filePointer - rewindBytes) }
                }
                var written = 0
                // Blocking writes finish the current short PCM block instead of dropping
                // its unwritten tail when pause() is pressed between source reads and writes.
                while (written < sampleCount && !released) {
                    val n = audioTrack.write(output, written, sampleCount - written, AudioTrack.WRITE_BLOCKING)
                    if (n < 0) throw IOException("Ошибка аудиовыхода: $n")
                    if (n == 0) { Thread.sleep(2); continue }
                    written += n
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Throwable) {
            synchronized(lock) { playing = false; endReached = true }
        } finally {
            try { audioTrack.pause(); audioTrack.flush() } catch (_: Exception) { }
        }
    }

    private fun openWav(file: File): Wav {
        if (!file.isFile) throw IOException("Не найдена дорожка: ${file.name}")
        val raf = RandomAccessFile(file, "r")
        try {
            if (readFourCC(raf) != "RIFF") throw IOException("Некорректный WAV: ${file.name}")
            raf.readInt()
            if (readFourCC(raf) != "WAVE") throw IOException("Некорректный WAV: ${file.name}")
            var rate = 0
            var channelCount = 0
            var bits = 0
            var format = 0
            var dataOffset = -1L
            var dataSize = -1L
            while (raf.filePointer + 8 <= raf.length()) {
                val id = readFourCC(raf)
                val size = Integer.toUnsignedLong(java.lang.Integer.reverseBytes(raf.readInt()))
                val start = raf.filePointer
                when (id) {
                    "fmt " -> {
                        if (size < 16L) throw IOException("Заголовок WAV повреждён: ${file.name}")
                        format = java.lang.Short.reverseBytes(raf.readShort()).toInt() and 0xffff
                        channelCount = java.lang.Short.reverseBytes(raf.readShort()).toInt() and 0xffff
                        rate = java.lang.Integer.reverseBytes(raf.readInt())
                        raf.skipBytes(6)
                        bits = java.lang.Short.reverseBytes(raf.readShort()).toInt() and 0xffff
                    }
                    "data" -> { dataOffset = start; dataSize = min(size, raf.length() - start); break }
                }
                raf.seek(start + size + (size and 1L))
            }
            if (format != 1 || dataOffset < 0L || dataSize <= 0L || rate <= 0 || channelCount <= 0)
                throw IOException("Поддерживается только WAV PCM: ${file.name}")
            if (bits != 16) throw IOException("Ожидался 16-битный PCM: ${file.name}")
            return Wav(raf, dataOffset, dataSize, rate, channelCount, bits)
        } catch (e: Throwable) {
            raf.close()
            throw e
        }
    }

    private fun readFourCC(raf: RandomAccessFile): String {
        val b = ByteArray(4)
        raf.readFully(b)
        return String(b, Charsets.US_ASCII)
    }

    override fun close() {
        synchronized(lock) {
            if (released) return
            released = true
            playing = false
            lock.notifyAll()
        }
        worker?.interrupt()
        try { worker?.join(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        try { audioTrack.stop() } catch (_: Exception) { }
        audioTrack.release()
        wavs.forEach { try { it.file.close() } catch (_: Exception) { } }
    }
}
