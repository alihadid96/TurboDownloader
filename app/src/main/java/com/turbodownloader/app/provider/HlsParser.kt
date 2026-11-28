package com.turbodownloader.app.provider

import java.net.URI

/** Minimal, dependency-free HLS (m3u8) playlist parser. */
object HlsParser {

    data class Variant(
        val url: String,
        val bandwidth: Long,
        val width: Int,
        val height: Int,
        val codecs: String?,
        val audioGroup: String?,
    )

    data class AudioRendition(val groupId: String, val name: String?, val url: String, val isDefault: Boolean)

    data class Master(val variants: List<Variant>, val audio: List<AudioRendition>)

    data class Segment(val url: String, val durationSec: Double)

    data class MediaPlaylist(
        val segments: List<Segment>,
        val initSegmentUrl: String?,
        /** METHOD of any EXT-X-KEY other than NONE (e.g. AES-128, SAMPLE-AES). */
        val encryption: String?,
        val isLive: Boolean,
    ) {
        val durationSec: Double get() = segments.sumOf { it.durationSec }
    }

    fun isMaster(text: String) = text.contains("#EXT-X-STREAM-INF")

    fun isPlaylist(text: String) = text.trimStart().startsWith("#EXTM3U")

    /** Parses attribute lists like BANDWIDTH=1280000,RESOLUTION=1280x720,CODECS="avc1,mp4a". */
    fun attributes(line: String): Map<String, String> {
        val body = line.substringAfter(':', "")
        val out = LinkedHashMap<String, String>()
        var i = 0
        while (i < body.length) {
            val eq = body.indexOf('=', i)
            if (eq < 0) break
            val key = body.substring(i, eq).trim().trimStart(',')
            var j = eq + 1
            val value: String
            if (j < body.length && body[j] == '"') {
                val end = body.indexOf('"', j + 1).let { if (it < 0) body.length else it }
                value = body.substring(j + 1, end)
                j = end + 1
            } else {
                val end = body.indexOf(',', j).let { if (it < 0) body.length else it }
                value = body.substring(j, end)
                j = end
            }
            out[key.trim()] = value
            i = if (j < body.length && body[j] == ',') j + 1 else j
        }
        return out
    }

    fun resolve(base: String, ref: String): String =
        try {
            URI(base).resolve(ref.trim().replace(" ", "%20")).toString()
        } catch (e: Exception) {
            ref
        }

    fun parseMaster(text: String, baseUrl: String): Master {
        val lines = text.lines().map { it.trim() }
        val variants = ArrayList<Variant>()
        val audio = ArrayList<AudioRendition>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> {
                    val attrs = attributes(line)
                    var uriLine: String? = null
                    var k = i + 1
                    while (k < lines.size) {
                        val l = lines[k]
                        if (l.isNotEmpty() && !l.startsWith("#")) {
                            uriLine = l; break
                        }
                        k++
                    }
                    if (uriLine != null) {
                        val res = attrs["RESOLUTION"]?.split('x')
                        val w = res?.getOrNull(0)?.toIntOrNull() ?: 0
                        val h = res?.getOrNull(1)?.toIntOrNull() ?: 0
                        variants += Variant(
                            url = resolve(baseUrl, uriLine),
                            bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0,
                            width = w,
                            height = h,
                            codecs = attrs["CODECS"],
                            audioGroup = attrs["AUDIO"],
                        )
                        i = k
                    }
                }
                line.startsWith("#EXT-X-MEDIA") -> {
                    val attrs = attributes(line)
                    val uri = attrs["URI"]
                    if (attrs["TYPE"] == "AUDIO" && uri != null) {
                        audio += AudioRendition(
                            groupId = attrs["GROUP-ID"] ?: "",
                            name = attrs["NAME"],
                            url = resolve(baseUrl, uri),
                            isDefault = attrs["DEFAULT"] == "YES",
                        )
                    }
                }
            }
            i++
        }
        return Master(variants, audio)
    }

    fun parseMedia(text: String, baseUrl: String): MediaPlaylist {
        val lines = text.lines().map { it.trim() }
        val segments = ArrayList<Segment>()
        var init: String? = null
        var encryption: String? = null
        var pendingDuration = 0.0
        var ended = false
        var isVod = false
        for (line in lines) {
            when {
                line.startsWith("#EXTINF") -> {
                    pendingDuration = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                }
                line.startsWith("#EXT-X-MAP") -> {
                    attributes(line)["URI"]?.let { init = resolve(baseUrl, it) }
                }
                line.startsWith("#EXT-X-KEY") -> {
                    val method = attributes(line)["METHOD"]
                    if (method != null && method != "NONE") encryption = method
                }
                line.startsWith("#EXT-X-ENDLIST") -> ended = true
                line.startsWith("#EXT-X-PLAYLIST-TYPE") -> if (line.contains("VOD")) isVod = true
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segments += Segment(resolve(baseUrl, line), pendingDuration)
                    pendingDuration = 0.0
                }
            }
        }
        return MediaPlaylist(segments, init, encryption, isLive = !(ended || isVod))
    }
}
