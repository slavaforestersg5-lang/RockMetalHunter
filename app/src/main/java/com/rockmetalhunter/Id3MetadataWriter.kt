package com.rockmetalhunter

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.Charset

/**
 * Writes ID3v2.3 metadata without decoding or re-encoding the MPEG audio frames.
 * The original file is staged in cache first; only after the complete replacement
 * has been prepared do we write it back through the Storage Access Framework URI.
 */
internal object Id3MetadataWriter {
    fun write(
        resolver: ContentResolver,
        uri: Uri,
        cacheDir: File,
        title: String,
        artist: String,
        album: String,
        year: String,
        externalId: String,
        artworkUri: Uri?,
        outputUri: Uri = uri
    ) {
        val original = File.createTempFile("rmh-id3-original-", ".mp3", cacheDir)
        val updated = File.createTempFile("rmh-id3-updated-", ".mp3", cacheDir)
        try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(original).use { output -> input.copyTo(output) }
            } ?: throw IOException("Не вдалося прочитати MP3")

            val artwork = artworkUri?.let { imageUri ->
                try { resolver.openInputStream(imageUri)?.use { it.readBytes() } } catch (_: Exception) { null }
            }?.takeIf { it.isNotEmpty() && it.size <= MAX_ARTWORK_BYTES }

            rewrite(original, updated, title, artist, album, year, externalId, artwork,
                artworkUri?.let { resolver.getType(it) })

