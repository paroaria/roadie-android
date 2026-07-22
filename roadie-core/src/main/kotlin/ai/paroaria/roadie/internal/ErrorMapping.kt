package ai.paroaria.roadie.internal

import ai.paroaria.roadie.AuthenticationException
import ai.paroaria.roadie.BudgetException
import ai.paroaria.roadie.IdempotencyException
import ai.paroaria.roadie.InternalException
import ai.paroaria.roadie.InvalidRequestException
import ai.paroaria.roadie.NotFoundException
import ai.paroaria.roadie.PermissionException
import ai.paroaria.roadie.ProviderException
import ai.paroaria.roadie.QuotaException
import ai.paroaria.roadie.RateLimitException
import ai.paroaria.roadie.RoadieException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The uniform §21.1 error envelope every endpoint returns on failure. */
@Serializable
internal data class ErrorEnvelope(val error: ErrorPayload)

@Serializable
internal data class ErrorPayload(
    val type: String? = null,
    val code: String? = null,
    val message: String? = null,
    val param: String? = null,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("doc_url") val docUrl: String? = null,
)

/** The ten §21.1 envelope error categories. */
private enum class ErrorKind {
    INVALID_REQUEST,
    AUTHENTICATION,
    PERMISSION,
    NOT_FOUND,
    RATE_LIMIT,
    QUOTA,
    BUDGET,
    PROVIDER,
    IDEMPOTENCY,
    INTERNAL,
}

/**
 * Builds the typed error for a non-2xx response. Prefers the §21.1 envelope's
 * `type`; overrides it for the two cross-cutting cases the gateway signals via
 * `code` (`insufficient_quota` → quota, content-filter → invalid request); and
 * falls back to the HTTP status when the body carried no recognizable envelope.
 * `requestId` / `retryAfter` come from response headers unless the envelope
 * carries its own `request_id`.
 */
internal fun errorFromResponse(
    status: Int,
    body: ByteArray,
    headerRequestId: String?,
    retryAfter: Long?,
): RoadieException {
    val payload = decodeEnvelope(body)
    val requestId = payload?.requestId ?: headerRequestId
    val message = payload?.message ?: "The gateway returned HTTP $status."
    val kind =
        override(payload?.code, payload?.message)
            ?: kindForType(payload?.type)
            ?: kindForStatus(status)
    return build(kind, message, status, payload?.code, requestId, payload?.param, payload?.docUrl, retryAfter)
}

/**
 * Maps a mid-stream `error` frame (§16.3) — which carries a §21.1 envelope but no
 * HTTP status — to a [RoadieException], classifying on the envelope `type`/`code`.
 */
internal fun errorFromStreamError(
    type: String?,
    code: String?,
    message: String?,
    requestId: String?,
): RoadieException {
    val kind = override(code, message) ?: kindForType(type) ?: ErrorKind.INVALID_REQUEST
    return build(kind, message ?: "The stream reported an error.", null, code, requestId, null, null, null)
}

private fun decodeEnvelope(body: ByteArray): ErrorPayload? =
    runCatching { RoadieJson.decodeFromString(ErrorEnvelope.serializer(), body.decodeToString()).error }
        .getOrNull()

/**
 * Whether an error body denotes quota exhaustion (`insufficient_quota` code or a
 * `quota_error` type). The retry interceptor peeks a 429 body with this so a quota
 * rejection is surfaced immediately instead of being retried into a slower failure.
 */
internal fun isQuotaEnvelope(body: ByteArray): Boolean {
    val payload = decodeEnvelope(body) ?: return false
    return payload.code == "insufficient_quota" || payload.type == "quota_error"
}

private fun kindForType(type: String?): ErrorKind? = when (type) {
    "invalid_request_error" -> ErrorKind.INVALID_REQUEST
    "authentication_error" -> ErrorKind.AUTHENTICATION
    "permission_error" -> ErrorKind.PERMISSION
    "not_found_error" -> ErrorKind.NOT_FOUND
    "rate_limit_error" -> ErrorKind.RATE_LIMIT
    "quota_error" -> ErrorKind.QUOTA
    "budget_error" -> ErrorKind.BUDGET
    "provider_error" -> ErrorKind.PROVIDER
    "idempotency_error" -> ErrorKind.IDEMPOTENCY
    "internal_error" -> ErrorKind.INTERNAL
    else -> null
}

private fun kindForStatus(status: Int): ErrorKind = when (status) {
    400 -> ErrorKind.INVALID_REQUEST
    401 -> ErrorKind.AUTHENTICATION
    402 -> ErrorKind.BUDGET
    403 -> ErrorKind.PERMISSION
    404 -> ErrorKind.NOT_FOUND
    409 -> ErrorKind.IDEMPOTENCY
    429 -> ErrorKind.RATE_LIMIT
    in 500..599 -> ErrorKind.INTERNAL
    else -> if (status in 400..499) ErrorKind.INVALID_REQUEST else ErrorKind.INTERNAL
}

/**
 * Cross-cutting overrides the gateway signals via `code`, independent of the
 * envelope `type`/HTTP status: `insufficient_quota` is a quota exhaustion (it may
 * arrive as a 429 rate-limit envelope), and a content-policy block collapses to
 * an invalid-request.
 */
private fun override(code: String?, message: String?): ErrorKind? = when {
    code == "insufficient_quota" -> ErrorKind.QUOTA
    isContentRejection(code, message) -> ErrorKind.INVALID_REQUEST
    else -> null
}

/**
 * The gateway substitutes a stable `content_filtered` code for a provider
 * content-policy block. Key off that code first; keep the substring check as a
 * fallback for an OpenAI-compatible upstream reached directly.
 */
private fun isContentRejection(code: String?, message: String?): Boolean {
    if (code == "content_filtered") return true
    val haystack = "${code ?: ""} ${message ?: ""}".lowercase()
    return haystack.contains("content filter") ||
        haystack.contains("content_filter") ||
        haystack.contains("moderation") ||
        haystack.contains("safety")
}

@Suppress("LongParameterList")
private fun build(
    kind: ErrorKind,
    message: String,
    status: Int?,
    code: String?,
    requestId: String?,
    param: String?,
    docUrl: String?,
    retryAfter: Long?,
): RoadieException = when (kind) {
    ErrorKind.INVALID_REQUEST ->
        InvalidRequestException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.AUTHENTICATION ->
        AuthenticationException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.PERMISSION ->
        PermissionException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.NOT_FOUND ->
        NotFoundException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.RATE_LIMIT ->
        RateLimitException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.QUOTA ->
        QuotaException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.BUDGET ->
        BudgetException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.PROVIDER ->
        ProviderException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.IDEMPOTENCY ->
        IdempotencyException(message, status, code, requestId, param, docUrl, retryAfter)
    ErrorKind.INTERNAL ->
        InternalException(message, status, code, requestId, param, docUrl, retryAfter)
}
