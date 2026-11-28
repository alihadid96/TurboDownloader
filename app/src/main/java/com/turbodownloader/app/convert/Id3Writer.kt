package com.turbodownloader.app.convert

import java.io.ByteArrayOutputStream

/** Builds an ID3v2.3 tag (title, artist, album, cover art) placed at the start of the MP3. */
object Id3Writer {

    fun build(title: String?, artist: String?, album: String?, cover: ByteArray?, coverMime: String = "image/jpeg"): ByteArray {
        val frames = ByteArrayOutputStream()
        title?.takeIf { it.isNotBlank() }?.let { frames.write(textFrame("TIT2", it)) }
        artist?.takeIf { it.isNotBlank() }?.let { frames.write(textFrame("TPE1", it)) }
        album?.takeIf { it.isNotBlank() }?.let { frames.write(textFrame("TALB", it)) }
        frames.write(textFrame("TSSE", "Turbo Downloader (LAME)"))
        if (cover != null && cover.isNotEmpty() && cover.size < 4_000_000) frames.write(pictureFrame(cover, coverMime))
        val body = frames.toByteArray()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
        out.write(syncSafe(body.size))
        out.write(body)
        return out.toByteArray()
    }

    private fun textFrame(id: String, text: String): ByteArray {
        // encoding 1 = UTF-16 with BOM
        val payload = ByteArrayOutputStream()
        payload.write(1)
        payload.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        payload.write(text.toByteArray(Charsets.UTF_16LE))
        return frame(id, payload.toByteArray())
    }

    private fun pictureFrame(data: ByteArray, mime: String): ByteArray {
        val payload = ByteArrayOutputStream()
        payload.write(0) // ISO-8859-1 for mime/description
        payload.write(mime.toByteArray(Charsets.ISO_8859_1))
        payload.write(0)
        payload.write(3) // front cover
        payload.write(0) // empty description
        payload.write(data)
        return frame("APIC", payload.toByteArray())
    }

    private fun frame(id: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        val n = payload.size
        out.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
        out.write(byteArrayOf(0, 0))
        out.write(payload)
        return out.toByteArray()
    }

    fun syncSafe(n: Int): ByteArray = byteArrayOf(
        ((n shr 21) and 0x7F).toByte(),
        ((n shr 14) and 0x7F).toByte(),
        ((n shr 7) and 0x7F).toByte(),
        (n and 0x7F).toByte(),
    )
}
