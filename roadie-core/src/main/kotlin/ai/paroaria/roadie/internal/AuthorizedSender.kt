package ai.paroaria.roadie.internal

import ai.paroaria.roadie.QuotaException
import ai.paroaria.roadie.RoadieException
import ai.paroaria.roadie.auth.TokenProvider
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * The shared authorized-POST transport every Roadie surface (chat, embeddings,
 * images, feedback) sends through, so the auth/retry semantics are identical
 * across them. Per the iOS `AuthorizedSender`:
 *
 *  - the bearer token is fetched PER ATTEMPT by [AuthInterceptor] (a transient
 *    retry re-authorizes);
 *  - a 401 remints EXACTLY ONCE (the cached client token may have just expired)
 *    and never loops — a second 401, or a static provider returning the same
 *    token, surfaces the authentication error;
 *  - an `insufficient_quota` failure drops the cached client token so the NEXT
 *    call re-mints, and the error is re-thrown UNCHANGED with no retry;
 *  - one `Idempotency-Key` (ULID) is generated per logical non-stream call and
 *    reused across every retry (transient AND the 401 remint), so a retry can
 *    never double-execute.
 *
 * The streaming variant reuses the per-attempt auth + single 401 remint but
 * carries no `Idempotency-Key` (a committed stream cannot be safely replayed).
 */
internal class AuthorizedSender(
    private val client: OkHttpClient,
    private val tokenProvider: TokenProvider,
    private val baseUrl: HttpUrl,
) {
    /** Sends an authorized POST, reminting on 401 and invalidating on quota. Returns the body bytes. */
    suspend fun post(path: String, body: RequestBody, idempotent: Boolean = true): ByteArray {
        val request = buildRequest(path, body, idempotent = idempotent)
        return try {
            consume(sendReminting(request))
        } catch (e: QuotaException) {
            tokenProvider.invalidateToken()
            throw e
        }
    }

    /**
     * Opens an authorized streaming POST, reminting once on a pre-stream 401.
     * Returns the live [Call] and its 2xx [Response]: the caller reads the response
     * body and cancels the [Call] to tear the stream down (OkHttp's sanctioned
     * cancellation primitive). A non-2xx (a normal, small §21.1 error body) is
     * drained and mapped to a [RoadieException].
     */
    suspend fun openStream(path: String, body: RequestBody): StreamConnection {
        val request = buildRequest(path, body, idempotent = false, accept = "text/event-stream")
        val firstCall = client.newCall(request)
        val first = firstCall.await()
        if (first.code != 401) return StreamConnection(firstCall, ensureStreamSuccess(first))
        first.close()
        tokenProvider.invalidateToken()
        val retryCall = client.newCall(request)
        return StreamConnection(retryCall, ensureStreamSuccess(retryCall.await()))
    }

    private fun buildRequest(
        path: String,
        body: RequestBody,
        idempotent: Boolean,
        accept: String? = null,
    ): Request {
        val url = baseUrl.newBuilder().addPathSegments(path).build()
        val builder = Request.Builder().url(url).post(body)
        if (idempotent) builder.header("Idempotency-Key", Ulid.next())
        if (accept != null) builder.header("Accept", accept)
        return builder.build()
    }

    private suspend fun execute(request: Request): Response = client.newCall(request).await()

    /** Executes the request, reminting EXACTLY ONCE on a 401. */
    private suspend fun sendReminting(request: Request): Response {
        val first = execute(request)
        if (first.code != 401) return first
        first.close()
        tokenProvider.invalidateToken()
        return execute(request)
    }

    /** Reads and closes a non-stream response: success bytes, or a mapped error. */
    private fun consume(response: Response): ByteArray = response.use { r ->
        val bytes = r.body.bytes()
        if (r.isSuccessful) bytes else throw errorFor(r, bytes)
    }

    /** Returns a successful stream response untouched; maps + throws a non-2xx (draining its body). */
    private fun ensureStreamSuccess(response: Response): Response {
        if (response.isSuccessful) return response
        response.use { r -> throw errorFor(r, r.body.bytes()) }
    }

    private fun errorFor(response: Response, body: ByteArray): RoadieException =
        errorFromResponse(
            status = response.code,
            body = body,
            headerRequestId = response.header("X-Request-Id"),
            retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull(),
        )
}

/** A committed 2xx streaming response plus the [Call] that owns it (cancel to tear down). */
internal class StreamConnection(val call: Call, val response: Response)
