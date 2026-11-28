package com.turbodownloader.app.ui.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SendToMobile
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.turbodownloader.app.provider.RestrictedProvider
import com.turbodownloader.app.ui.theme.TurboColors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val MEDIA_URL = Regex(
    "\\.(mp4|m4v|webm|mov|mkv|mp3|m4a|aac|ogg|opus|flac|wav|m3u8)(\\?|$)",
    RegexOption.IGNORE_CASE,
)

/**
 * In-app browser. Media is detected passively: the browser notices requests for media files that the
 * page itself makes, and links the site offers for download. No scripts are injected and no site
 * restrictions are bypassed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(onSendToDownloader: (String) -> Unit) {
    var address by rememberSaveable { mutableStateOf("https://") }
    var currentUrl by rememberSaveable { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var showSheet by remember { mutableStateOf(false) }
    val detected = remember { mutableStateListOf<String>() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val focus = LocalFocusManager.current

    val restricted = currentUrl.toHttpUrlOrNull()?.host?.let { RestrictedProvider.isRestrictedHost(it) } == true

    fun go(raw: String) {
        val t = raw.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains('.') && !t.contains(' ') -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(t, "UTF-8")
        }
        webView?.loadUrl(url)
        focus.clearFocus()
    }

    BackHandler(enabled = canBack) { webView?.goBack() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { webView?.goBack() }, enabled = canBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            IconButton(onClick = { webView?.goForward() }, enabled = canForward) { Icon(Icons.Filled.ArrowForward, "Forward") }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Search or type address") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go(address) }),
                textStyle = MaterialTheme.typography.bodyMedium,
            )
            IconButton(onClick = { webView?.reload() }) { Icon(Icons.Filled.Refresh, "Refresh") }
            IconButton(onClick = { if (currentUrl.isNotBlank()) onSendToDownloader(currentUrl) }, enabled = currentUrl.isNotBlank()) {
                Icon(Icons.Filled.SendToMobile, "Send page to downloader")
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
        }
        if (restricted) {
            Text(
                "This site doesn't permit downloading its media, so media detection is off here.",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = TurboColors.Warning,
            )
        }
        Box(Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                currentUrl = url
                                address = url
                                detected.clear()
                                canBack = view.canGoBack()
                                canForward = view.canGoForward()
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                currentUrl = url
                                address = url
                                canBack = view.canGoBack()
                                canForward = view.canGoForward()
                            }

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                val u = request.url.toString()
                                if (MEDIA_URL.containsMatchIn(u)) {
                                    val host = request.url.host.orEmpty()
                                    if (!RestrictedProvider.isRestrictedHost(host)) {
                                        view.post {
                                            val pageHost = currentUrl.toHttpUrlOrNull()?.host.orEmpty()
                                            if (!RestrictedProvider.isRestrictedHost(pageHost) && u !in detected && detected.size < 50) {
                                                detected.add(u)
                                            }
                                        }
                                    }
                                }
                                return null // never modify the page's traffic
                            }
                        }
                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        setDownloadListener { url, _, _, _, _ ->
                            // The site itself offered this file for download.
                            onSendToDownloader(url)
                        }
                        webView = this
                        if (currentUrl.isNotBlank()) loadUrl(currentUrl)
                    }
                },
            )
            if (currentUrl.isBlank()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(60.dp))
                    Icon(Icons.Filled.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text("Browse a site, then tap the media button when a video is detected.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (detected.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showSheet = true },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(16.dp),
                    icon = {
                        BadgedBox(badge = { Badge { Text("${detected.size}") } }) {
                            Icon(Icons.Filled.Download, contentDescription = null)
                        }
                    },
                    text = { Text("Media found") },
                )
            }
        }
    }

    if (showSheet) {
        ModalBottomSheet(onDismissRequest = { showSheet = false }) {
            Text(
                "Media on this page",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.padding(bottom = 24.dp)) {
                items(detected.toList()) { u ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                showSheet = false
                                onSendToDownloader(u)
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(u, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
