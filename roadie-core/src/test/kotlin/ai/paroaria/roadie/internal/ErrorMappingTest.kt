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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class ErrorMappingTest {
    private fun map(status: Int, json: String, requestId: String? = null, retryAfter: Long? = null): RoadieException =
        errorFromResponse(status, json.toByteArray(), requestId, retryAfter)

    private fun envelope(type: String, code: String = "some_code", message: String = "boom"): String =
        """{"error":{"type":"$type","code":"$code","message":"$message"}}"""

    @Test
    fun `each envelope type maps to its exception class`() {
        assertInstanceOf(InvalidRequestException::class.java, map(400, envelope("invalid_request_error")))
        assertInstanceOf(AuthenticationException::class.java, map(401, envelope("authentication_error")))
        assertInstanceOf(PermissionException::class.java, map(403, envelope("permission_error")))
        assertInstanceOf(NotFoundException::class.java, map(404, envelope("not_found_error")))
        assertInstanceOf(RateLimitException::class.java, map(429, envelope("rate_limit_error")))
        assertInstanceOf(QuotaException::class.java, map(429, envelope("quota_error")))
        assertInstanceOf(BudgetException::class.java, map(402, envelope("budget_error")))
        assertInstanceOf(ProviderException::class.java, map(502, envelope("provider_error")))
        assertInstanceOf(IdempotencyException::class.java, map(409, envelope("idempotency_error")))
        assertInstanceOf(InternalException::class.java, map(500, envelope("internal_error")))
    }

    @Test
    fun `insufficient_quota code overrides a rate-limit envelope to quota`() {
        val error = map(429, envelope("rate_limit_error", code = "insufficient_quota"))
        assertInstanceOf(QuotaException::class.java, error)
    }

    @Test
    fun `content_filtered code maps to invalid request`() {
        val error = map(400, envelope("invalid_request_error", code = "content_filtered"))
        assertInstanceOf(InvalidRequestException::class.java, error)
    }

    @Test
    fun `status falls back when the body has no recognizable envelope`() {
        assertInstanceOf(InvalidRequestException::class.java, map(400, "not json"))
        assertInstanceOf(AuthenticationException::class.java, map(401, ""))
        assertInstanceOf(BudgetException::class.java, map(402, ""))
        assertInstanceOf(PermissionException::class.java, map(403, ""))
        assertInstanceOf(NotFoundException::class.java, map(404, ""))
        assertInstanceOf(IdempotencyException::class.java, map(409, ""))
        assertInstanceOf(RateLimitException::class.java, map(429, ""))
        assertInstanceOf(InvalidRequestException::class.java, map(418, "")) // other 4xx
        assertInstanceOf(InternalException::class.java, map(503, "")) // 5xx
    }

    @Test
    fun `envelope fields and headers populate the exception metadata`() {
        val json = """{"error":{"type":"invalid_request_error","code":"bad_param","message":"nope","param":"model","doc_url":"https://d","request_id":"req_envelope"}}"""
        val error = map(400, json, requestId = "req_header", retryAfter = 7)
        assertEquals(400, error.status)
        assertEquals("bad_param", error.code)
        assertEquals("nope", error.message)
        assertEquals("model", error.param)
        assertEquals("https://d", error.docUrl)
        assertEquals("req_envelope", error.requestId) // envelope request_id wins over header
        assertEquals(7L, error.retryAfter)
    }

    @Test
    fun `header request id is used when the envelope omits one`() {
        val error = map(500, envelope("internal_error"), requestId = "req_header")
        assertEquals("req_header", error.requestId)
    }

    @Test
    fun `stream error frames classify on type and code`() {
        assertInstanceOf(
            AuthenticationException::class.java,
            errorFromStreamError("authentication_error", "x", "m", "req"),
        )
        assertInstanceOf(
            ProviderException::class.java,
            errorFromStreamError("provider_error", "x", "m", "req"),
        )
        assertInstanceOf(
            QuotaException::class.java,
            errorFromStreamError("rate_limit_error", "insufficient_quota", "m", "req"),
        )
        // An unknown type collapses to invalid request.
        assertInstanceOf(
            InvalidRequestException::class.java,
            errorFromStreamError("future_error", "x", "m", "req"),
        )
    }

    @Test
    fun `quota envelope detection matches code or type`() {
        assertEquals(true, isQuotaEnvelope(envelope("rate_limit_error", "insufficient_quota").toByteArray()))
        assertEquals(true, isQuotaEnvelope(envelope("quota_error").toByteArray()))
        assertEquals(false, isQuotaEnvelope(envelope("rate_limit_error").toByteArray()))
        assertEquals(false, isQuotaEnvelope("garbage".toByteArray()))
    }
}
