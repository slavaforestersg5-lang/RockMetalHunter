package com.rockmetalhunter

import java.io.File
import java.io.IOException

/** Native LAME 3.100 encoder for stereo PCM WAV files. */
internal object LameMp3Encoder {
    init {
        System.loadLibrary("lameencoder")
    }

    @JvmStatic
    private external fun nativeEncodeWav(inputPath: String, outputPath: String, bitrateKbps: Int): String

    fun encodeWavToMp3(input: File, output: File, bitrateKbps: Int = 320) {
        if (!input.isFile || input.length() <= 44L) throw IOException("Немає готового WAV-файлу.")
        if (bitrateKbps != 320) throw IOException("Для MP3 обрано непідтримуваний бітрейт.")
        output.parentFile?.mkdirs()
        output.delete()
        val error = nativeEncodeWav(input.absolutePath, output.absolutePath, bitrateKbps)
        if (error.isNotEmpty()) {
            output.delete()
            throw IOException(error)
        }
        if (!output.isFile || output.length() <= 128L) {
            output.delete()
            throw IOException("LAME не створив коректний MP3-файл.")
        }
    }
}
