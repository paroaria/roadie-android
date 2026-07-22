package ai.paroaria.roadie

import ai.paroaria.roadie.internal.errorFromResponse

/**
 * Maps a non-2xx gateway response — its HTTP [status], raw [body] bytes, and the
 * optional `X-Request-Id` / `Retry-After` header values — to the matching typed
 * [RoadieException] (the §21.1 error envelope, with a status-based fallback when
 * the body carries no recognizable envelope).
 *
 * This is the canonical way for an SDK module outside the data-plane transport
 * (for example the device-auth `TokenProvider` in `roadie-playintegrity`) to raise
 * exactly the same typed errors the transport raises, without duplicating the
 * envelope-to-exception mapping.
 */
public fun roadieErrorFromResponse(
    status: Int,
    body: ByteArray,
    requestId: String? = null,
    retryAfterSeconds: Long? = null,
): RoadieException = errorFromResponse(status, body, requestId, retryAfterSeconds)
