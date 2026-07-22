package ai.paroaria.roadie

/**
 * The base type for every failure the SDK surfaces (§21.1).
 *
 * Server failures are mapped from the uniform §21.1 error envelope
 * (`{ error: { type, code, message, param, request_id, doc_url } }`) onto one
 * subclass per `type`, each carrying the HTTP `status`, the machine-readable
 * `code`, the `requestId` (from `X-Request-Id` or the envelope), and — for a
 * rate limit — the `retryAfter` hint. Client-side failures (network, timeout,
 * caller abort, misconfiguration) get their own subclasses so callers can branch
 * with `is`/`when`.
 *
 * Cancellation is NOT a `RoadieException`: a cancelled coroutine surfaces
 * `kotlinx.coroutines.CancellationException`, which the SDK never wraps.
 */
public sealed class RoadieException(
    message: String,
    /** HTTP status of the response that produced the error (absent for client-side errors). */
    public val status: Int? = null,
    /** Stable, machine-readable §21.1 `code`. */
    public val code: String? = null,
    /** `X-Request-Id` of the failing request (or the envelope's own), when known. */
    public val requestId: String? = null,
    /** Offending request parameter (§21.1 `param`). */
    public val param: String? = null,
    /** Documentation URL for this error (§21.1 `doc_url`). */
    public val docUrl: String? = null,
    /** Seconds to wait before retrying, from the `Retry-After` header. */
    public val retryAfter: Long? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

// --- Envelope-mapped server errors (§21.1) ----------------------------------

/** A malformed or otherwise-invalid request (§21.1 `invalid_request_error`; also content-filter rejections). */
public class InvalidRequestException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** Authentication failed — bad or expired credential (§21.1 `authentication_error`, 401). */
public class AuthenticationException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** The credential is valid but not permitted this action (§21.1 `permission_error`, 403). */
public class PermissionException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** The requested resource does not exist or is not visible (§21.1 `not_found_error`, 404). */
public class NotFoundException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** A rate limit was hit (§21.1 `rate_limit_error`, 429); `retryAfter` may carry the hint. */
public class RateLimitException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** The project's usage quota is exhausted (§21.1 `quota_error`; `insufficient_quota`). */
public class QuotaException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** A spending cap was reached (§21.1 `budget_error`, 402). */
public class BudgetException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** An upstream provider failed (§21.1 `provider_error`). */
public class ProviderException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** An `Idempotency-Key` was reused with a different body (§21.1 `idempotency_error`, 409). */
public class IdempotencyException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

/** An unexpected gateway fault (§21.1 `internal_error`, 5xx). */
public class InternalException internal constructor(
    message: String,
    status: Int? = null,
    code: String? = null,
    requestId: String? = null,
    param: String? = null,
    docUrl: String? = null,
    retryAfter: Long? = null,
    cause: Throwable? = null,
) : RoadieException(message, status, code, requestId, param, docUrl, retryAfter, cause)

// --- Client-side errors -----------------------------------------------------

/**
 * A network-level failure (DNS, connection refused, TLS, a mid-stream socket drop).
 * The constructor is public so a sibling SDK module (e.g. the device-auth provider)
 * can raise the same typed transport error.
 */
public open class ApiConnectionException public constructor(
    message: String = "Connection error.",
    requestId: String? = null,
    cause: Throwable? = null,
) : RoadieException(message, requestId = requestId, cause = cause)

/**
 * The request exceeded its deadline. Deliberately a subclass of
 * [ApiConnectionException] but NOT retried: an image generation runs for tens of
 * seconds, so a client timeout usually means the server is still working, and a
 * blind retry would double-execute an expensive call.
 */
public class ApiConnectionTimeoutException public constructor(
    message: String = "The request timed out.",
    requestId: String? = null,
    cause: Throwable? = null,
) : ApiConnectionException(message, requestId, cause)

/** The response body could not be decoded into the expected shape. */
public class ApiDecodingException public constructor(
    message: String = "The response could not be read.",
    requestId: String? = null,
    cause: Throwable? = null,
) : RoadieException(message, requestId = requestId, cause = cause)

/** Invalid client construction or an unavailable credential (no token could be produced). */
public class RoadieConfigurationException public constructor(
    message: String,
    cause: Throwable? = null,
) : RoadieException(message, cause = cause)
