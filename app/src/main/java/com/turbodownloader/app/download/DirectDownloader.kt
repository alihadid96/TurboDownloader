package com.turbodownloader.app.download

import com.turbodownloader.app.core.Http
import com.turbodownloader.app.core.await
import com.turbodownloader.app.core.cancelWith
import com.turbodownloader.app.core.httpErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * IDM-style segmented downloader: when the server supports byte ranges the file is split into
 * several parts fetched over parallel connections and written in place. Progress of each part is
 * serialized so a paused / interrupted download continues where it stopped.
 */
class DirectDownloader(
    private val client: OkHttpClient,
    private val limiter: SpeedLimiter,
) {
    class Part(val start: Long, val end: Long, done: Long) {
        val done = AtomicLong(done)
        val complete: Boolean get() = end >= 0 && start + done.get() > end
    }

    data class Plan(val total: Long, val resumable: Boolean, val parts: List<Part>) {
        fun downloaded(): Long = parts.sumOf { it.done.get() }

        fun serialize(): String? = if (!resumable) null else
            "r:$total|" + parts.joinToString(",") { "${it.start}-${it.end}-${it.done.get()}" }

        companion object {
            fun parse(state: String?): Plan? {
                if (state == null || !state.startsWith("r:")) return null
                return runCatching {
                    val total = state.substring(2).substringBefore('|').toLong()
                    val parts = state.substringAfter('|').split(',').map { p ->
                        val (s, e, d) = p.split('-').map { it.toLong() }
                        Part(s, e, d)
                    }
                    Plan(total, true, parts)
                }.getOrNull()
            }

            fun split(total: Long, connections: Int): List<Part> {
                val minPart = 2L * 1024 * 1024
                val n = when {
                    total <= minPart -> 1
                    else -> minOf(connections.toLong(), total / minPart).toInt().coerceAtLeast(1)
                }
                val size = total / n
                return (0 until n).map { i ->
                    val s = i * size
                    val e = if (i == n - 1) total - 1 else s + size - 1
                    Part(s, e, 0)
                }
            }
        }
    }

    /**
     * Downloads [url] into [file].
     * @param onPlan called once the server capabilities are known (resumable, total size).
     * @param onProgress called roughly twice a second, and once at the end, with the resume state.
     */
    suspend fun download(
        url: String,
        referer: String?,
        file: File,
        savedState: String?,
        connections: Int,
        onPlan: suspend (resumable: Boolean, total: Long) -> Unit,
        onProgress: suspend (downloaded: Long, total: Long, state: String?) -> Unit,
    ) {
        var plan = Plan.parse(savedState)?.takeIf { file.exists() }
        if (plan == null) {
            plan = probe(url, referer, connections)
            onPlan(plan.resumable, plan.total)
            if (file.exists()) file.delete()
        }
        try {
            execute(url, referer, file, plan, onProgress)
        } catch (e: RangeNotSupported) {
            // Fall back to one plain connection from the beginning.
            val single = Plan(plan.total, false, listOf(Part(0, -1, 0)))
            onPlan(false, plan.total)
            file.delete()
            execute(url, referer, file, single, onProgress)
        }
    }

    private suspend fun probe(url: String, referer: String?, connections: Int): Plan {
        val req = Http.request(url, referer).header("Range", "bytes=0-0").build()
        client.newCall(req).await().use { r ->
            val type = r.header("Content-Type")?.lowercase().orEmpty()
            if (type.startsWith("text/html")) {
                throw DownloadFailure("The link now returns a web page instead of the file. It may have expired — analyze the link again.")
            }
            return when {
                r.code == 206 -> {
                    val total = r.header("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1
                    if (total > 0) Plan(total, true, Plan.split(total, connections))
                    else Plan(-1, false, listOf(Part(0, -1, 0)))
                }
                r.isSuccessful -> {
                    val total = r.header("Content-Length")?.toLongOrNull() ?: -1
                    Plan(total, false, listOf(Part(0, -1, 0)))
                }
                else -> throw DownloadFailure(httpErrorMessage(r.code))
            }
        }
    }

    private suspend fun execute(
        url: String,
        referer: String?,
        file: File,
        plan: Plan,
        onProgress: suspend (Long, Long, String?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            if (!plan.resumable) raf.setLength(0)
            val channel = raf.channel
            try {
                coroutineScope {
                    val ticker = launch {
                        while (isActive) {
                            delay(500)
                            onProgress(plan.downloaded(), plan.total, plan.serialize())
                        }
                    }
                    try {
                        plan.parts.filter { !it.complete }.map { part ->
                            async { fetchPart(url, referer, part, plan.resumable, channel) }
                        }.awaitAll()
                    } finally {
                        ticker.cancel()
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    runCatching { channel.force(false) }
                    onProgress(plan.downloaded(), plan.total, plan.serialize())
                }
            }
            if (plan.total > 0 && plan.downloaded() < plan.total) {
                throw IOException("Download ended before the whole file was received.")
            }
        }
    }

    private suspend fun fetchPart(url: String, referer: String?, part: Part, ranged: Boolean, channel: FileChannel) {
        var attempt = 0
        while (true) {
            // Without range support a retry must start over from byte 0.
            if (!ranged && part.done.get() > 0) part.done.set(0)
            val from = part.start + part.done.get()
            if (part.end >= 0 && from > part.end) return
            val builder = Http.request(url, referer)
            if (ranged) builder.header("Range", "bytes=$from-${if (part.end >= 0) part.end.toString() else ""}")
            val call = client.newCall(builder.build())
            try {
                call.await().use { resp ->
                    if (resp.code == 416 && part.end >= 0 && from > part.end) return
                    if (ranged && resp.code == 200 && from > 0) throw RangeNotSupported()
                    if (!resp.isSuccessful) throw DownloadFailure(httpErrorMessage(resp.code))
                    val body = resp.body ?: throw IOException("Empty response body")
                    val handle = call.cancelWith(coroutineContext[Job])
                    try {
                        val input = body.byteStream()
                        val buf = ByteArray(64 * 1024)
                        var pos = from
                        while (true) {
                            coroutineContext.ensureActive()
                            val want = if (part.end >= 0) minOf(buf.size.toLong(), part.end - pos + 1).toInt() else buf.size
                            if (want <= 0) break
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            limiter.acquire(n)
                            val bb = ByteBuffer.wrap(buf, 0, n)
                            var p = pos
                            while (bb.hasRemaining()) p += channel.write(bb, p)
                            pos += n
                            part.done.addAndGet(n.toLong())
                        }
                    } finally {
                        handle?.dispose()
                    }
                    if (part.end >= 0 && part.start + part.done.get() <= part.end) {
                        throw IOException("Connection closed early")
                    }
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RangeNotSupported) {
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