            try {
                resolver.openOutputStream(outputUri, "w")?.use { output ->
                    FileInputStream(updated).use { it.copyTo(output) }
                    output.flush()
                } ?: throw IOException("Файловий провайдер не дозволив запис")
                resolver.openInputStream(outputUri)?.use { verify ->
                    val check = ByteArray(3)
                    if (verify.read(check) != 3 || !check.contentEquals(byteArrayOf(0x49, 0x44, 0x33))) {
                        throw IOException("Після запису не вдалося підтвердити ID3-заголовок MP3")
                    }
                } ?: throw IOException("Не вдалося перевірити збережений MP3")
            } catch (writeError: Exception) {
                // Best-effort rollback if a provider fails after truncating the target.
                if (outputUri == uri) {
                    try {
                        resolver.openOutputStream(uri, "w")?.use { output ->
                            FileInputStream(original).use { it.copyTo(output) }
                            output.flush()
                        }
                    } catch (_: Exception) { }
                }
                throw IOException(if (outputUri == uri) "Не вдалося записати ID3-теги у вихідний файл." else "Не вдалося зберегти MP3-копію.", writeError)
            }
        } finally {
            original.delete()
            updated.delete()
        }
    }

    private data class Frame(val id: String, val payload: ByteArray)

    private fun rewrite(
        original: File,
        updated: File,
        title: String,
        artist: String,
        album: String,
        year: String,
        externalId: String,
        artwork: ByteArray?,
        artworkMime: String?
    ) {
        FileInputStream(original).use { input ->
            val header = ByteArray(10)
            var oldTagLength = 0
            val firstRead = input.read(header)
            val frames = ArrayList<Frame>()

            if (firstRead == 10 && header.copyOfRange(0, 3).contentEquals(byteArrayOf(0x49, 0x44, 0x33))) {
                val major = header[3].toInt() and 0xFF
                val flags = header[5].toInt() and 0xFF
                if (major !in 3..4) throw IOException("Підтримуються MP3 з ID3v2.3 або ID3v2.4")
                if ((flags and 0x80) != 0 || (flags and 0x40) != 0 || (flags and 0x10) != 0) {
                    throw IOException("Цей MP3 має спеціальний ID3-заголовок; файл не змінено")
                }
                val tagSize = syncSafeToInt(header, 6)
                if (tagSize < 0 || tagSize > MAX_TAG_BYTES) throw IOException("Некоректний або завеликий ID3-тег")
                val tag = ByteArray(tagSize)
                readFully(input, tag)
                oldTagLength = 10 + tagSize
                var offset = 0
                while (offset + 10 <= tag.size) {
                    val idBytes = tag.copyOfRange(offset, offset + 4)
                    if (idBytes.all { it.toInt() == 0 }) break
                    val id = String(idBytes, Charsets.ISO_8859_1)
                    if (!id.matches(Regex("[A-Z0-9]{4}"))) break
                    val frameSize = if (major == 4) syncSafeToInt(tag, offset + 4)
                        else bigEndianInt(tag, offset + 4)
                    if (frameSize <= 0 || frameSize > tag.size - offset - 10) break
                    val statusFlags = tag[offset + 8].toInt() and 0xFF
                    val formatFlags = tag[offset + 9].toInt() and 0xFF
                    val replaced = id in setOf("TIT2", "TPE1", "TALB", "TYER", "TDRC", "TXXX")
                    // Retain untouched, untransformed frames (especially APIC artwork).
                    if (!replaced && statusFlags == 0 && formatFlags == 0 &&
                        !(artwork != null && id == "APIC")) {
                        frames += Frame(id, tag.copyOfRange(offset + 10, offset + 10 + frameSize))
                    }
                    offset += 10 + frameSize
                }
            } else {
                // No ID3v2 header: the first bytes read are MPEG audio data.
                if (firstRead > 0) {
                    val prefix = header.copyOfRange(0, firstRead)
                    updated.outputStream().use { out ->
                        writeNewTagAndAudio(out, frames, prefix, input, title, artist, album, year, externalId, artwork, artworkMime)
                    }
                    return
                }
            }

            FileOutputStream(updated).use { output ->
                writeTag(output, frames, title, artist, album, year, externalId, artwork, artworkMime)
                // The stream is already positioned immediately after the old ID3 tag.
                if (oldTagLength == 0) {
                    // Empty/short files are not valid MP3 inputs.
                    throw IOException("У файлі не знайдено коректний MP3-потік")
                }
                input.copyTo(output)
            }
        }
    }

    private fun writeNewTagAndAudio(
        output: java.io.OutputStream,
        frames: List<Frame>,
        prefix: ByteArray,
        input: java.io.InputStream,
        title: String,
        artist: String,
        album: String,
        year: String,
        externalId: String,
        artwork: ByteArray?,
        artworkMime: String?
    ) {
        writeTag(output, frames, title, artist, album, year, externalId, artwork, artworkMime)
        output.write(prefix)
        input.copyTo(output)
    }

    private fun writeTag(
        output: java.io.OutputStream,
        oldFrames: List<Frame>,
        title: String,
        artist: String,
        album: String,
        year: String,
        externalId: String,
        artwork: ByteArray?,
        artworkMime: String?
    ) {
        val frames = ByteArrayOutputStream()
        DataOutputStream(frames).use { data ->
            oldFrames.forEach { writeFrame(data, it.id, it.payload) }
            if (title.isNotBlank()) writeFrame(data, "TIT2", textPayload(title))
            if (artist.isNotBlank()) writeFrame(data, "TPE1", textPayload(artist))
            if (album.isNotBlank()) writeFrame(data, "TALB", textPayload(album))
            if (year.isNotBlank()) writeFrame(data, "TYER", textPayload(year.take(4)))
            if (externalId.isNotBlank()) writeFrame(data, "TXXX", userTextPayload("ROCKMETALHUNTER_ID", externalId))
            if (artwork != null) {
                val mime = when {
                    artworkMime?.contains("png", true) == true -> "image/png"
                    else -> "image/jpeg"
                }
                val payload = ByteArrayOutputStream()
                payload.write(0) // ISO-8859-1 description encoding
                payload.write(mime.toByteArray(Charsets.ISO_8859_1))
                payload.write(0)
                payload.write(3) // front cover
                payload.write(0) // empty description
                payload.write(artwork)
                writeFrame(data, "APIC", payload.toByteArray())
            }
        }
        val body = frames.toByteArray()
        if (body.size > MAX_TAG_BYTES) throw IOException("ID3-тег завеликий")
        output.write(byteArrayOf(0x49, 0x44, 0x33, 3, 0, 0))
        output.write(intToSyncSafe(body.size))
        output.write(body)
    }

    private fun writeFrame(out: DataOutputStream, id: String, payload: ByteArray) {
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.writeInt(payload.size)
        out.writeShort(0)
        out.write(payload)
    }

    private fun textPayload(value: String): ByteArray {
        val text = value.toByteArray(Charset.forName("UTF-16LE"))
        return byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + text
    }

    private fun userTextPayload(description: String, value: String): ByteArray {
        val desc = description.toByteArray(Charset.forName("UTF-16LE"))
        val text = value.toByteArray(Charset.forName("UTF-16LE"))
        return byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + desc + byteArrayOf(0, 0) + text
    }

    private fun readFully(input: java.io.InputStream, bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val count = input.read(bytes, offset, bytes.size - offset)
            if (count < 0) throw IOException("Обрізаний ID3-тег")
            offset += count
        }
    }

    private fun syncSafeToInt(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return -1
        for (i in 0..3) if ((bytes[offset + i].toInt() and 0x80) != 0) return -1
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun bigEndianInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun intToSyncSafe(value: Int): ByteArray = byteArrayOf(
        ((value shr 21) and 0x7F).toByte(),
        ((value shr 14) and 0x7F).toByte(),
        ((value shr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte()
    )

    private const val MAX_TAG_BYTES = 16 * 1024 * 1024
    private const val MAX_ARTWORK_BYTES = 12 * 1024 * 1024
}
