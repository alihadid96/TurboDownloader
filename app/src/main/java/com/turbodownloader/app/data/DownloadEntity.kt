package com.turbodownloader.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class DownloadStatus {
    QUEUED, DOWNLOADING, MERGING, CONVERTING, PAUSED, WAITING_NETWORK, COMPLETED, FAILED, CANCELLED;

    val isActive: Boolean get() = this == DOWNLOADING || this == MERGING || this == CONVERTING
    val isFinished: Boolean get() = this == COMPLETED || this == CANCELLED
}

enum class FileCategory(val label: String) {
    VIDEO("Videos"), MUSIC("Music"), DOCUMENT("Documents"), OTHER("Other files");

    companion object {
        fun fromMime(mime: String?, fileName: String?): FileCategory {
            val m = mime?.lowercase().orEmpty()
            val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
            return when {
                m.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "ts", "3gp", "avi", "m4v") -> VIDEO
                m.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav") -> MUSIC
                m.startsWith("text/") || m.contains("pdf") || m.contains("document") || m.contains("msword") ||
                    m.contains("sheet") || m.contains("presentation") ||
                    ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "csv", "odt") -> DOCUMENT
                else -> OTHER
            }
        }
    }
}

/** How the bytes are fetched. */
enum class JobKind { DIRECT, HLS }

@Entity(
    tableName = "downloads",
    indices = [Index("status"), Index("mediaUrl")]
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** What the user pasted / shared (page or media link). */
    val sourceUrl: String,
    /** The actual media/stream URL that is downloaded. */
    val mediaUrl: String,
    /** Separate audio stream, merged into the video after download (optional). */
    val audioUrl: String? = null,
    val referer: String? = null,
    val title: String,
    val fileName: String,
    val mimeType: String,
    val category: FileCategory,
    val kind: JobKind,
    val formatLabel: String,
    /** > 0 when the result must be converted to MP3 at this bitrate (kbps). */
    val mp3Bitrate: Int = 0,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    /** Serialized resume state (byte ranges for DIRECT, segment cursor for HLS). */
    val partsState: String? = null,
    val resumable: Boolean = false,
    /** Conversion / merge progress 0..100. */
    val stageProgress: Int = 0,
    val tempPath: String? = null,
    val contentUri: String? = null,
    val filePath: String? = null,
    val finalSize: Long = 0,
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0,
    val artist: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0,
)
