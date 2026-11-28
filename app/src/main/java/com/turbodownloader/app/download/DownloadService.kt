package com.turbodownloader.app.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.turbodownloader.app.TurboApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the process alive while downloads run in the background and shows
 * the ongoing progress notification. The actual work is done by [DownloadEngine].
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TurboDownloader:downloads").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        if (observer == null) observe()
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val c = TurboApp.container
        val n = c.notifications.foreground(c.engine.summary.value.copy(activeCount = maxOf(1, c.engine.summary.value.activeCount)), true)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, Notifications.FOREGROUND_ID, n, type)
        } catch (e: Exception) {
            // Not allowed to start in the foreground right now (background start restriction).
            stopSelf()
        }
    }

    private fun observe() {
        val c = TurboApp.container
        observer = scope.launch {
            var emptySince = 0L
            combine(c.engine.summary, c.settings.settings) { s, st -> s to st }.collect { (summary, st) ->
                if (summary.activeCount == 0) {
                    if (emptySince == 0L) emptySince = System.currentTimeMillis()
                    // Small grace period: the next queued item usually starts right away.
                    delay(1500)
                    if (c.engine.summary.value.activeCount == 0) {
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                } else {
                    emptySince = 0L
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    nm.notify(Notifications.FOREGROUND_ID, c.notifications.foreground(summary, st.notifyProgress))
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ limits data-sync services; park running downloads so they resume next time.
        TurboApp.container.engine.suspendAllForSystem()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            } catch (e: Exception) {
                // App is in the background and may not start a foreground service; downloads still
                // continue while the process is alive and resume on next launch.
            }
        }
    }
}
