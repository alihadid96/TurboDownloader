package com.turbodownloader.app.download

import kotlinx.coroutines.delay

/** Global token bucket shared by every connection, so the limit applies to the total speed. */
class SpeedLimiter {
    @Volatile
    var bytesPerSecond: Long = 0
        set(value) {
            field = value
            synchronized(lock) {
                tokens = 0.0
                last = System.nanoTime()
            }
        }

    private val lock = Any()
    private var tokens = 0.0
    private var last = System.nanoTime()

    suspend fun acquire(bytes: Int) {
        while (true) {
            val limit = bytesPerSecond
            if (limit <= 0) return
            val waitMs: Long
            synchronized(lock) {
                val now = System.nanoTime()
                tokens = minOf(limit.toDouble(), tokens + (now - last) / 1e9 * limit)
                last = now
                val need = minOf(bytes.toDouble(), limit.toDouble())
                if (tokens >= need) {
                    tokens -= bytes
                    return
                }
                waitMs = (((need - tokens) / limit) * 1000).toLong().coerceIn(5, 1000)
            }
            delay(waitMs)
        }
    }
}
