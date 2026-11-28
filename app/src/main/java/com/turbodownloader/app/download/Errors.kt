package com.turbodownloader.app.download

import java.io.IOException

/** Failure that should be shown to the user as-is and not retried automatically. */
class DownloadFailure(message: String) : Exception(message)

/** The server ignored a Range request; the download must restart over a single connection. */
class RangeNotSupported : IOException("Server does not support resuming")

class InsufficientStorage(needed: Long, available: Long) : Exception(
    "Not enough storage space. Need ${com.turbodownloader.app.core.Fmt.bytes(needed)}, " +
        "only ${com.turbodownloader.app.core.Fmt.bytes(available)} free."
)
