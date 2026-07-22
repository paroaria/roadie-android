package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.RoadieConfigurationException
import android.content.Context
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.IntegrityTokenRequest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The real [IntegrityTokenFetcher]: requests a Google Play Integrity CLASSIC verdict
 * token bound to the server-issued nonce (`setNonce`), attributing the request to the
 * linked Cloud project when [cloudProjectNumber] is configured. Any Play Integrity
 * failure (Play Services missing/outdated, an API error) surfaces as a
 * [RoadieConfigurationException] so device auth fails visibly.
 */
internal class PlayIntegrityTokenFetcher(
    private val context: Context,
    private val cloudProjectNumber: Long?,
) : IntegrityTokenFetcher {

    override suspend fun requestToken(nonce: String): String {
        val manager = try {
            IntegrityManagerFactory.create(context)
        } catch (e: Exception) {
            throw RoadieConfigurationException("Google Play Integrity is unavailable on this device.", e)
        }
        val builder = IntegrityTokenRequest.builder().setNonce(nonce)
        if (cloudProjectNumber != null) builder.setCloudProjectNumber(cloudProjectNumber)
        val request = builder.build()

        return suspendCancellableCoroutine { continuation ->
            manager.requestIntegrityToken(request)
                .addOnSuccessListener { response -> continuation.resume(response.token()) }
                .addOnFailureListener { error ->
                    continuation.resumeWithException(
                        RoadieConfigurationException("The Play Integrity token request failed.", error),
                    )
                }
        }
    }
}
