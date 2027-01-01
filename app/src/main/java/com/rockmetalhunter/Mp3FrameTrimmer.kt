package com.rockmetalhunter

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Frame-accurate (to the nearest MP3 frame) trimming without changing the encoded audio. */
internal object Mp3FrameTrimmer {
    private val mpeg1Layer3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val mpeg2Layer3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)

    private data class Frame(val offset: Long, val length: Int, val samples: Int, val sampleRate: Int)

    fun trim(input: File, output: File, startMs: Long, endMs: Long) {
        if (!input.isFile || input.length() < 4) throw IOException("MP3-файл порожній або пошкоджений.")
        RandomAccessFile(input, "r").use { src ->
            val fileLength = src.length()
            var audioStart = 0L
            if (fileLength >= 10) {
                val h = ByteArray(10)
                src.seek(0); src.readFully(h)
                if (String(h, 0, 3, Charsets.US_ASCII) == "ID3") {
                    val tagSize = ((h[6].toInt() and 0x7f) shl 21) or ((h[7].toInt() and 0x7f) shl 14) or ((h[8].toInt() and 0x7f) shl 7) or (h[9].toInt() and 0x7f)
                    audioStart = 10L + tagSize + if ((h[5].toInt() and 0x10) != 0) 10L else 0L
                }
            }
            var limit = fileLength
            if (limit - audioStart >= 128) {
                val tail = ByteArray(3); src.seek(limit - 128); src.readFully(tail)
                if (String(tail, Charsets.US_ASCII) == "TAG") limit -= 128
            }
            val frames = ArrayList<Frame>()
            var offset = audioStart
            var totalMs = 0.0
            var firstSelected = -1
            var lastSelected = -1
            while (offset + 4 <= limit) {
                src.seek(offset)
                val b0 = src.read(); val b1 = src.read(); val b2 = src.read(); val b3 = src.read()
                if (b3 < 0) break
                val header = (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
                if (((header ushr 21) and 0x7ff) != 0x7ff) { offset++; continue }
                val version = (header ushr 19) and 3
                val layer = (header ushr 17) and 3
                val bitrateIndex = (header ushr 12) and 15
                val sampleIndex = (header ushr 10) and 3
                if (version == 1 || layer != 1 || bitrateIndex == 0 || bitrateIndex == 15 || sampleIndex == 3) { offset++; continue }
                val rates = intArrayOf(44100, 48000, 32000)
                var sampleRate = rates[sampleIndex]
                if (version == 2) sampleRate /= 2 else if (version == 0) sampleRate /= 4
                val table = if (version == 3) mpeg1Layer3 else mpeg2Layer3
                val bitrate = table[bitrateIndex] * 1000
                val padding = (header ushr 9) and 1
                val samples = if (version == 3) 1152 else 576
                val frameLength = ((if (version == 3) 144 else 72) * bitrate / sampleRate) + padding
                if (frameLength < 24 || offset + frameLength > limit) { offset++; continue }
                val frame = Frame(offset, frameLength, samples, sampleRate)
                val frameStartMs = totalMs
                val frameEndMs = totalMs + samples * 1000.0 / sampleRate
                frames.add(frame)
                if (firstSelected < 0 && frameEndMs > startMs) firstSelected = frames.lastIndex
                if (frameStartMs < endMs) lastSelected = frames.lastIndex
                totalMs = frameEndMs
                offset += frameLength
            }
            if (frames.isEmpty()) throw IOException("Не вдалося знайти MP3-кадри. Перевірте файл.")
            if (firstSelected < 0 || lastSelected < firstSelected) throw IOException("Вибраний фрагмент не містить MP3-кадрів.")
            output.parentFile?.mkdirs()
            output.outputStream().buffered().use { out ->
                // Keep ID3v2 tags (including title/artist artwork) before the selected audio frames.
                if (audioStart > 0) {
                    src.seek(0)
                    var remaining = audioStart
                    val buffer = ByteArray(8192)
                    while (remaining > 0) {
                        val count = src.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (count <= 0) throw IOException("Не вдалося прочитати ID3-тег.")
                        out.write(buffer, 0, count); remaining -= count
                    }
                }
                val buffer = ByteArray(8192)
                for (i in firstSelected..lastSelected) {
                    val frame = frames[i]
                    src.seek(frame.offset)
                    var remaining = frame.length
                    while (remaining > 0) {
                        val count = src.read(buffer, 0, minOf(buffer.size, remaining))
                        if (count <= 0) throw IOException("MP3-файл обірваний під час експорту.")
                        out.write(buffer, 0, count); remaining -= count
                    }
                }
            }
            if (!output.isFile || output.length() < 128) throw IOException("Не вдалося створити обрізаний MP3.")
        }
    }
}
