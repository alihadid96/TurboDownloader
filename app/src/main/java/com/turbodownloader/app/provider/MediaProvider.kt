package com.turbodownloader.app.provider

import okhttp3.HttpUrl

/**
 * A media provider knows how to turn a URL into [MediaInfo]. Providers are independent of the
 * download manager: they only describe *what* can be downloaded; [com.turbodownloader.app.download.DownloadEngine]
 * decides *how*. New authorized providers are added by implementing this interface and registering
 * them in [ProviderRegistry].
 */
interface MediaProvider {
    val name: String

    /** True if this provider is responsible for the URL. Checked in registration order. */
    fun handles(url: HttpUrl): Boolean

    suspend fun analyze(url: HttpUrl): AnalysisResult
}
