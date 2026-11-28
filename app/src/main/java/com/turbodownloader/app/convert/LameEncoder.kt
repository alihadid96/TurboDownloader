package com.turbodownloader.app.convert

import java.io.Closeable

/** Thin wrapper over the bundled libmp3lame encoder (see src/main/cpp). */
class LameEncoder(inSampleRate: Int, val channels: Int, bitrateKbps: Int, quality: Int = 4) : Closeable {
    private var handle: Long

    init {
        require(channels == 1 || channels == 2) { "LAME supports mono or stereo input" }
        val outRate = when {
            inSampleRate > 48000 -> 48000
            inSampleRate < 8000 -> 8000
            else -> inSampleRate
        }
        handle = nativeInit(inSampleRate, channels, outRate, bitrateKbps, quality)
        if (handle == 0L) throw IllegalStateException("Could not initialise the MP3 encoder ($inSampleRate Hz, $channels ch)")
    }

    /** Output buffer size recommended by LAME: 1.25 * samples + 7200. */
    fun bufferFor(samplesPerChannel: Int) = ByteArray((1.25 * samplesPerChannel + 7200).toInt())

    /** @param pcm interleaved 16-bit samples; returns the number of MP3 bytes written to [out]. */
    fun encode(pcm: ShortArray, samplesPerChannel: Int, out: ByteArray): Int {
        val n = nativeEncode(handle, pcm, samplesPerChannel, out)
        if (n < 0) throw IllegalStateException("MP3 encoder error $n")
        return n
    }

    fun flush(out: ByteArray): Int = nativeFlush(handle, out).coerceAtLeast(0)

    override fun close() {
        if (handle != 0L) {
            nativeClose(handle)
            handle = 0
        }
    }

    companion object {
        init {
            System.loadLibrary("turbomp3")
        }

        @JvmStatic private external fun nativeInit(inSampleRate: Int, channels: Int, outSampleRate: Int, bitrate: Int, quality: Int): Long
        @JvmStatic private external fun nativeEncode(handle: Long, pcm: ShortArray, samplesPerChannel: Int, out: ByteArray): Int
        @JvmStatic private external fun nativeFlush(handle: Long, out: ByteArray): Int
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
