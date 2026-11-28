package com.turbodownloader.app.core

import java.text.DateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    fun bytes(b: Long): String {
        if (b < 0) return "Unknown size"
        if (b < 1024) return "$b B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = b / 1024.0
        var i = 0
        while (v >= 1024 && i < units.lastIndex) {
            v /= 1024; i++
        }
        return if (v >= 100) String.format(Locale.US, "%.0f %s", v, units[i])
        else String.format(Locale.US, "%.1f %s", v, units[i])
    }

    fun speed(bps: Long): String = if (bps <= 0) "0 KB/s" else bytes(bps) + "/s"

    fun duration(ms: Long): String {
        if (ms <= 0) return "--:--"
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun eta(seconds: Long): String = when {
        seconds < 0 -> "calculating…"
        seconds < 60 -> "${seconds}s left"
        seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s left"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m left"
    }

    fun date(ms: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

    /** Removes characters not allowed in file names on Android/FAT. */
    fun safeFileName(name: String, maxLen: Int = 120): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.')
        val result = if (cleaned.isBlank()) "download" else cleaned
        return if (result.length > maxLen) result.take(maxLen).trim() else result
    }

    fun extensionForMime(mime: String): String = when (mime.lowercase()) {
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/x-matroska" -> "mkv"
        "video/quicktime" -> "mov"
        "video/mp2t" -> "ts"
        "video/3gpp" -> "3gp"
        "audio/mpeg" -> "mp3"
        "audio/mp4", "audio/x-m4a", "audio/aac" -> "m4a"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/flac" -> "flac"
        "audio/wav", "audio/x-wav" -> "wav"
        "application/pdf" -> "pdf"
        "application/zip" -> "zip"
        "application/vnd.android.package-archive" -> "apk"
        "text/plain" -> "txt"
        else -> android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
    }
}
