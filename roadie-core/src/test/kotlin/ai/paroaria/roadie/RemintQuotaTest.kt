package ai.paroaria.roadie

import ai.paroaria.roadie.auth.StaticTokenProvider
import ai.paroaria.roadie.chat.ChatMessage
import ai.paroaria.roadie.chat.ChatRequest
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class RemintQuotaTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    private val chatOk = """
        {"id":"req_ok","model":"openai/gpt-4o","provider":"openai",
         "message":{"role":"assistant","content":[{"type":"text","text":"ok"}],"tool_calls":[]},
         "finish_reason":"stop",
         "usage":{"input_tokens":1,"output_tokens":1,"total_tokens":2,"source":"provider"}}
    """.trimIndent()

    private val request = ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hi")))

    private fun unauthorized() = MockResponse.Builder().code(401).build()

    private suspend fun captureError(block: suspend () -> Unit): Throwable? =
        try {
            block()
            null
        } catch (e: Throwable) {
            e
        }

    @Test
    fun `a 401 remints exactly once with a fresh token and retries`() = runTest {
        val provider = SequenceTokenProvider(listOf("tok1", "tok2"))
        server.enqueue(unauthorized())
        server.enqueue(jsonResponse(200, chatOk))

        val response = roadieFor(server, provider).chat.create(request)

        assertEquals("ok", response.text)
        assertEquals(1, provider.invalidateCount)
        assertEquals(listOf("tok1", "tok2"), provider.issued)
        assertEquals(2, server.requestCount)
        assertEquals("Bearer tok1", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer tok2", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `the same Idempotency-Key is reused across the 401 remint`() = runTest {
        val provider = SequenceTokenProvider(listOf("tok1", "tok2"))
        server.enqueue(unauthorized())
        server.enqueue(jsonResponse(200, chatOk))

        roadieFor(server, provider).chat.create(request)

        val first = server.takeRequest().headers["Idempotency-Key"]
        val second = server.takeRequest().headers["Idempotency-Key"]
        assertTrue(first?.isNotEmpty() == true)
        assertEquals(first, second)
    }

    @Test
    fun `a second 401 surfaces authentication and does not loop`() = runTest {
        val provider = SequenceTokenProvider(listOf("tok1", "tok2"))
        server.enqueue(unauthorized())
        server.enqueue(unauthorized())

        val error = captureError { roadieFor(server, provider).chat.create(request) }

        assertInstanceOf(AuthenticationException::class.java, error)
        assertEquals(2, server.requestCount) // initial + one remint, no loop
        assertEquals(1, provider.invalidateCount)
    }

    @Test
    fun `a static provider returning the same token cannot loop on 401`() = runTest {
        val provider = StaticTokenProvider("rd_sk_static")
        server.enqueue(unauthorized())
        server.enqueue(unauthorized())

        val error = captureError { roadieFor(server, provider).chat.create(request) }

        assertInstanceOf(AuthenticationException::class.java, error)
        assertEquals(2, server.requestCount)
        assertEquals("Bearer rd_sk_static", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer rd_sk_static", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `insufficient_quota invalidates the token, rethrows, and does not retry`() = runTest {
        val provider = SequenceTokenProvider(listOf("tok1", "tok2"))
        server.enqueue(
            jsonResponse(
                429,
                """{"error":{"type":"rate_limit_error","code":"insufficient_quota","message":"no quota"}}""",
            ),
        )

        val error = captureError { roadieFor(server, provider).chat.create(request) }

        assertInstanceOf(QuotaException::class.java, error)
        assertEquals(1, provider.invalidateCount) // dropped so the NEXT call re-mints
        assertEquals(1, server.requestCount) // never retried
    }
}
