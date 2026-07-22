package ai.paroaria.roadie.internal

import ai.paroaria.roadie.ApiConnectionException
import ai.paroaria.roadie.ApiConnectionTimeoutException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlin.coroutines.resumeWithException

/**
 * Awaits an OkHttp [Call] as a cancellable suspend function. Cancelling the
 * calling coroutine cancels the underlying call (releasing the socket); a
 * transport failure is mapped to a typed [ai.paroaria.roadie.RoadieException] —
 * a [RoadieCallException] unwrapped to its original error, a timeout to
 * [ApiConnectionTimeoutException], anything else to [ApiConnectionException].
 */
internal suspend fun Call.await(): Response =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response) { _, resource, _ -> resource.closeQuietly() }
                }

                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    continuation.resumeWithException(mapTransportError(e))
                }
            },
        )
    }

private fun Response.closeQuietly() {
    runCatching { close() }
}

private fun mapTransportError(e: IOException): Throwable = when {
    e is RoadieCallException -> e.error
    e is SocketTimeoutException || e is InterruptedIOException ->
        ApiConnectionTimeoutException(cause = e)
    else -> ApiConnectionException("Connection error.", cause = e)
}
