package com.turbodownloader.app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.turbodownloader.app.MainActivity
import com.turbodownloader.app.R
import com.turbodownloader.app.core.Fmt
import com.turbodownloader.app.data.DownloadEntity

class Notifications(private val context: Context) {

    companion object {
        const val CHANNEL_PROGRESS = "downloads_progress"
        const val CHANNEL_DONE = "downloads_done"
        const val FOREGROUND_ID = 1001
        const val EXTRA_TAB = "open_tab"
    }

    fun createChannels() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows active downloads and their speed"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tells you when a download completes or fails"
            }
        )
    }

    private fun openApp(tab: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TAB, tab)
        }
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun foreground(summary: DownloadEngine.Summary, detailed: Boolean): Notification {
        val b = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openApp("downloads", 1))
        val count = summary.activeCount
        b.setContentTitle(if (count == 1) "Downloading 1 file" else "Downloading $count files")
        if (detailed) {
            val text = buildString {
                append(Fmt.speed(summary.speedBps))
                if (summary.totalBytes > 0) {
                    append(" · ")
                    append(Fmt.bytes(summary.doneBytes)).append(" / ").append(Fmt.bytes(summary.totalBytes))
                }
                summary.currentTitle?.let { append(" · ").append(it) }
            }
            b.setContentText(text)
            if (summary.totalBytes > 0) {
                val pct = (summary.doneBytes * 100 / summary.totalBytes).toInt().coerceIn(0, 100)
                b.setProgress(100, pct, false)
            } else {
                b.setProgress(0, 0, true)
            }
        } else {
            b.setContentText("Downloads continue in the background")
        }
        return b.build()
    }

    private fun post(id: Int, n: Notification) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted
        }
    }

    fun completed(e: DownloadEntity) {
        val n = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Download complete")
            .setContentText(e.fileName)
            .setAutoCancel(true)
            .setContentIntent(openApp("library", (2000 + e.id).toInt()))
            .build()
        post((2000 + e.id).toInt(), n)
    }

    fun failed(e: DownloadEntity, message: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Download failed")
            .setContentText(e.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${e.title}\n$message"))
            .setAutoCancel(true)
            .setContentIntent(openApp("downloads", (2000 + e.id).toInt()))
            .build()
        post((2000 + e.id).toInt(), n)
    }
}
