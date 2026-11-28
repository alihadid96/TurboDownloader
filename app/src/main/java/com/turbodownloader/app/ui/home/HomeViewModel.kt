package com.turbodownloader.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.turbodownloader.app.TurboApp
import com.turbodownloader.app.core.Fmt
import com.turbodownloader.app.data.DownloadEntity
import com.turbodownloader.app.data.DownloadStatus
import com.turbodownloader.app.data.FileCategory
import com.turbodownloader.app.data.JobKind
import com.turbodownloader.app.provider.AnalysisResult
import com.turbodownloader.app.provider.MediaFormatOption
import com.turbodownloader.app.provider.MediaInfo
import com.turbodownloader.app.provider.MediaKind
import com.turbodownloader.app.provider.ProviderRegistry
import com.turbodownloader.app.provider.ResolutionTiers
import com.turbodownloader.app.provider.WebMediaProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A resolution row in the UI: a standard tier, possibly without a matching rendition. */
data class ResolutionChoice(val tier: Int, val label: String, val format: MediaFormatOption?) {
    val available: Boolean get() = format != null
}

data class DuplicatePrompt(val entity: DownloadEntity, val existing: DownloadEntity)

data class HomeState(
    val url: String = "",
    val analyzing: Boolean = false,
    val result: AnalysisResult? = null,
    val resolutions: List<ResolutionChoice> = emptyList(),
    val selectedTier: Int? = null,
    val mp3Kbps: Int = 192,
    val clipboardUrl: String? = null,
    val duplicate: DuplicatePrompt? = null,
    val message: String? = null,
    /** Set after a download is queued so the UI can offer to open the Downloads tab. */
    val queuedTitle: String? = null,
)

class HomeViewModel : ViewModel() {
    private val c = TurboApp.container
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state
    private var analyzeJob: Job? = null
    private var lastClipboard: String? = null

    init {
        viewModelScope.launch {
            val s = c.settings.current()
            _state.update { it.copy(mp3Kbps = s.defaultMp3Kbps) }
        }
    }

    fun setUrl(v: String) = _state.update { it.copy(url = v) }

    fun consumeMessage() = _state.update { it.copy(message = null, queuedTitle = null) }

    fun clear() {
        analyzeJob?.cancel()
        _state.update { HomeState(mp3Kbps = it.mp3Kbps) }
    }

    /** Text shared from another app, a clipboard link, or a link sent from the in-app browser. */
    fun analyzeShared(text: String?) {
        val url = ProviderRegistry.extractUrl(text) ?: text?.trim()
        if (url.isNullOrBlank()) {
            _state.update { it.copy(message = "The shared text doesn't contain a link.") }
            return
        }
        lastClipboard = url
        _state.update { it.copy(url = url, clipboardUrl = null) }
        analyze()
    }

    fun onClipboard(text: String?) {
        val url = ProviderRegistry.extractUrl(text) ?: return
        if (url == lastClipboard || url == _state.value.url) return
        lastClipboard = url
        _state.update { it.copy(clipboardUrl = url) }
    }

    fun dismissClipboard() = _state.update { it.copy(clipboardUrl = null) }

