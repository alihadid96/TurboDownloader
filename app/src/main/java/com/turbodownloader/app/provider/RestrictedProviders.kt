package com.turbodownloader.app.provider

import okhttp3.HttpUrl

/**
 * Services whose terms do not permit downloading through third-party apps, or that protect content
 * with DRM. The app never tries to work around these; it shows an explanation instead.
 */
class RestrictedProvider(
    override val name: String,
    private val domains: List<String>,
    private val message: String,
) : MediaProvider {

    override fun handles(url: HttpUrl): Boolean = isHost(url.host, domains)

    override suspend fun analyze(url: HttpUrl): AnalysisResult = AnalysisResult.NotPermitted(name, message)

    companion object {
        fun isHost(host: String, domains: List<String>): Boolean {
            val h = host.lowercase()
            return domains.any { h == it || h.endsWith(".$it") }
        }

        val all: List<RestrictedProvider> = listOf(
            RestrictedProvider(
                "YouTube",
                listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com"),
                "YouTube does not permit downloading videos with third-party apps, so Turbo Downloader " +
                    "won't download from YouTube. To watch offline, use the Download button in the official " +
                    "YouTube app (YouTube Premium) or ask the creator for the original file.",
            ),
            RestrictedProvider(
                "Streaming service",
                listOf(
                    "netflix.com", "primevideo.com", "disneyplus.com", "hulu.com", "max.com", "hbomax.com",
                    "tv.apple.com", "shahid.mbc.net", "osn.com", "starzplay.com",
                ),
                "This service protects its videos with DRM and does not permit downloading with other apps. " +
                    "Use the service's own app to download for offline viewing.",
            ),
            RestrictedProvider(
                "Music streaming service",
                listOf("spotify.com", "music.apple.com", "deezer.com", "tidal.com", "anghami.com", "soundcloud.com"),
                "This music service does not permit downloading tracks with other apps. Use its official app's " +
                    "offline mode, or buy the track from a store that sells MP3 files.",
            ),
            RestrictedProvider(
                "Social network",
                listOf("instagram.com", "tiktok.com", "facebook.com", "fb.watch", "x.com", "twitter.com", "snapchat.com"),
                "This platform's terms do not permit downloading its media with third-party apps. Use the " +
                    "platform's own save or download option where it offers one.",
            ),
        )

        fun isRestrictedHost(host: String): Boolean = all.any { it.domains.let { d -> isHost(host, d) } }
    }
}
