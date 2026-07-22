package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.ApiConnectionException
import ai.paroaria.roadie.ApiConnectionTimeoutException
import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.RoadieConfig
import ai.paroaria.roadie.RoadieConfigurationException
import ai.paroaria.roadie.roadieErrorFromResponse
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.coroutines.resumeWithException
import kotlin.time.toJavaDuration

/**
 * The OkHttp-backed [DeviceEndpointClient]. Pure JVM (no Android framework), so it is
 * unit-tested with MockWebServer. Every call is a single attempt authorized with the
 * project's PUBLISHABLE key; a non-2xx response is mapped to the same typed
 * [ai.paroaria.roadie.RoadieException] the data-plane transport raises. Wire bodies
 * use the kotlinx-serialization-json DOM (no compiler plugin), matching the gateway's
 * snake_case field names byte-for-byte.
 */
internal class HttpDeviceEndpointClient(
    private val config: RoadieConfig,
    private val client: OkHttpClient = defaultClient(config),
) : DeviceEndpointClient {

    override suspend fun challenge(): String {
        val root = parse(post(CHALLENGE_PATH, EMPTY_BODY))
        return string(root, "challenge")
    }

    override suspend fun attest(request: AttestRequest): MintedToken {
        val body = buildJsonObject {
            put("key_id", request.keyId)
            put("public_key", request.publicKey)
            put("integrity_token", request.integrityToken)
            put("key_proof", request.keyProof)
            put("challenge", request.challenge)
        }
        return minted(post(ATTEST_PATH, body.toString()))
    }

    override suspend fun assert(request: AssertRequest): MintedToken {
        val body = buildJsonObject {
            put("key_id", request.keyId)
            put("assertion", request.assertion)
            put("challenge", request.challenge)
        }
        return minted(post(ASSERT_PATH, body.toString()))
    }

    /** Sends an authorized POST; returns the 2xx body bytes or throws a mapped error. */
    private suspend fun post(path: String, jsonBody: String): ByteArray {
        val key = config.publishableKey?.trim()
        if (key.isNullOrEmpty()) {
            throw RoadieConfigurationException(
                "A Roadie publishable key (rd_pk_…) is required for Play Integrity device auth.",
            )
        }
        val url = config.baseUrl.newBuilder().addPathSegments(path).build()
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $key")
            .header("User-Agent", USER_AGENT)
            .build()

        return client.newCall(request).await().use { response ->
            val bytes = response.body.bytes()
            if (response.isSuccessful) {
                bytes
            } else {
                throw roadieErrorFromResponse(
                    status = response.code,
                    body = bytes,
                    requestId = response.header("X-Request-Id"),
                    retryAfterSeconds = response.header("Retry-After")?.trim()?.toLongOrNull(),
                )
            }
        }
    }

    private fun minted(body: ByteArray): MintedToken {
        val root = parse(body)
        val expiresAt = string(root, "expires_at")
        val expiresAtEpochMs = try {
            Instant.parse(expiresAt).toEpochMilli()
        } catch (e: DateTimeParseException) {
            throw ApiDecodingException("The device token response had an unreadable expiry.", cause = e)
        }
        return MintedToken(
            token = string(root, "token"),
            expiresAtEpochMs = expiresAtEpochMs,
            endUserId = string(root, "end_user_id"),
        )
    }

    private fun parse(bytes: ByteArray): JsonObject =
        try {
            json.parseToJsonElement(bytes.decodeToString()).jsonObject
        } catch (e: Exception) {
            throw ApiDecodingException("The device auth response could not be read.", cause = e)
        }

    private fun string(root: JsonObject, key: String): String =
        // `as?` (not `.jsonPrimitive`) so a present-but-non-primitive field (an object
        // or array) maps to ApiDecodingException like a missing field, never a raw throw.
        (root[key] as? JsonPrimitive)?.content
            ?: throw ApiDecodingException("The device auth response field '$key' was missing or malformed.")

    private companion object {
        const val CHALLENGE_PATH = "v1/device/android/challenge"
        const val ATTEST_PATH = "v1/device/android/attest"
        const val ASSERT_PATH = "v1/device/android/assert"
        const val USER_AGENT = "roadie-sdk-kotlin/0.1.0"
        const val EMPTY_BODY = "{}"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val json = Json { ignoreUnknownKeys = true }

        fun defaultClient(config: RoadieConfig): OkHttpClient =
            OkHttpClient.Builder()
                .callTimeout(config.resourceTimeout.toJavaDuration())
                .connectTimeout(config.requestTimeout.toJavaDuration())
                .readTimeout(config.requestTimeout.toJavaDuration())
                .writeTimeout(config.requestTimeout.toJavaDuration())
                // Device calls are single-attempt by contract (single-use challenge) —
                // never silently re-send on a connection failure.
                .retryOnConnectionFailure(false)
                .build()
    }
}

/** Awaits an OkHttp [Call] as a cancellable suspend function, mapping transport failures. */
private suspend fun Call.await(): Response =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response) { _, resource, _ -> runCatching { resource.close() } }
                }

                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    val mapped = when (e) {
                        is SocketTimeoutException, is InterruptedIOException ->
                            ApiConnectionTimeoutException(cause = e)
                        else -> ApiConnectionException("Connection error.", cause = e)
                    }
                    continuation.resumeWithException(mapped)
                }
            },
        )
    }
