package ai.paroaria.roadie.internal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackoffTest {
    @Test
    fun `retryable statuses are 429 408 and 5xx only`() {
        assertTrue(Backoff.isRetryableStatus(429))
        assertTrue(Backoff.isRetryableStatus(408))
        assertTrue(Backoff.isRetryableStatus(500))
        assertTrue(Backoff.isRetryableStatus(503))
        assertFalse(Backoff.isRetryableStatus(400))
        assertFalse(Backoff.isRetryableStatus(401))
        assertFalse(Backoff.isRetryableStatus(404))
        assertFalse(Backoff.isRetryableStatus(200))
    }

    @Test
    fun `Retry-After delta seconds parse to milliseconds`() {
        assertEquals(12_000L, Backoff.parseRetryAfterMs("12"))
        assertEquals(0L, Backoff.parseRetryAfterMs("0"))
    }

    @Test
    fun `Retry-After HTTP-date parses to a delay from now`() {
        val now = 1_000_000L
        // now + 30s as an RFC-1123 date.
        val date = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
            java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now + 30_000), java.time.ZoneOffset.UTC),
        )
        assertEquals(30_000L, Backoff.parseRetryAfterMs(date, now))
    }

    @Test
    fun `blank or unparseable Retry-After yields null`() {
        assertNull(Backoff.parseRetryAfterMs(null))
        assertNull(Backoff.parseRetryAfterMs("   "))
        assertNull(Backoff.parseRetryAfterMs("not-a-date"))
    }

    @Test
    fun `Retry-After wins over backoff and is capped`() {
        assertEquals(3_000L, Backoff.retryDelayMs(attempt = 1, retryAfterMs = 3_000L))
        assertEquals(Backoff.MAX_DELAY_MS, Backoff.retryDelayMs(attempt = 1, retryAfterMs = 60_000L))
    }

    @Test
    fun `equal-jitter backoff stays within its per-attempt bounds`() {
        // attempt 1 → base 400ms, equal jitter → [200, 400]; attempt 2 → 800 → [400, 800].
        repeat(200) {
            val d1 = Backoff.retryDelayMs(attempt = 1, retryAfterMs = null)
            assertTrue(d1 in 200L..400L, "attempt 1 delay $d1 out of [200,400]")
            val d2 = Backoff.retryDelayMs(attempt = 2, retryAfterMs = null)
            assertTrue(d2 in 400L..800L, "attempt 2 delay $d2 out of [400,800]")
        }
    }

    @Test
    fun `backoff is capped at 8 seconds`() {
        // A large attempt with a fixed max-random still cannot exceed the cap.
        val delay = Backoff.retryDelayMs(attempt = 20, retryAfterMs = null, random = { 1.0 })
        assertEquals(Backoff.MAX_DELAY_MS, delay)
    }

    @Test
    fun `a pathologically large attempt stays within bounds and never overflows negative`() {
        for (attempt in intArrayOf(1, 32, 64, 1_000, Int.MAX_VALUE)) {
            val delay = Backoff.retryDelayMs(attempt, retryAfterMs = null, random = { 1.0 })
            assertTrue(delay in 0L..Backoff.MAX_DELAY_MS, "attempt $attempt produced $delay")
        }
    }
}