    fun analyze() {
        val raw = _state.value.url.trim()
        if (raw.isEmpty()) {
            _state.update { it.copy(message = "Paste or type a link first.") }
            return
        }
        if (ProviderRegistry.normalize(raw) == null) {
            _state.update {
                it.copy(result = AnalysisResult.Failure("That doesn't look like a valid link. It should start with http:// or https://."))
            }
            return
        }
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            _state.update { it.copy(analyzing = true, result = null, resolutions = emptyList(), selectedTier = null) }
            val result = c.providers.analyze(raw)
            val settings = c.settings.current()
            val choices = (result as? AnalysisResult.Success)?.info?.let { buildChoices(it) } ?: emptyList()
            val preferred = pickDefault(choices, settings.defaultResolution)
            _state.update { it.copy(analyzing = false, result = result, resolutions = choices, selectedTier = preferred) }
        }
    }

    fun cancelAnalyze() {
        analyzeJob?.cancel()
        _state.update { it.copy(analyzing = false) }
    }

    private fun buildChoices(info: MediaInfo): List<ResolutionChoice> {
        if (info.kind != MediaKind.VIDEO) return emptyList()
        val byTier = info.formats.filter { it.height > 0 }.associateBy { it.height }
        val tiers = (ResolutionTiers.standard + byTier.keys).distinct().sortedDescending()
        val list = tiers.map { t -> ResolutionChoice(t, ResolutionTiers.label(t), byTier[t]) }
        // Renditions with unknown resolution are offered as "Original quality".
        val unknown = info.formats.firstOrNull { it.height == 0 }
        return if (unknown != null && byTier.isEmpty()) list + ResolutionChoice(0, "Original quality", unknown)
        else list
    }

    private fun pickDefault(choices: List<ResolutionChoice>, preferred: Int): Int? {
        val avail = choices.filter { it.available }
        if (avail.isEmpty()) return null
        return (avail.filter { it.tier in 1..preferred }.maxByOrNull { it.tier } ?: avail.minByOrNull {
            if (it.tier == 0) Int.MAX_VALUE else it.tier
        })?.tier
    }

    fun selectTier(t: Int) = _state.update { it.copy(selectedTier = t) }

    fun selectMp3(k: Int) = _state.update { it.copy(mp3Kbps = k) }

    private fun info(): MediaInfo? = (_state.value.result as? AnalysisResult.Success)?.info

    fun downloadVideo() {
        val info = info() ?: return
        val choice = _state.value.resolutions.firstOrNull { it.tier == _state.value.selectedTier && it.available }
        val format = choice?.format ?: info.formats.firstOrNull()
        if (format == null) {
            _state.update { it.copy(message = "Choose an available resolution first.") }
            return
        }
        submit(buildEntity(info, format, mp3 = 0))
    }

    /** Audio-only media or plain files: download the original as-is. */
    fun downloadOriginal() {
        val info = info() ?: return
        val format = info.formats.firstOrNull() ?: return
        submit(buildEntity(info, format, mp3 = 0))
    }

    fun downloadMp3() {
        val info = info() ?: return
        val source = info.audioSource
        if (source == null) {
            _state.update { it.copy(message = "This media has no audio track that can be converted to MP3.") }
            return
        }
        submit(buildEntity(info, source, mp3 = _state.value.mp3Kbps))
    }

    private fun buildEntity(info: MediaInfo, f: MediaFormatOption, mp3: Int): DownloadEntity {
        val base = Fmt.safeFileName(info.title)
        val ext = when {
            mp3 > 0 -> "mp3"
            f.jobKind == JobKind.HLS -> "mp4"
            else -> WebMediaProvider.extensionOf(f.url).takeIf { it.isNotEmpty() && it.length <= 5 }
                ?: Fmt.extensionForMime(f.mimeType)
        }
        val fileName = "$base.$ext"
        val mime = if (mp3 > 0) "audio/mpeg" else f.mimeType
        val label = when {
            mp3 > 0 -> "MP3 · $mp3 kbps"
            info.kind == MediaKind.FILE -> "File"
            info.kind == MediaKind.AUDIO -> "Audio · original"
            else -> f.label.substringBefore(" –")
        }
        return DownloadEntity(
            sourceUrl = info.sourceUrl,
            mediaUrl = f.url,
            audioUrl = if (mp3 > 0) null else f.audioUrl,
            referer = info.referer,
            title = info.title,
            fileName = fileName,
            mimeType = mime,
            category = if (mp3 > 0) FileCategory.MUSIC else FileCategory.fromMime(mime, fileName),
            kind = f.jobKind,
            formatLabel = label,
            mp3Bitrate = mp3,
            totalBytes = f.sizeBytes,
            thumbnailUrl = info.thumbnailUrl,
            durationMs = info.durationMs,
            artist = info.artist,
        )
    }

    private fun submit(entity: DownloadEntity) {
        viewModelScope.launch {
            val existing = c.dao.findDuplicate(entity.mediaUrl, entity.formatLabel)
            if (existing != null) {
                _state.update { it.copy(duplicate = DuplicatePrompt(entity, existing)) }
            } else {
                enqueue(entity)
            }
        }
    }

    fun confirmDuplicate() {
        val d = _state.value.duplicate ?: return
        _state.update { it.copy(duplicate = null) }
        viewModelScope.launch { enqueue(d.entity) }
    }

    fun dismissDuplicate() = _state.update { it.copy(duplicate = null) }

    private suspend fun enqueue(entity: DownloadEntity) {
        c.engine.enqueue(entity)
        _state.update { it.copy(queuedTitle = entity.fileName, message = "Added to downloads: ${entity.fileName}") }
    }

    companion object {
        fun describeExisting(e: DownloadEntity): String = when (e.status) {
            DownloadStatus.COMPLETED -> "You already downloaded this on ${Fmt.date(e.completedAt)}."
            DownloadStatus.PAUSED -> "This download is already in your list (paused)."
            else -> "This download is already in progress."
        }
    }
}
