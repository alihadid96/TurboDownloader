package com.turbodownloader.app.convert

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Copies audio/video tracks into an MP4 container without re-encoding. Used to merge a separate
 * video stream with its audio stream, and to remux MPEG-TS downloads into MP4.
 */
object StreamMuxer {

    class Source(val file: File, val takeVideo: Boolean, val takeAudio: Boolean)

    fun mux(output: File, sources: List<Source>, isActive: () -> Boolean, onProgress: (Int) -> Unit) {
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val extractors = ArrayList<Pair<MediaExtractor, Map<Int, Int>>>()
        var started = false
        try {
            var haveVideo = false
            var haveAudio = false
            var maxInput = 1 shl 20
            var durationUs = 0L
            for (src in sources) {
                val ex = MediaExtractor()
                ex.setDataSource(src.file.absolutePath)
                val map = HashMap<Int, Int>()
                for (t in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(t)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    val isVideo = mime.startsWith("video/")
                    val isAudio = mime.startsWith("audio/")
                    val take = (isVideo && src.takeVideo && !haveVideo) || (isAudio && src.takeAudio && !haveAudio)
                    if (!take) continue
                    ex.selectTrack(t)
                    map[t] = muxer.addTrack(f)
                    if (isVideo) {
                        haveVideo = true
                        if (f.containsKey(MediaFormat.KEY_ROTATION)) muxer.setOrientationHint(f.getInteger(MediaFormat.KEY_ROTATION))
                    } else {
                        haveAudio = true
                    }
                    if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxInput = maxOf(maxInput, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    if (f.containsKey(MediaFormat.KEY_DURATION)) durationUs = maxOf(durationUs, f.getLong(MediaFormat.KEY_DURATION))
                }
                if (map.isEmpty()) ex.release() else extractors += ex to map
            }
            if (extractors.isEmpty()) throw IllegalStateException("No tracks to write")
            muxer.start()
            started = true
            val buffer = ByteBuffer.allocateDirect(maxOf(maxInput, 4 shl 20))
            val info = MediaCodec.BufferInfo()
            val done = BooleanArray(extractors.size)
            var lastPct = -1
            while (true) {
                if (!isActive()) throw kotlinx.coroutines.CancellationException("Cancelled")
                // Interleave by timestamp across sources.
                var pick = -1
                var pickTime = Long.MAX_VALUE
                for (i in extractors.indices) {
                    if (done[i]) continue
                    val t = extractors[i].first.sampleTime
                    if (t < 0) {
                        done[i] = true; continue
                    }
                    if (t < pickTime) {
                        pickTime = t; pick = i
                    }
                }
                if (pick < 0) break
                val (ex, map) = extractors[pick]
                val dst = map[ex.sampleTrackIndex]
                if (dst == null) {
                    ex.advance(); continue
                }
                val size = ex.readSampleData(buffer, 0)
                if (size < 0) {
                    done[pick] = true; continue
                }
                val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, ex.sampleTime, flags)
                muxer.writeSampleData(dst, buffer, info)
                ex.advance()
                if (durationUs > 0) {
                    val pct = (pickTime * 100 / durationUs).toInt().coerceIn(0, 99)
                    if (pct != lastPct) {
                        lastPct = pct; onProgress(pct)
                    }
                }
            }
            muxer.stop()
            onProgress(100)
        } catch (e: Throwable) {
            runCatching { if (started) muxer.stop() }
            output.delete()
            throw e
        } finally {
            runCatching { muxer.release() }
            extractors.forEach { runCatching { it.first.release() } }
        }
    }
}
