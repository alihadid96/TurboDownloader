package com.turbodownloader.app.download

import com.turbodownloader.app.core.Http
import com.turbodownloader.app.core.await
import com.turbodownloader.app.core.httpErrorMessage
import com.turbodownloader.app.provider.HlsParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

/**
 * Downloads an unencrypted, on-demand HLS media playlist by fetching its segments (several in
 * parallel) and appending them in order. Fragmented-MP4 streams get their init segment first, so
 * the result is a valid fragmented MP4; MPEG-TS streams produce a .ts file that is remuxed later.
 * Encrypted or live playlists are refused.
 */
class HlsDownloader(
    private val client: OkHttpClient,
    private val limiter: SpeedLimiter,
) {
    data class Result(val isFragmentedMp4: Boolean)

    suspend fun download(
        playlistUrl: String,
        referer: String?,
        out: File,
        savedState: String?,
        parallel: Int,
        estimatedTotal: Long,
        onProgress: suspend (downloaded: Long, total: Long, state: String?) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        var url = playlistUrl
        var text = fetchString(url, referer)
        if (HlsParser.isMaster(text)) {
            val best = HlsParser.parseMaster(text, url).variants.maxByOrNull { it.bandwidth }
                ?: throw DownloadFailure("The stream has no playable variants.")
            url = best.url
            text = fetchString(url, referer)
        }
        val playlist = HlsParser.parseMedia(text, url)
        if (playlist.encryption != null) {
            throw DownloadFailure("This stream is encrypted (${playlist.encryption}) and can't be downloaded.")
        }
        if (playlist.isLive) throw DownloadFailure("Live streams can't be downloaded.")
        if (playlist.segments.isEmpty()) throw DownloadFailure("The stream has no segments.")

        // state: "h:<nextSegment>:<bytesWritten>"
        var next = 0
        var written = 0L
        if (savedState != null && savedState.startsWith("h:") && out.exists()) {
            val p = savedState.split(':')
            next = p.getOrNull(1)?.toIntOrNull() ?: 0
            written = p.getOrNull(2)?.toLongOrNull() ?: 0
            if (out.length() < written) {
                next = 0; written = 0
            }
        }
        out.parentFile?.mkdirs()
        val segments = playlist.segments
        fun estimate(): Long = when {
            next > 0 && written > 0 -> written / next * segments.size
            else -> estimatedTotal
        }

        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(written)
            raf.seek(written)
            if (next == 0 && written == 0L && playlist.initSegmentUrl != null) {
                val init = fetchBytes(playlist.initSegmentUrl, referer)
                raf.write(init)
                written += init.size
            }
            while (next < segments.size) {
                coroutineContext.ensureActive()
                val batch = segments.subList(next, minOf(segments.size, next + parallel.coerceIn(1, 8)))
                val data = coroutineScope {
                    batch.map { seg -> async { fetchBytes(seg.url, referer) } }.awaitAll()
                }
                for (d in data) {
                    raf.write(d)
                    written += d.size
                }
                next += batch.size
                onProgress(written, estimate(), "h:$next:$written")
            }
        }
        onProgress(written, written, "h:$next:$written")
        Result(isFragmentedMp4 = playlist.initSegmentUrl != null)
    }

    private suspend fun fetchString(url: String, referer: String?): String =
        String(fetchBytes(url, referer, limited = false), Charsets.UTF_8)

    private suspend fun fetchBytes(url: String, referer: String?, limited: Boolean = true): ByteArray {
        var attempt = 0
        while (true) {
            try {
                val req = Http.request(url, referer).build()
                client.newCall(req).await().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code in 500..599 || resp.code == 429) throw IOException(httpErrorMessage(resp.code))
                        throw DownloadFailure(httpErrorMessage(resp.code))
                    }
                    val input = resp.body?.byteStream() ?: throw IOException("Empty response body")
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (limited) limiter.acquire(n)
                        out.write(buf, 0, n)
                    }
                    return out.toByteArray()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                attempt++
                if (attempt >= 4) throw e
                delay(1500L * attempt)
            }
        }
    }
}
