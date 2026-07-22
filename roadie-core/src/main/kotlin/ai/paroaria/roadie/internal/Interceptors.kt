package ai.paroaria.roadie.internal

import ai.paroaria.roadie.ApiConnectionException
import ai.paroaria.roadie.RoadieException
import ai.paroaria.roadie.auth.TokenProvider
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Carries an already-decided [RoadieException] through OkHttp's `IOException`
 * channel — e.g. a token-fetch failure inside [AuthInterceptor]. The `await`
 * bridge unwraps it back into the original typed error, so the caller sees a
 * `RoadieException`, never a raw `IOException`.
 */
internal class RoadieCallException(val error: RoadieException) :
    IOException(error.message ?: "Roadie request failed", error)

/**
 * Sets `Authorization: Bearer <token>` and the `User-Agent` on every attempt. It
 * runs INSIDE [RetryInterceptor], so each transient retry re-fetches the token —
 * a rebuilt request per attempt, mirroring the iOS transport. A token-fetch
 * failure is wrapped as a [RoadieCallException] so it propagates as a typed error
 * and is never retried.
 */
internal class AuthInterceptor(private val tokenProvider: TokenProvider) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = try {
            runBlocking { tokenProvider.authorizationToken() }
        } catch (e: RoadieException) {
            throw RoadieCallException(e)
        } catch (e: Exception) {
            throw RoadieCallException(
                ApiConnectionException("Failed to obtain an authorization token.", cause = e),
            )
        }
        val authorized = chain.request().newBuilder()
            .header("Authorization", "Bearer $token")
            .header("User-Agent", USER_AGENT)
            .build()
        return chain.proceed(authorized)
    }
}

/**
 * Retries pre-first-byte transient failures — network `IOException`s plus `429` /
 * `408` / `5xx` responses — up to [maxRetries], honoring `Retry-After` and
 * otherwise backing off with equal jitter (400 ms base, 8 s cap). The SAME
 * request (with its reused `Idempotency-Key`) is replayed each time, so a retried
 * idempotent create is de-duplicated by the gateway. A `429` that carries a quota
 * envelope is NOT retried — it surfaces immediately for the sender to invalidate
 * and rethrow. A 401 is not retryable here; the sender remints it once instead.
 * A timeout ([InterruptedIOException], including read/connect/call timeouts) is
 * NOT retried either — a long-running generation may still be in flight, so a
 * blind retry could double-execute an expensive call.
 */
internal class RetryInterceptor(
    private val maxRetries: Int,
    private val random: () -> Double = Math::random,
    private val sleeper: (Long) -> Unit = { millis -> if (millis > 0) Thread.sleep(millis) },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var attempt = 0
        while (true) {
            val response = try {
                chain.proceed(request)
            } catch (e: IOException) {
                // A pre-decided auth error, a timeout, a cancellation, or an
                // exhausted budget is not a transient network fault — do not retry.
                if (e is RoadieCallException ||
                    e is InterruptedIOException ||
                    chain.call().isCanceled() ||
                    attempt >= maxRetries
                ) {
                    throw e
                }
                attempt += 1
                sleeper(Backoff.retryDelayMs(attempt, null, random))
                continue
            }

            if (!shouldRetry(response, attempt)) {
                return response
            }
            val retryAfterMs = Backoff.parseRetryAfterMs(response.header("Retry-After"))
            response.close()
            attempt += 1
            sleeper(Backoff.retryDelayMs(attempt, retryAfterMs, random))
        }
    }

    private fun shouldRetry(response: Response, attempt: Int): Boolean {
        if (attempt >= maxRetries) return false
        if (!Backoff.isRetryableStatus(response.code)) return false
        // A quota rejection (a 429 with a quota envelope) is terminal — do not retry.
        if (response.code == 429 && isQuotaResponse(response)) return false
        return true
    }

    private fun isQuotaResponse(response: Response): Boolean =
        runCatching { isQuotaEnvelope(response.peekBody(MAX_PEEK_BYTES).bytes()) }.getOrDefault(false)

    private companion object {
        /** An error envelope is tiny; peeking this much is always enough to classify it. */
        const val MAX_PEEK_BYTES = 64L * 1024
    }
}
