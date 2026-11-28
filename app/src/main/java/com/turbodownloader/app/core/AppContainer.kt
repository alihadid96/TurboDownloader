package com.turbodownloader.app.core

import android.content.Context
import com.turbodownloader.app.data.AppDatabase
import com.turbodownloader.app.data.SettingsRepository
import com.turbodownloader.app.download.DownloadEngine
import com.turbodownloader.app.download.Notifications
import com.turbodownloader.app.download.StorageManager
import com.turbodownloader.app.provider.ProviderRegistry
import com.turbodownloader.app.provider.RestrictedProvider
import com.turbodownloader.app.provider.WebMediaProvider

/** Simple manual dependency container (one per process). */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val http = Http.createClient()
    val database = AppDatabase.create(app)
    val dao = database.downloads()
    val settings = SettingsRepository(app)
    val network = NetworkMonitor(app)
    val storage = StorageManager(app)
    val notifications = Notifications(app)

    /** Restricted services are checked first; the generic web provider handles everything else. */
    val providers = ProviderRegistry(RestrictedProvider.all + WebMediaProvider(app, http))

    val engine = DownloadEngine(app, dao, settings, storage, http, network, notifications)
}
