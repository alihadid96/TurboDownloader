package com.turbodownloader.app.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.turbodownloader.app.convert.Mp3Converter
import com.turbodownloader.app.convert.StreamMuxer
import com.turbodownloader.app.core.Http
import com.turbodownloader.app.core.NetState
import com.turbodownloader.app.core.NetworkMonitor
import com.turbodownloader.app.core.await
import com.turbodownloader.app.data.DownloadDao
import com.turbodownloader.app.data.DownloadEntity
import com.turbodownloader.app.data.DownloadStatus
import com.turbodownloader.app.data.JobKind
import com.turbodownloader.app.data.SettingsRepository
import com.turbodownloader.app.provider.WebMediaProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * The download manager: queue, concurrency limit, pause/resume/cancel/retry, network handling,
 * post-processing (merge / remux / MP3) and publishing to storage. The database is the source of
 * truth for every item; live speed/ETA is kept in memory.
 */
class DownloadEngine(
    private val context: Context,
    private val dao: DownloadDao,
    private val settings: SettingsRepository,
    private val storage: StorageManager,
    private val client: OkHttpClient,
    private val network: NetworkMonitor,
    private val notifications: Notifications,
) {
    data class LiveStats(val speedBps: Long, val etaSec: Long)

    data class Summary(
        val activeCount: Int = 0,
        val speedBps: Long = 0,
        val doneBytes: Long = 0,
        val totalBytes: Long = 0,
        val currentTitle: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val titles = ConcurrentHashMap<Long, String>()
    private val trackers = ConcurrentHashMap<Long, SpeedTracker>()
    private val scheduleMutex = Mutex()
    private val limiter = SpeedLimiter()
    private val direct = DirectDownloader(client, limiter)
    private val hls = HlsDownloader(client, limiter)

    private val _stats = MutableStateFlow<Map<Long, LiveStats>>(emptyMap())
    val stats: StateFlow<Map<Long, LiveStats>> = _stats

    private val _summary = MutableStateFlow(Summary())
    val summary: StateFlow<Summary> = _summary

    init {
        scope.launch {
            settings.settings.collect { s ->
                limiter.bytesPerSecond = s.speedLimitBps
                onNetworkChanged(network.state.value)
            }
        }
        scope.launch {
            network.state.collect { onNetworkChanged(it) }
        }
    }

    // ------------------------------------------------------------------ public API

    /** Re-queues items that were running when the app was killed. Safe to call repeatedly. */
    fun recover() {
        scope.launch {
            dao.withStatus(listOf(DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.CONVERTING))
                .filter { !jobs.containsKey(it.id) }
                .forEach { dao.setStatus(it.id, DownloadStatus.QUEUED, null) }
            schedule()
        }
    }

    suspend fun enqueue(entity: DownloadEntity): Long {
        val id = dao.insert(entity.copy(status = DownloadStatus.QUEUED))
        schedule()
        return id
    }

    fun pause(id: Long) {
        scope.launch {
            dao.setStatus(id, DownloadStatus.PAUSED, null)
            jobs[id]?.cancelAndJoin()
        }
    }

    fun resume(id: Long) {
        scope.launch {
            val e = dao.get(id) ?: return@launch
            if (jobs.containsKey(id) || e.status == DownloadStatus.COMPLETED) return@launch
            dao.setStatus(id, DownloadStatus.QUEUED, null)
            schedule()
        }
    }

    fun retry(id: Long) {
        scope.launch {
            val e = dao.get(id) ?: return@launch
            if (jobs.containsKey(id)) return@launch
            val reset = if (e.resumable) e else e.copy(partsState = null, downloadedBytes = 0)
            dao.update(reset.copy(status = DownloadStatus.QUEUED, errorMessage = null, stageProgress = 0))
            schedule()
        }
    }

    fun cancel(id: Long) {
        scope.launch {
            dao.setStatus(id, DownloadStatus.CANCELLED, null)
            jobs[id]?.cancelAndJoin()
            deleteTemps(id)
            dao.delete(id)
        }
    }

    fun pauseAll() {
        scope.launch {
            dao.withStatus(listOf(DownloadStatus.QUEUED, DownloadStatus.WAITING_NETWORK)).forEach {
                dao.setStatus(it.id, DownloadStatus.PAUSED, null)
            }
            jobs.keys.toList().forEach { id ->
                dao.setStatus(id, DownloadStatus.PAUSED, null)
                jobs[id]?.cancelAndJoin()
            }
        }
    }

    fun resumeAll() {
        scope.launch {
            dao.withStatus(listOf(DownloadStatus.PAUSED, DownloadStatus.WAITING_NETWORK)).forEach {
                dao.setStatus(it.id, DownloadStatus.QUEUED, null)
            }
            schedule()
        }
    }

    /** Called when Android stops the foreground service (e.g. the 6 h data-sync limit). */
    fun suspendAllForSystem() {
        runBlocking {
            jobs.keys.toList().forEach { id ->
                dao.setStatus(id, DownloadStatus.QUEUED, null)
                jobs[id]?.cancel()
            }
        }
    }

    // ------------------------------------------------------------------ scheduling

    fun schedule() {
        scope.launch {
            scheduleMutex.withLock {
                val s = settings.current()
                val net = network.state.value
                val queued = dao.queued()
                if (queued.isEmpty()) return@withLock
                if (!net.connected || (s.wifiOnly && !net.unmetered)) {
                    val msg = if (!net.connected) "Waiting for a network connection"
                    else "Waiting for Wi-Fi (Wi-Fi only downloading is on)"
                    queued.forEach { dao.setStatus(it.id, DownloadStatus.WAITING_NETWORK, msg) }
                    return@withLock
                }
                val free = s.maxSimultaneous - jobs.size
                if (free <= 0) return@withLock
                queued.take(free).forEach { start(it) }
            }
        }
    }

    private suspend fun start(e: DownloadEntity) {
        dao.setStatus(e.id, DownloadStatus.DOWNLOADING, null)
        titles[e.id] = e.title
        trackers[e.id] = SpeedTracker()
        val job = scope.launch(start = CoroutineStart.LAZY) { runTask(e.id) }
        jobs[e.id] = job
        job.invokeOnCompletion {
            jobs.remove(e.id)
            trackers.remove(e.id)
            titles.remove(e.id)
            publishStats()
            schedule()
        }
        publishStats()
        DownloadService.start(context)
        job.start()
    }

    private suspend fun onNetworkChanged(net: NetState) {
        val s = settings.current()
        val usable = net.connected && (!s.wifiOnly || net.unmetered)
        if (usable) {
            dao.withStatus(listOf(DownloadStatus.WAITING_NETWORK)).forEach {
                dao.setStatus(it.id, DownloadStatus.QUEUED, null)
            }
            schedule()
        } else if (net.connected && s.wifiOnly && !net.unmetered) {
            jobs.keys.toList().forEach { id ->
                dao.setStatus(id, DownloadStatus.WAITING_NETWORK, "Waiting for Wi-Fi (Wi-Fi only downloading is on)")
                jobs[id]?.cancel()
            }
            schedule()
        }
    }

    // ------------------------------------------------------------------ the task

    private suspend fun runTask(id: Long) {
        val e = dao.get(id) ?: return
        val s = settings.current()
        val tracker = trackers[id] ?: SpeedTracker().also { trackers[id] = it }
        try {
            val main = e.tempPath?.let { File(it) } ?: storage.tempFileFor(id, "main").also {
                dao.updateTempPath(id, it.absolutePath)
            }
            val remaining = if (e.totalBytes > 0) e.totalBytes - e.downloadedBytes else 0
            val factor = if (e.mp3Bitrate > 0 || e.audioUrl != null || e.kind == JobKind.HLS) 2 else 1
            storage.ensureSpace(remaining * factor)

            val progress: suspend (Long, Long, String?) -> Unit = { done, total, state ->
                dao.updateProgress(id, done, total, state)
                tracker.sample(done, total)
                publishStats()
            }

            var fragmentedMp4 = true
            when (e.kind) {
                JobKind.DIRECT -> direct.download(
                    url = e.mediaUrl, referer = e.referer, file = main, savedState = e.partsState,
                    connections = s.connectionsPerDownload,
                    onPlan = { resumable, total ->
                        dao.updateProbe(id, resumable, total)
                        if (total > 0) storage.ensureSpace(total * factor)
                    },
                    onProgress = progress,
                )
                JobKind.HLS -> {
                    val r = hls.download(e.mediaUrl, e.referer, main, e.partsState, s.connectionsPerDownload, e.totalBytes, progress)
                    fragmentedMp4 = r.isFragmentedMp4
                }
            }

            var media = main
            var fileName = e.fileName
            var mime = e.mimeType

            if (e.audioUrl != null && e.mp3Bitrate == 0) {
                // Separate audio stream → download it and merge into the video (no re-encoding).
                coroutineContext.ensureActive()
                val audio = storage.tempFileFor(id, "audio")
                if (e.kind == JobKind.HLS) {
                    hls.download(e.audioUrl, e.referer, audio, null, s.connectionsPerDownload, -1) { _, _, _ -> }
                } else {
                    direct.download(e.audioUrl, e.referer, audio, null, s.connectionsPerDownload, { _, _ -> }, { _, _, _ -> })
                }
                coroutineContext.ensureActive()
                dao.setStatus(id, DownloadStatus.MERGING, null)
                val merged = storage.tempFileFor(id, "merged.mp4")
                try {
                    mux(id, merged, listOf(StreamMuxer.Source(media, true, false), StreamMuxer.Source(audio, false, true)))
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    throw DownloadFailure("Couldn't merge the video and audio streams (${ex.message}).")
                }
                media.delete(); audio.delete()
                media = merged
                mime = "video/mp4"
                fileName = fileName.substringBeforeLast('.') + ".mp4"
            } else if (e.kind == JobKind.HLS && e.mp3Bitrate == 0) {
                coroutineContext.ensureActive()
                dao.setStatus(id, DownloadStatus.MERGING, null)
                val remuxed = storage.tempFileFor(id, "remux.mp4")
                try {
                    mux(id, remuxed, listOf(StreamMuxer.Source(media, true, true)))
                    media.delete()
                    media = remuxed
                    mime = "video/mp4"
                    fileName = fileName.substringBeforeLast('.') + ".mp4"
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    // Keep the original stream file; it still plays in most players.
                    remuxed.delete()
                    if (!fragmentedMp4) {
                        mime = "video/mp2t"
                        fileName = fileName.substringBeforeLast('.') + ".ts"
                    }
                }
            }

            if (e.mp3Bitrate > 0) {
                coroutineContext.ensureActive()
                dao.setStatus(id, DownloadStatus.CONVERTING, null)
                dao.updateStageProgress(id, 0)
                val mp3 = storage.tempFileFor(id, "out.mp3")
                val cover = loadCover(e.thumbnailUrl)
                Mp3Converter.convert(media, mp3, e.mp3Bitrate, e.title, e.artist, cover) { pct ->
                    dao.updateStageProgress(id, pct)
                }
                media.delete()
                media = mp3
                mime = "audio/mpeg"
                fileName = fileName.substringBeforeLast('.') + ".mp3"
            }

            coroutineContext.ensureActive()
            val published = try {
                withContext(Dispatchers.IO) { storage.publish(media, fileName, mime, e.category, s.customFolderUri) }
            } catch (ex: IOException) {
                throw DownloadFailure("Couldn't save the file: ${ex.message}")
            }
            val latest = dao.get(id) ?: return
            val done = latest.copy(
                status = DownloadStatus.COMPLETED,
                errorMessage = null,
                contentUri = published.contentUri,
                filePath = published.filePath,
                fileName = published.displayName,
                mimeType = mime,
                finalSize = published.size,
                downloadedBytes = maxOf(latest.downloadedBytes, published.size),
                totalBytes = if (latest.totalBytes > 0) latest.totalBytes else published.size,
                partsState = null,
                tempPath = null,
                stageProgress = 100,
                completedAt = System.currentTimeMillis(),
            )
            dao.update(done)
            deleteTemps(id)
            if (s.notifyComplete) notifications.completed(done)
        } catch (c: CancellationException) {
            throw c
        } catch (ex: DownloadFailure) {
            coroutineContext.ensureActive()
            fail(e, ex.message ?: "Download failed.", s.notifyComplete)
        } catch (ex: InsufficientStorage) {
            coroutineContext.ensureActive()
            fail(e, ex.message ?: "Not enough storage space.", s.notifyComplete)
        } catch (ex: IOException) {
            coroutineContext.ensureActive()
            network.refresh()
            val net = network.state.value
            if (!net.connected || (s.wifiOnly && !net.unmetered)) {
                dao.setStatus(id, DownloadStatus.WAITING_NETWORK, "Connection lost — will resume automatically")
            } else {
                fail(e, "Download interrupted: ${WebMediaProvider.networkMessage(ex)}", s.notifyComplete)
            }
        } catch (ex: Exception) {
            coroutineContext.ensureActive()
            fail(e, "Unexpected error: ${ex.message ?: ex.javaClass.simpleName}", s.notifyComplete)
        }
    }

    private suspend fun mux(id: Long, out: File, sources: List<StreamMuxer.Source>) {
        val ctx = coroutineContext
        withContext(Dispatchers.IO) {
            var last = -1
            StreamMuxer.mux(out, sources, isActive = { ctx.isActive }) { pct ->
                if (pct / 5 != last / 5) {
                    last = pct
                    scope.launch { dao.updateStageProgress(id, pct) }
                }
            }
        }
    }

    private suspend fun fail(e: DownloadEntity, message: String, notify: Boolean) {
        dao.setStatus(e.id, DownloadStatus.FAILED, message)
        if (notify) notifications.failed(e, message)
    }

    private fun deleteTemps(id: Long) {
        storage.tempDir.listFiles()?.filter { it.name.startsWith("dl_${id}_") }?.forEach { it.delete() }
    }

    /** Cover art for MP3 files: local thumbnail or the page's image, re-encoded as a small JPEG. */
    private suspend fun loadCover(url: String?): ByteArray? = withContext(Dispatchers.IO) {
        if (url == null) return@withContext null
        runCatching {
            val bytes: ByteArray? = if (url.startsWith("file:")) {
                Uri.parse(url).path?.let { File(it).takeIf { f -> f.exists() }?.readBytes() }
            } else {
                client.newCall(Http.request(url).build()).await().use { r ->
                    if (r.isSuccessful && (r.body?.contentLength() ?: 0) < 5_000_000) r.body?.bytes() else null
                }
            }
            bytes?.let { reencode(it) }
        }.getOrNull()
    }

    private fun reencode(data: ByteArray): ByteArray? {
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val max = 800
        val scaled = if (bmp.width > max || bmp.height > max) {
            val r = max.toFloat() / maxOf(bmp.width, bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * r).toInt(), (bmp.height * r).toInt(), true)
        } else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ stats

    private fun publishStats() {
        val map = HashMap<Long, LiveStats>()
        var speed = 0L
        var done = 0L
        var total = 0L
        for ((id, t) in trackers) {
            if (!jobs.containsKey(id)) continue
            val sp = t.speed()
            map[id] = LiveStats(sp, t.eta())
            speed += sp
            done += t.lastDone
            if (t.lastTotal > 0) total += t.lastTotal
        }
        _stats.value = map
        _summary.value = Summary(
            activeCount = jobs.size,
            speedBps = speed,
            doneBytes = done,
            totalBytes = total,
            currentTitle = if (jobs.size == 1) titles[jobs.keys.first()] else null,
        )
    }

    /** Speed over a sliding ~3 second window. */
    class SpeedTracker {
        private val times = ArrayDeque<Long>()
        private val values = ArrayDeque<Long>()
        @Volatile var lastDone = 0L
        @Volatile var lastTotal = -1L

        @Synchronized
        fun sample(done: Long, total: Long) {
            val now = System.currentTimeMillis()
            lastDone = done
            lastTotal = total
            times.addLast(now); values.addLast(done)
            while (times.size > 2 && now - times.first() > 3000) {
                times.removeFirst(); values.removeFirst()
            }
        }

        @Synchronized
        fun speed(): Long {
            if (times.size < 2) return 0
            val dt = times.last() - times.first()
            if (dt <= 0) return 0
            return ((values.last() - values.first()) * 1000 / dt).coerceAtLeast(0)
        }

        fun eta(): Long {
            val sp = speed()
            if (sp <= 0 || lastTotal <= 0) return -1
            return (lastTotal - lastDone).coerceAtLeast(0) / sp
        }
    }
}
