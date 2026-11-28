package com.turbodownloader.app.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class ProviderRegistry(providers: List<MediaProvider>) {
    private val providers = providers.toList()

    suspend fun analyze(rawUrl: String): AnalysisResult {
        val url = normalize(rawUrl) ?: return AnalysisResult.Failure(
            "That doesn't look like a valid web link. Links must start with http:// or https://."
        )
        val provider = providers.firstOrNull { it.handles(url) }
            ?: return AnalysisResult.Failure("This website isn't supported.")
        return try {
            provider.analyze(url)
        } catch (e: MediaException) {
            AnalysisResult.Failure(e.message ?: "Could not analyze the link.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AnalysisResult.Failure("Could not analyze the link: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    companion object {
        private val urlInText = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)

        /** Pulls the first http(s) URL out of shared text such as "Check this out https://…". */
        fun extractUrl(text: String?): String? =
            text?.let { urlInText.find(it)?.value?.trimEnd('.', ',', ')', ']', '!', '?') }

        fun normalize(raw: String): okhttp3.HttpUrl? {
            val t = raw.trim()
            if (t.isEmpty()) return null
            val withScheme = if (!t.contains("://") && t.contains('.') && !t.contains(' ')) "https://$t" else t
            val url = withScheme.toHttpUrlOrNull() ?: return null
            if (url.host.isBlank() || (!url.host.contains('.') && url.host != "localhost")) return null
            return url
        }
    }
}
