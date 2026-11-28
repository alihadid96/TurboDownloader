package com.turbodownloader.app

import com.turbodownloader.app.convert.Id3Writer
import com.turbodownloader.app.download.DirectDownloader
import com.turbodownloader.app.provider.HlsParser
import com.turbodownloader.app.provider.PageScanner
import com.turbodownloader.app.provider.ProviderRegistry
import com.turbodownloader.app.provider.ResolutionTiers
import com.turbodownloader.app.provider.RestrictedProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersTest {

    private val master = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",DEFAULT=YES,URI="audio/en.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2",AUDIO="aud"
        1080/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="aud"
        720/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION=256x144
        https://cdn.example.com/144/index.m3u8
    """.trimIndent()

    @Test
    fun parsesMasterPlaylist() {
        val m = HlsParser.parseMaster(master, "https://example.com/video/master.m3u8")
        assertEquals(3, m.variants.size)
        assertEquals(1080, m.variants[0].height)
        assertEquals("https://example.com/video/1080/index.m3u8", m.variants[0].url)
        assertEquals("aud", m.variants[0].audioGroup)
        assertEquals("https://cdn.example.com/144/index.m3u8", m.variants[2].url)
        assertEquals(1, m.audio.size)
        assertEquals("https://example.com/video/audio/en.m3u8", m.audio[0].url)
        assertTrue(m.audio[0].isDefault)
    }

    @Test
    fun parsesMediaPlaylist() {
        val text = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            seg1.m4s
            #EXTINF:4.5,
            seg2.m4s
            #EXT-X-ENDLIST
        """.trimIndent()
        val p = HlsParser.parseMedia(text, "https://example.com/v/index.m3u8")
        assertEquals(2, p.segments.size)
        assertEquals(10.5, p.durationSec, 0.001)
        assertEquals("https://example.com/v/init.mp4", p.initSegmentUrl)
        assertNull(p.encryption)
        assertFalse(p.isLive)
    }

    @Test
    fun detectsEncryptionAndLive() {
        val text = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXTINF:6.0,
            a.ts
        """.trimIndent()
        val p = HlsParser.parseMedia(text, "https://example.com/index.m3u8")
        assertEquals("AES-128", p.encryption)
        assertTrue(p.isLive)
    }

    @Test
    fun scansPageForOpenMedia() {
        val html = """
            <html><head><title>Fallback</title>
            <meta property="og:title" content="My &amp; Video">
            <meta property="og:image" content="/thumb.jpg">
            <meta property="og:video" content="https://media.example.com/v.mp4">
            </head><body>
            <video poster="p.jpg"><source src="/files/clip-720.mp4" type="video/mp4" size="720"></video>
            <a href="downloads/song.mp3">MP3</a>
            </body></html>
        """.trimIndent()
        val page = PageScanner.scan(html, "https://example.com/watch/1")
        assertEquals("My & Video", page.title)
        assertEquals("https://example.com/thumb.jpg", page.image)
        val urls = page.candidates.map { it.url }
        assertTrue(urls.contains("https://media.example.com/v.mp4"))
        assertTrue(urls.contains("https://example.com/files/clip-720.mp4"))
        assertTrue(urls.contains("https://example.com/watch/downloads/song.mp3"))
        assertEquals(720, page.candidates.first { it.url.endsWith("clip-720.mp4") }.heightHint)
    }

    @Test
    fun splitsAndRestoresDownloadParts() {
        val total = 10L * 1024 * 1024
        val parts = DirectDownloader.Plan.split(total, 4)
        assertEquals(4, parts.size)
        assertEquals(0, parts.first().start)
        assertEquals(total - 1, parts.last().end)
        for (i in 1 until parts.size) assertEquals(parts[i - 1].end + 1, parts[i].start)
        parts[1].done.set(1234)
        val state = DirectDownloader.Plan(total, true, parts).serialize()
        val restored = DirectDownloader.Plan.parse(state)
        assertNotNull(restored)
        assertEquals(1234, restored!!.parts[1].done.get())
        assertEquals(1234, restored.downloaded())
        assertEquals(1, DirectDownloader.Plan.split(1000, 4).size)
    }

    @Test
    fun extractsAndValidatesUrls() {
        assertEquals("https://example.com/a.mp4", ProviderRegistry.extractUrl("Watch this: https://example.com/a.mp4."))
        assertNull(ProviderRegistry.normalize("not a link"))
        assertEquals("https://example.com/", ProviderRegistry.normalize("example.com").toString())
    }

    @Test
    fun restrictedHosts() {
        assertTrue(RestrictedProvider.isRestrictedHost("www.youtube.com"))
        assertTrue(RestrictedProvider.isRestrictedHost("youtu.be"))
        assertTrue(RestrictedProvider.isRestrictedHost("m.youtube.com"))
        assertFalse(RestrictedProvider.isRestrictedHost("notyoutube.com"))
        assertFalse(RestrictedProvider.isRestrictedHost("example.com"))
    }

    @Test
    fun resolutionTiers() {
        assertEquals(1080, ResolutionTiers.tierFor(1080))
        assertEquals(720, ResolutionTiers.tierFor(720))
        assertEquals(480, ResolutionTiers.tierFor(480))
        assertEquals(144, ResolutionTiers.tierFor(144))
        assertEquals(360, ResolutionTiers.tierFor(360))
    }

    @Test
    fun syncSafeSize() {
        val b = Id3Writer.syncSafe(257)
        assertEquals(listOf<Byte>(0, 0, 2, 1), b.toList())
    }
}
