package com.turbodownloader.app.provider

import com.turbodownloader.app.data.JobKind

enum class MediaKind { VIDEO, AUDIO, FILE }

/** One downloadable rendition (e.g. "720p" video, or the single original file). */
data class MediaFormatOption(
    val label: String,
    /** Shorter side of the frame in pixels (0 for audio / unknown). */
    val height: Int,
    val width: Int = 0,
    val url: String,
    /** Separate audio stream that must be merged with [url]. */
    val audioUrl: String? = null,
    val jobKind: JobKind,
    val mimeType: String,
    val sizeBytes: Long = -1,
    val bandwidth: Long = 0,
    val hasAudio: Boolean = true,
)

data class MediaInfo(
    val sourceUrl: String,
    val title: String,
    val thumbnailUrl: String?,
    val durationMs: Long,
    val kind: MediaKind,
    val formats: List<MediaFormatOption>,
    /** The rendition to fetch when the user asks for MP3 (smallest that still carries audio). */
    val audioSource: MediaFormatOption?,
    val providerName: String,
    val host: String,
    val artist: String? = null,
    val referer: String? = null,
)

sealed class AnalysisResult {
    data class Success(val info: MediaInfo) : AnalysisResult()
    data class NotPermitted(val provider: String, val message: String) : AnalysisResult()
    data class Failure(val message: String) : AnalysisResult()
}

/** Standard resolution tiers offered in the UI. */
object ResolutionTiers {
    val standard = listOf(1080, 720, 480, 144)

    /** Maps a frame's shorter side to its nearest tier. */
    fun tierFor(shortSide: Int): Int = when {
        shortSide >= 900 -> 1080
        shortSide >= 600 -> 720
        shortSide >= 400 -> 480
        shortSide >= 300 -> 360
        shortSide >= 200 -> 240
        shortSide > 0 -> 144
        else -> 0
    }

    fun label(tier: Int): String = when (tier) {
        1080 -> "1080p – Full HD"
        720 -> "720p – HD"
        480 -> "480p – SD"
        360 -> "360p"
        240 -> "240p"
        144 -> "144p"
        else -> "Original"
    }
}

class MediaException(message: String) : Exception(message)
