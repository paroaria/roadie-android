package ai.paroaria.roadie.internal

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.InterruptedIOException
import java.time.Duration

class RetryInterceptorTest {
    private lateinit var server: MockWebServer
    private val delays = mutableListOf<Long>()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    /** A client whose only interceptor is the retry loop, with a captured sleeper and fixed jitter. */
    private fun client(maxRetries: Int = 2): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(RetryInterceptor(maxRetries, random = { 1.0 }, sleeper = { delays.add(it) }))
            .build()

    private fun get(path: String = "/x", idempotencyKey: String? = null): Request {
        val builder = Request.Builder().url(server.url(path))
        if (idempotencyKey != null) builder.header("Idempotency-Key", idempotencyKey)
        return builder.build()
    }

    private fun errorBody(type: String, code: String): String =
        """{"error":{"type":"$type","code":"$code","message":"x"}}"""

    @Test
    fun `a 5xx is retried then succeeds`() {
        server.enqueue(MockResponse.Builder().code(500).build())
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())

        client().newCall(get()).execute().use { response ->
            assertEquals(200, response.code)
        }
        assertEquals(2, server.requestCount)
        assertEquals(1, delays.size)
    }

    @Test
    fun `Retry-After is honored over computed backoff`() {
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "2").build())
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())

        client().newCall(get()).execute().use { response ->
            assertEquals(200, response.code)
        }
        assertEquals(2, server.requestCount)
        assertEquals(listOf(2_000L), delays)
    }

    @Test
    fun `the Idempotency-Key is reused across retries`() {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())

        client().newCall(get(idempotencyKey = "key-123")).execute().use { it.code }

        assertEquals(2, server.requestCount)
        assertEquals("key-123", server.takeRequest().headers["Idempotency-Key"])
        assertEquals("key-123", server.takeRequest().headers["Idempotency-Key"])
    }

    @Test
    fun `retries stop after maxRetries and the last response is returned`() {
        repeat(3) { server.enqueue(MockResponse.Builder().code(500).build()) }

        client(maxRetries = 2).newCall(get()).execute().use { response ->
            assertEquals(500, response.code)
        }
        assertEquals(3, server.requestCount) // initial + 2 retries
        assertEquals(2, delays.size)
    }

    @Test
    fun `a network drop is retried`() {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())

        client().newCall(get()).execute().use { response ->
            assertEquals(200, response.code)
        }
        assertTrue(server.requestCount >= 2)
        assertEquals(1, delays.size)
    }

    @Test
    fun `a timeout is not retried`() {
        // The server accepts the request but never responds; the client's short read
        // timeout fires, producing an InterruptedIOException the loop must not retry.
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val timeoutClient = OkHttpClient.Builder()
            .addInterceptor(RetryInterceptor(maxRetries = 2, random = { 1.0 }, sleeper = { delays.add(it) }))
            .readTimeout(Duration.ofMillis(250))
            .build()

        assertThrows(InterruptedIOException::class.java) {
            timeoutClient.newCall(get()).execute().use { it.code }
        }
        assertEquals(1, server.requestCount)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun `a 401 is not retried`() {
        server.enqueue(MockResponse.Builder().code(401).build())

        client().newCall(get()).execute().use { response ->
            assertEquals(401, response.code)
        }
        assertEquals(1, server.requestCount)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun `a quota 429 is not retried`() {
        server.enqueue(
            MockResponse.Builder()
                .code(429)
                .body(errorBody("rate_limit_error", "insufficient_quota"))
                .build(),
        )

        client().newCall(get()).execute().use { response ->
            assertEquals(429, response.code)
        }
        assertEquals(1, server.requestCount)
        assertTrue(delays.isEmpty())
    }
}
