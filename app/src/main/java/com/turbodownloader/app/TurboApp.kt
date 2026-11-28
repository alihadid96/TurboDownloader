package com.turbodownloader.app

import android.app.Application
import com.turbodownloader.app.core.AppContainer

class TurboApp : Application() {
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifications.createChannels()
    }

    companion object {
        lateinit var container: AppContainer
            private set
    }
}
