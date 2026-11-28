package com.turbodownloader.app.provider

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.turbodownloader.app.core.Http
import com.turbodownloader.app.core.await
import com.turbodownloader.app.core.httpErrorMessage
import com.turbodownloader.app.data.JobKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder

/**
 * Handles openly accessible media on the web:
 *  - direct media files (mp4, webm, mp3, m4a …)
 *  - unencrypted, on-demand HLS streams (.m3u8)
 *  - web pages that openly publish their media (Open Graph video tags, <video>/<source> elements,
 *    schema.org contentUrl, direct links)
 *  - any other direct file (pdf, zip …), offered as a plain file download
 */
class WebMediaProvider(
    private val context: Context,
    private val client: OkHttpClient,
) : MediaProvider {

    override val name: String = "Web"

    override fun handles(url: HttpUrl): Boolean = true

    data class Probe(
        val finalUrl: String,
        val code: Int,
        val contentType: String?,
        val totalBytes: Long,
        val acceptsRanges: Boolean,
        val fileName: String?,
    )

    override suspend fun analyze(url: HttpUrl): AnalysisResult = analyzeUrl(url.toString(), referer = null, depth = 0)

    private suspend fun analyzeUrl(url: String, referer: String?, depth: Int): AnalysisResult {
        val probe = try {
            probe(url, referer)
        } catch (e: IOException) {
            return AnalysisResult.Failure(networkMessage(e))
        }
        if (probe.code >= 400) return AnalysisResult.Failure(httpErrorMessage(probe.code))

        val finalHost = probe.finalUrl.toHttpUrlOrNull()?.host.orEmpty()
        if (RestrictedProvider.isRestrictedHost(finalHost)) {
            val r = RestrictedProvider.all.first { it.handles(probe.finalUrl.toHttpUrlOrNull()!!) }
            return r.analyze(probe.finalUrl.toHttpUrlOrNull()!!)
        }

        val type = probe.contentType?.lowercase().orEmpty()
        val ext = extensionOf(probe.finalUrl)
        return when {
            isHlsType(type) || ext == "m3u8" -> analyzeHls(probe.finalUrl, referer, pageTitle = null, pageThumb = null)
            type.startsWith("text/html") || type.startsWith("application/xhtml") ->
                if (depth == 0) analyzePage(probe.finalUrl)
                else AnalysisResult.Failure("No downloadable media found at this link.")
            type.startsWith("video/") || type.startsWith("audio/") || ext in MEDIA_EXT ||
                (type == "application/octet-stream" && ext in MEDIA_EXT) -> analyzeDirectMedia(probe, referer)
            type == "application/dash+xml" || ext == "mpd" -> AnalysisResult.Failure(
                "DASH (.mpd) streams aren't supported. Use a direct video link or an HLS (.m3u8) link."
            )
            else -> AnalysisResult.Success(fileInfo(probe))
        }
    }

    // ---------------------------------------------------------------- probe

    suspend fun probe(url: String, referer: String?): Probe {
        val ranged = Http.request(url, referer).header("Range", "bytes=0-0").get().build()
        client.newCall(ranged).await().use { r ->
            if (r.code < 400 || r.code == 404 || r.code == 410) return r.toProbe()
        }
        // Some servers reject Range on the first request; retry plainly.
        val plain = Http.request(url, referer).get().build()
        client.newCall(plain).await().use { r -> return r.toProbe() }
    }

    private fun okhttp3.Response.toProbe(): Probe {
        val total = if (code == 206) {
            header("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1
        } else {
            header("Content-Length")?.toLongOrNull() ?: body?.contentLength() ?: -1
        }
        return Probe(
            finalUrl = request.url.toString(),
            code = code,
            contentType = header("Content-Type")?.substringBefore(';')?.trim(),
            totalBytes = total,
            acceptsRanges = code == 206,
            fileName = contentDispositionName(header("Content-Disposition")),
        )
    }

    // ---------------------------------------------------------------- direct media

    private suspend fun analyzeDirectMedia(probe: Probe, referer: String?): AnalysisResult {
        val meta = readMetadata(probe.finalUrl, referer)
        val type = probe.contentType?.lowercase().orEmpty()
        val ext = extensionOf(probe.finalUrl)
        val isAudio = type.startsWith("audio/") || ext in AUDIO_EXT || (meta != null && !meta.hasVideo && meta.hasAudio)
        val mime = when {
            type.startsWith("video/") || type.startsWith("audio/") -> type
            ext == "mp4" || ext == "m4v" -> "video/mp4"
            ext == "webm" -> "video/webm"
            ext == "mkv" -> "video/x-matroska"
            ext == "mov" -> "video/quicktime"
            ext == "mp3" -> "audio/mpeg"
            ext == "m4a" -> "audio/mp4"
            ext == "ogg" || ext == "oga" -> "audio/ogg"
            ext == "opus" -> "audio/opus"
            ext == "wav" -> "audio/wav"
            ext == "flac" -> "audio/flac"
            else -> if (isAudio) "audio/mpeg" else "video/mp4"
        }
        val shortSide = meta?.let { minOf(it.width, it.height).takeIf { s -> s > 0 } ?: maxOf(it.width, it.height) } ?: 0
        val tier = ResolutionTiers.tierFor(shortSide)
        val format = MediaFormatOption(
            label = if (isAudio) "Original audio" else ResolutionTiers.label(tier),
            height = if (isAudio) 0 else tier,
            width = meta?.width ?: 0,
            url = probe.finalUrl,
            jobKind = JobKind.DIRECT,
            mimeType = mime,
            sizeBytes = probe.totalBytes,
            hasAudio = meta?.hasAudio ?: true,
        )
        val title = meta?.title?.takeIf { it.isNotBlank() }
            ?: probe.fileName?.substringBeforeLast('.')
            ?: titleFromUrl(probe.finalUrl)
        return AnalysisResult.Success(
            MediaInfo(
                sourceUrl = probe.finalUrl,
                title = title,
                thumbnailUrl = meta?.thumbnailPath,
                durationMs = meta?.durationMs ?: 0,
                kind = if (isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
                formats = listOf(format),
                audioSource = if (format.hasAudio) format else null,
                providerName = "Direct link",
                host = hostOf(probe.finalUrl),
                artist = meta?.artist,
                referer = referer,
            )
        )
    }

    data class Meta(
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val title: String?,
        val artist: String?,
        val hasVideo: Boolean,
        val hasAudio: Boolean,
        val thumbnailPath: String?,
    )

    private suspend fun readMetadata(url: String, referer: String?): Meta? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(25_000) {
            val r = MediaMetadataRetriever()
            try {
                val headers = HashMap<String, String>()
                headers["User-Agent"] = Http.USER_AGENT
                if (referer != null) headers["Referer"] = referer
                r.setDataSource(url, headers)
                val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) {
                    val t = w; w = h; h = t
                }
                val hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                val thumbFile = File(context.cacheDir, "thumbs/${url.hashCode()}.jpg")
                thumbFile.parentFile?.mkdirs()
                val art = r.embeddedPicture
                val saved = when {
                    art != null -> {
                        thumbFile.writeBytes(art); true
                    }
                    hasVideo -> {
                        val frame = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (frame != null) {
                            FileOutputStream(thumbFile).use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                            frame.recycle(); true
                        } else false
                    }
                    else -> false
                }
                Meta(
                    width = w,
                    height = h,
                    durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                    title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                    artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    hasVideo = hasVideo,
                    hasAudio = hasAudio || !hasVideo,
                    thumbnailPath = if (saved) Uri.fromFile(thumbFile).toString() else null,
                )
            } catch (e: Exception) {
                null
            } finally {
                runCatching { r.release() }
            }
        }
    }

    // ---------------------------------------------------------------- HLS

    private suspend fun fetchText(url: String, referer: String?, maxBytes: Long = 3_000_000): String {
        val req = Http.request(url, referer).get().build()
        client.newCall(req).await().use { r ->
            if (!r.isSuccessful) throw MediaException(httpErrorMessage(r.code))
            val body = r.body ?: throw MediaException("Empty response from server.")
            val len = body.contentLength()
            if (len > maxBytes) throw MediaException("The page is too large to scan for media.")
            val source = body.source()
            source.request(maxBytes)
            val buffer = source.buffer
            val n = minOf(buffer.size, maxBytes)
            return withContext(Dispatchers.IO) { buffer.readUtf8(n) }
        }
    }

    private suspend fun analyzeHls(
        url: String,
        referer: String?,
        pageTitle: String?,
        pageThumb: String?,
    ): AnalysisResult = withContext(Dispatchers.IO) {
        val text = try {
            fetchText(url, referer)
        } catch (e: MediaException) {
            return@withContext AnalysisResult.Failure(e.message ?: "Could not read the stream.")
        } catch (e: IOException) {
            return@withContext AnalysisResult.Failure(networkMessage(e))
        }
        if (!HlsParser.isPlaylist(text)) return@withContext AnalysisResult.Failure("The stream playlist is not valid.")

        val title = pageTitle ?: titleFromUrl(url)
        if (!HlsParser.isMaster(text)) {
            val media = HlsParser.parseMedia(text, url)
            checkPlayable(media)?.let { return@withContext it }
            val f = MediaFormatOption(
                label = "Original quality",
                height = 0,
                url = url,
                jobKind = JobKind.HLS,
                mimeType = "video/mp4",
                sizeBytes = -1,
            )
            return@withContext AnalysisResult.Success(
                MediaInfo(url, title, pageThumb, (media.durationSec * 1000).toLong(), MediaKind.VIDEO,
                    listOf(f), f, "HLS stream", hostOf(url), referer = referer)
            )
        }

        val master = HlsParser.parseMaster(text, url)
        if (master.variants.isEmpty()) return@withContext AnalysisResult.Failure("The stream has no playable variants.")

        // Read one media playlist to learn the duration and make sure the stream is open.
        val sample = master.variants.minByOrNull { it.bandwidth }!!
        val samplePlaylist = try {
            HlsParser.parseMedia(fetchText(sample.url, referer), sample.url)
        } catch (e: Exception) {
            return@withContext AnalysisResult.Failure("Could not read the stream: ${e.message}")
        }
        checkPlayable(samplePlaylist)?.let { return@withContext it }
        val durationSec = samplePlaylist.durationSec

        fun audioFor(v: HlsParser.Variant): String? {
            val group = v.audioGroup ?: return null
            val inGroup = master.audio.filter { it.groupId == group }
            return (inGroup.firstOrNull { it.isDefault } ?: inGroup.firstOrNull())?.url
        }

        val videoVariants = master.variants.filter { it.height > 0 || it.width > 0 || it.codecs?.contains("avc") == true || it.codecs?.contains("hvc") == true || it.codecs?.contains("hev") == true }
        val options = (if (videoVariants.isEmpty()) master.variants else videoVariants).map { v ->
            val short = if (v.width > 0 && v.height > 0) minOf(v.width, v.height) else v.height
            val tier = ResolutionTiers.tierFor(short)
            val audio = audioFor(v)
            MediaFormatOption(
                label = if (tier > 0) ResolutionTiers.label(tier) else "Original quality",
                height = tier,
                width = v.width,
                url = v.url,
                audioUrl = audio,
                jobKind = JobKind.HLS,
                mimeType = "video/mp4",
                sizeBytes = if (v.bandwidth > 0 && durationSec > 0) (v.bandwidth / 8.0 * durationSec).toLong() else -1,
                bandwidth = v.bandwidth,
                hasAudio = audio != null || v.codecs == null || AUDIO_CODECS.any { v.codecs?.contains(it) == true },
            )
        }
        val best = options.groupBy { it.height }.map { (_, list) -> list.maxByOrNull { it.bandwidth }!! }
            .sortedByDescending { it.height }

        val audioOnly = master.audio.firstOrNull { it.isDefault } ?: master.audio.firstOrNull()
        val audioSource = if (audioOnly != null) {
            MediaFormatOption("Audio", 0, url = audioOnly.url, jobKind = JobKind.HLS, mimeType = "audio/mp4")
        } else best.filter { it.hasAudio }.minByOrNull { it.bandwidth }

        AnalysisResult.Success(
            MediaInfo(url, title, pageThumb, (durationSec * 1000).toLong(), MediaKind.VIDEO, best,
                audioSource, "HLS stream", hostOf(url), referer = referer)
        )
    }

    private fun checkPlayable(p: HlsParser.MediaPlaylist): AnalysisResult? = when {
        p.encryption != null -> AnalysisResult.NotPermitted(
            "Protected stream",
            "This stream is encrypted (${p.encryption}). Turbo Downloader does not download protected content.",
        )
        p.isLive -> AnalysisResult.Failure("This is a live stream. Only finished (on-demand) streams can be downloaded.")
        p.segments.isEmpty() -> AnalysisResult.Failure("The stream has no segments to download.")
        else -> null
    }

    // ---------------------------------------------------------------- web page

    private suspend fun analyzePage(pageUrl: String): AnalysisResult = withContext(Dispatchers.IO) {
        val html = try {
            fetchText(pageUrl, null)
        } catch (e: MediaException) {
            return@withContext AnalysisResult.Failure(e.message ?: "Could not open the page.")
        } catch (e: IOException) {
            return@withContext AnalysisResult.Failure(networkMessage(e))
        }
        val page = PageScanner.scan(html, pageUrl)
        val candidates = page.candidates
            .filter { c -> c.url.toHttpUrlOrNull()?.host?.let { !RestrictedProvider.isRestrictedHost(it) } == true }
            .take(6)
        if (candidates.isEmpty()) {
            return@withContext AnalysisResult.Failure(
                "No downloadable media was found on this page. The site may not publish its media openly, " +
                    "or it loads it in a way that can't be downloaded."
            )
        }

        candidates.firstOrNull { extensionOf(it.url) == "m3u8" || it.type?.contains("mpegurl") == true }?.let { hls ->
            val r = analyzeHls(hls.url, pageUrl, page.title, page.image)
            if (r is AnalysisResult.Success) return@withContext r.copy(info = r.info.copy(sourceUrl = pageUrl))
        }

        val results = coroutineScope {
            candidates.filter { extensionOf(it.url) != "m3u8" }.take(4).map { c ->
                async { runCatching { c to analyzeUrl(c.url, pageUrl, depth = 1) }.getOrNull() }
            }.awaitAll().filterNotNull()
        }
        val infos = results.mapNotNull { (c, r) -> (r as? AnalysisResult.Success)?.info?.let { c to it } }
        if (infos.isEmpty()) {
            val err = results.firstNotNullOfOrNull { it.second as? AnalysisResult.NotPermitted }
                ?: results.firstNotNullOfOrNull { it.second as? AnalysisResult.Failure }
            return@withContext err ?: AnalysisResult.Failure("The media on this page could not be opened.")
        }
        val formats = infos.flatMap { (c, info) ->
            info.formats.map { f ->
                if (f.height == 0 && c.heightHint > 0) f.copy(height = ResolutionTiers.tierFor(c.heightHint),
                    label = ResolutionTiers.label(ResolutionTiers.tierFor(c.heightHint))) else f
            }
        }.groupBy { it.height }.map { (_, l) -> l.maxByOrNull { maxOf(it.sizeBytes, it.bandwidth) }!! }
            .sortedByDescending { it.height }
        val first = infos.first().second
        val kind = if (formats.any { it.mimeType.startsWith("video") }) MediaKind.VIDEO else first.kind
        AnalysisResult.Success(
            first.copy(
                sourceUrl = pageUrl,
                title = page.title ?: first.title,
                thumbnailUrl = page.image ?: first.thumbnailUrl,
                formats = formats,
                audioSource = formats.filter { it.hasAudio }.minByOrNull { if (it.sizeBytes > 0) it.sizeBytes else Long.MAX_VALUE } ?: first.audioSource,
                kind = kind,
                providerName = "Web page",
                host = hostOf(pageUrl),
                referer = pageUrl,
            )
        )
    }

    // ---------------------------------------------------------------- plain file

    private fun fileInfo(p: Probe): MediaInfo {
        val mime = p.contentType ?: "application/octet-stream"
        val f = MediaFormatOption("Original file", 0, url = p.finalUrl, jobKind = JobKind.DIRECT, mimeType = mime,
            sizeBytes = p.totalBytes, hasAudio = false)
        val name = p.fileName ?: titleFromUrl(p.finalUrl)
        return MediaInfo(p.finalUrl, name, null, 0, MediaKind.FILE, listOf(f), null, "File", hostOf(p.finalUrl))
    }

    companion object {
        val MEDIA_EXT = setOf("mp4", "m4v", "webm", "mkv", "mov", "3gp", "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "ts")
        val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac")
        val AUDIO_CODECS = listOf("mp4a", "ac-3", "ec-3", "opus", "mp3")

        fun isHlsType(t: String) = t.contains("mpegurl")

        fun extensionOf(url: String): String {
            val path = url.toHttpUrlOrNull()?.encodedPath ?: url.substringBefore('?')
            val last = path.substringAfterLast('/')
            return if (last.contains('.')) last.substringAfterLast('.').lowercase() else ""
        }

        fun hostOf(url: String): String = url.toHttpUrlOrNull()?.host ?: ""

        fun titleFromUrl(url: String): String {
            val seg = url.toHttpUrlOrNull()?.pathSegments?.lastOrNull { it.isNotBlank() } ?: return "download"
            val decoded = runCatching { URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg)
            return decoded.substringBeforeLast('.').ifBlank { "download" }
        }

        fun contentDispositionName(header: String?): String? {
            if (header == null) return null
            Regex("filename\\*=(?:UTF-8'')?([^;]+)", RegexOption.IGNORE_CASE).find(header)?.let {
                return runCatching { URLDecoder.decode(it.groupValues[1].trim('"', ' '), "UTF-8") }.getOrNull()
            }
            Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)?.let {
                return it.groupValues[1].trim()
            }
            return null
        }

        fun networkMessage(e: IOException): String = when (e) {
            is java.net.UnknownHostException -> "Can't reach the server. Check your internet connection or the link."
            is java.net.SocketTimeoutException -> "The server took too long to respond. Try again."
            is javax.net.ssl.SSLException -> "Secure connection failed (${e.message})."
            else -> "Network error: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
