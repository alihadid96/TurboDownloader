package com.turbodownloader.app.provider

/**
 * Reads media that a web page openly publishes in its HTML. It does not execute or inject any
 * script; it only looks at standard markup (Open Graph / Twitter cards, <video>, <audio>, <source>,
 * schema.org JSON-LD contentUrl and plain links to media files).
 */
object PageScanner {

    data class Candidate(val url: String, val type: String?, val heightHint: Int)

    data class Page(val title: String?, val image: String?, val candidates: List<Candidate>)

    private val metaTag = Regex("<meta\\s[^>]*>", RegexOption.IGNORE_CASE)
    private val titleTag = Regex("<title[^>]*>([^<]{1,300})</title>", RegexOption.IGNORE_CASE)
    private val mediaTag = Regex("<(video|audio|source)\\s[^>]*>", RegexOption.IGNORE_CASE)
    private val linkTag = Regex("<a\\s[^>]*href\\s*=\\s*[\"']([^\"']+\\.(?:mp4|m4v|webm|mov|mkv|mp3|m4a|ogg|opus|flac|wav|m3u8)(?:\\?[^\"']*)?)[\"']", RegexOption.IGNORE_CASE)
    private val contentUrl = Regex("\"contentUrl\"\\s*:\\s*\"([^\"]+)\"")
    private val attr = Regex("([a-zA-Z_:\\-]+)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)")

    fun attributes(tag: String): Map<String, String> =
        attr.findAll(tag).associate { m ->
            m.groupValues[1].lowercase() to m.groupValues[2].trim('"', '\'')
        }

    fun scan(html: String, baseUrl: String): Page {
        var title: String? = null
        var image: String? = null
        val found = LinkedHashMap<String, Candidate>()

        fun add(raw: String?, type: String? = null, height: Int = 0) {
            if (raw.isNullOrBlank()) return
            val cleaned = decodeEntities(raw.trim()).replace("\\/", "/")
            if (cleaned.startsWith("blob:") || cleaned.startsWith("data:") || cleaned.startsWith("javascript:")) return
            val abs = HlsParser.resolve(baseUrl, cleaned)
            if (!abs.startsWith("http://") && !abs.startsWith("https://")) return
            val existing = found[abs]
            if (existing == null || (existing.heightHint == 0 && height > 0)) found[abs] = Candidate(abs, type, height)
        }

        for (m in metaTag.findAll(html)) {
            val a = attributes(m.value)
            val key = (a["property"] ?: a["name"] ?: a["itemprop"])?.lowercase() ?: continue
            val content = a["content"] ?: continue
            when (key) {
                "og:title", "twitter:title" -> if (title == null) title = decodeEntities(content)
                "og:image", "og:image:url", "og:image:secure_url", "twitter:image" ->
                    if (image == null) image = HlsParser.resolve(baseUrl, decodeEntities(content))
                "og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream", "contenturl" ->
                    add(content, a["type"])
                "og:audio", "og:audio:url", "og:audio:secure_url" -> add(content, "audio")
            }
        }
        // og:video:type that follows og:video is a common pattern but the URL is what matters.

        for (m in mediaTag.findAll(html)) {
            val a = attributes(m.value)
            val h = (a["res"] ?: a["size"] ?: a["data-res"] ?: a["label"] ?: a["height"])
                ?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            add(a["src"] ?: a["data-src"], a["type"], h)
            if (m.groupValues[1].equals("video", true)) {
                a["poster"]?.let { if (image == null) image = HlsParser.resolve(baseUrl, decodeEntities(it)) }
            }
        }
        for (m in contentUrl.findAll(html)) add(m.groupValues[1])
        for (m in linkTag.findAll(html)) add(m.groupValues[1])

        if (title == null) title = titleTag.find(html)?.groupValues?.get(1)?.let { decodeEntities(it.trim()) }

        // Only keep URLs that look like media (embed players such as og:video pointing to an HTML page are skipped
        // later by analysis if they turn out not to be media).
        return Page(title?.takeIf { it.isNotBlank() }, image, found.values.toList())
    }

    fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#x2F;", "/")
        .replace("&#47;", "/")
}
