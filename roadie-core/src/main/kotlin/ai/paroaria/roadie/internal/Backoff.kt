package ai.paroaria.roadie.internal

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Retry policy: which failures are safe to repeat, and how long to wait.
 *
 * Only pre-first-byte, safe-to-repeat failures retry: network errors plus `429`,
 * `408`, and `5xx` responses. Backoff is exponential with equal jitter, capped at
 * 8s, and a `Retry-After` header (delta-seconds or HTTP-date) always wins.
 */
internal object Backoff {
    private const val INITIAL_DELAY_MS = 400L
    const val MAX_DELAY_MS = 8_000L

    // The exponential term is capped at MAX_DELAY_MS well before this many
    // doublings, so clamping the shift here only prevents a Long overflow.
    private const val MAX_SHIFT = 20

    /** Retryable HTTP status codes (pre-first-byte): rate limiting and server faults. */
    fun isRetryableStatus(status: Int): Boolean =
        status == 429 || status == 408 || status in 500..599

    /**
     * Parses a `Retry-After` header into milliseconds. Supports both the
     * delta-seconds form (`"12"`) and the HTTP-date form. Returns `null` when
     * absent or unparseable.
     */
    fun parseRetryAfterMs(headerValue: String?, now: Long = System.currentTimeMillis()): Long? {
        val raw = headerValue?.trim()
        if (raw.isNullOrEmpty()) return null
        raw.toLongOrNull()?.let { return (it * 1000).coerceAtLeast(0) }
        val dateMs = runCatching {
            ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return (dateMs - now).coerceAtLeast(0)
    }

    /**
     * Delay (ms) before retry attempt [attempt] (1-based). Honors [retryAfterMs]
     * when the server provided one (capped); otherwise exponential backoff with
     * equal jitter (half fixed, half random) to avoid thundering-herd sync.
     */
    fun retryDelayMs(
        attempt: Int,
        retryAfterMs: Long?,
        random: () -> Double = Math::random,
    ): Long {
        if (retryAfterMs != null) return retryAfterMs.coerceAtMost(MAX_DELAY_MS)
        // Clamp the shift so a pathological `attempt` can never overflow the Long
        // (which would flip the delay negative); the result is capped anyway.
        val shift = (attempt - 1).coerceIn(0, MAX_SHIFT)
        val exponential = (INITIAL_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
        val half = exponential / 2.0
        return (half + random() * half).toLong()
    }
}
