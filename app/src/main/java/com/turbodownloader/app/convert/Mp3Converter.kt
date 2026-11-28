package com.turbodownloader.app.convert

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.turbodownloader.app.download.DownloadFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Decodes the audio track of a downloaded file with the device's MediaCodec decoders and encodes
 * it to MP3 with the bundled LAME encoder, writing ID3 metadata and cover art.
 */
object Mp3Converter {

    suspend fun convert(
        input: File,
        output: File,
        bitrateKbps: Int,
        title: String?,
        artist: String?,
        cover: ByteArray?,
        onProgress: suspend (Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var encoder: LameEncoder? = null
        try {
            try {
                extractor.setDataSource(input.absolutePath)
            } catch (e: Exception) {
                throw DownloadFailure("Audio conversion failed: the downloaded file can't be read (${e.message}).")
            }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw DownloadFailure("Audio conversion failed: this media has no audio track.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

            val decoder = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                throw DownloadFailure("Audio conversion failed: this device can't decode $mime audio.")
            }
            codec = decoder
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            decoder.configure(format, null, null, 0)
            decoder.start()

            var inChannels = format.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var sampleRate = format.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var mp3Buf = ByteArray(0)
            var lastPct = -1

            FileOutputStream(output).use { os ->
                os.write(Id3Writer.build(title, artist, "Turbo Downloader", cover))
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = decoder.getInputBuffer(inIdx)!!
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = decoder.dequeueOutputBuffer(info, 10_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = decoder.outputFormat
                        inChannels = of.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, inChannels)
                        sampleRate = of.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        pcmEncoding = of.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    } else if (outIdx >= 0) {
                        if (info.size > 0 && inChannels > 0) {
                            val ob = decoder.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val samples = toShorts(ob, pcmEncoding)
                            val frames = samples.size / inChannels
                            val outChannels = if (inChannels == 1) 1 else 2
                            val pcm = if (inChannels <= 2) samples else downmix(samples, inChannels, frames)
                            val enc = encoder ?: LameEncoder(sampleRate, outChannels, bitrateKbps).also { encoder = it }
                            val need = (1.25 * frames + 7200).toInt()
                            if (mp3Buf.size < need) mp3Buf = ByteArray(need)
                            val n = enc.encode(pcm, frames, mp3Buf)
                            if (n > 0) os.write(mp3Buf, 0, n)
                            if (durationUs > 0) {
                                val pct = (info.presentationTimeUs * 100 / durationUs).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
                val enc = encoder ?: throw DownloadFailure("Audio conversion failed: no audio could be decoded.")
                val tail = ByteArray(7200 * 2)
                val n = enc.flush(tail)
                if (n > 0) os.write(tail, 0, n)
            }
            onProgress(100)
        } catch (e: Exception) {
            output.delete()
            if (e is DownloadFailure || e is kotlinx.coroutines.CancellationException) throw e
            throw DownloadFailure("Audio conversion failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { encoder?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun MediaFormat.getIntegerOr(key: String, default: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default

    private fun toShorts(buf: ByteBuffer, encoding: Int): ShortArray {
        val b = buf.slice().order(ByteOrder.nativeOrder())
        return if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val fb = b.asFloatBuffer()
            ShortArray(fb.remaining()) { i ->
                (fb.get(i).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            }
        } else {
            val sb = b.asShortBuffer()
            ShortArray(sb.remaining()).also { sb.get(it) }
        }
    }

    /** Keeps front-left / front-right of multichannel audio. */
    private fun downmix(src: ShortArray, channels: Int, frames: Int): ShortArray {
        val out = ShortArray(frames * 2)
        for (f in 0 until frames) {
            out[2 * f] = src[f * channels]
            out[2 * f + 1] = src[f * channels + 1]
        }
        return out
    }
}
