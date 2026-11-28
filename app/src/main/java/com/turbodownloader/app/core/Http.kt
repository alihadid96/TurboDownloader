package com.turbodownloader.app.core

import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object Http {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/126.0 Mobile Safari/537.36 TurboDownloader/1.0"

    fun createClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    fun request(url: String, referer: String? = null): Request.Builder {
        val b = Request.Builder().url(url).header("User-Agent", USER_AGENT)
        if (referer != null) b.header("Referer", referer)
        return b
    }
}

/** Executes the call and cancels it if the coroutine is cancelled. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/** Cancels [call] when [job] completes (used to abort blocking body reads on pause). */
fun Call.cancelWith(job: Job?) = job?.invokeOnCompletion { runCatching { cancel() } }

fun httpErrorMessage(code: Int): String = when (code) {
    401, 403 -> "Access denied (HTTP $code). The link may have expired or requires permission."
    404 -> "Media not found (HTTP 404). The link may have expired or been removed."
    410 -> "The media link has expired (HTTP 410)."
    416 -> "The server rejected the requested byte range (HTTP 416)."
    429 -> "The server is rate limiting requests (HTTP 429). Try again later."
    in 500..599 -> "The server had an error (HTTP $code). Try again later."
    else -> "Unexpected server response (HTTP $code)."
}
