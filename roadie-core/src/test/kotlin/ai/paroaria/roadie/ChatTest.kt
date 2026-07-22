package ai.paroaria.roadie

import ai.paroaria.roadie.chat.ChatMessage
import ai.paroaria.roadie.chat.ChatRequest
import ai.paroaria.roadie.chat.ChatStreamEvent
import ai.paroaria.roadie.chat.FinishReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

class ChatTest {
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

    private fun roadie() = roadieFor(server, SequenceTokenProvider(listOf("rd_ct_abc")))

    @Test
    fun `create sends the native wire shape and decodes the response`() = runTest {
        server.enqueue(
            jsonResponse(
                200,
                """
                {
                  "id":"req_1","model":"openai/gpt-4o","provider":"openai",
                  "message":{"role":"assistant","content":[{"type":"text","text":"Hello there"}],"tool_calls":[]},
                  "finish_reason":"stop",
                  "usage":{"input_tokens":10,"output_tokens":3,"total_tokens":13,"source":"provider"},
                  "provider_request_id":"prov_1",
                  "cost":{"estimated_usd":0.0005},
                  "gateway":{"fallback_used":false,"retries":0,"latency_ms":12.5}
                }
                """.trimIndent(),
                "X-Request-Id" to "req_1",
            ),
        )

        val response = roadie().chat.create(
            ChatRequest(
                model = "smart",
                messages = listOf(ChatMessage.user("Hi")),
                temperature = 0.7,
                maxOutputTokens = 256,
            ),
        )

        assertEquals("Hello there", response.text)
        assertEquals(FinishReason.STOP, response.finishReason)
        assertEquals(13, response.usage.totalTokens)
        assertEquals(0.0005, response.cost?.estimatedUsd)
        assertEquals("prov_1", response.providerRequestId)
        assertEquals("req_1", response.requestId)
        assertEquals("openai", response.provider)
        assertEquals(12.5, response.gateway?.latencyMs)

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/chat", recorded.url.encodedPath)
        assertEquals("Bearer rd_ct_abc", recorded.headers["Authorization"])
        assertEquals("roadie-sdk-kotlin/0.1.0", recorded.headers["User-Agent"])
        assertTrue(recorded.headers["Idempotency-Key"]?.isNotEmpty() == true)
        assertTrue(recorded.headers["Content-Type"]?.startsWith("application/json") == true)

        val body = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertEquals("smart", body["model"]?.jsonPrimitive?.content)
        assertEquals("256", body["max_output_tokens"]?.jsonPrimitive?.content) // wire field, not max_tokens
        assertEquals("false", body["stream"]?.jsonPrimitive?.content)
        assertNull(body["max_tokens"])
    }

    @Test
    fun `stream yields typed events and terminates on DONE`() = runTest {
        server.enqueue(
            sseResponse(
                """
                : heartbeat
                data: {"type":"message_start","model":"openai/gpt-4o","providerRequestId":"prov_1"}

                data: {"type":"content_delta","index":0,"delta":"Hel"}

                data: {"type":"content_delta","index":0,"delta":"lo"}

                data: {"type":"message_end","finish_reason":"stop","usage":{"input_tokens":1,"output_tokens":2,"total_tokens":3,"source":"provider"},"cost":{"estimated_usd":0.001}}

                data: [DONE]

                """.trimIndent() + "\n",
            ),
        )

        val events = roadie().chat.stream(
            ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hi"))),
        ).toList()

        assertEquals(4, events.size)
        val start = assertInstanceOf(ChatStreamEvent.MessageStart::class.java, events[0])
        assertEquals("prov_1", start.providerRequestId)
        assertEquals("Hel", (events[1] as ChatStreamEvent.ContentDelta).delta)
        assertEquals("lo", (events[2] as ChatStreamEvent.ContentDelta).delta)
        val end = assertInstanceOf(ChatStreamEvent.MessageEnd::class.java, events[3])
        assertEquals(FinishReason.STOP, end.finishReason)
        assertEquals(0.001, end.cost?.estimatedUsd)

        val recorded = server.takeRequest()
        assertEquals("/v1/chat", recorded.url.encodedPath)
        assertEquals("text/event-stream", recorded.headers["Accept"])
        assertNull(recorded.headers["Idempotency-Key"]) // a stream carries no idempotency key
        val body = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertEquals("true", body["stream"]?.jsonPrimitive?.content)
    }

    @Test
    fun `a mid-stream error frame is yielded as a terminal event`() = runTest {
        server.enqueue(
            sseResponse(
                """
                data: {"type":"message_start","model":"m"}

                data: {"type":"error","error":{"type":"provider_error","code":"upstream","message":"boom","request_id":"req_9"}}

                data: {"type":"content_delta","delta":"unreachable"}

                """.trimIndent() + "\n",
            ),
        )

        val events = roadie().chat.stream(
            ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hi"))),
        ).toList()

        assertEquals(2, events.size) // message_start, then the terminal error (nothing after)
        val error = assertInstanceOf(ChatStreamEvent.Error::class.java, events[1])
        assertInstanceOf(ProviderException::class.java, error.error)
    }

    @Test
    fun `a mid-stream transport drop surfaces a connection error`() = runTest {
        // 200 headers commit the stream, then the connection is dropped mid-body
        // (chunked framing with no terminating chunk) — a raw IOException the pump
        // must remap to a typed ApiConnectionException.
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/event-stream")
                .chunkedBody("data: {\"type\":\"content_delta\",\"index\":0,\"delta\":\"partial\"}\n\n", 16)
                .onResponseBody(SocketEffect.CloseSocket())
                .build(),
        )

        var thrown: Throwable? = null
        try {
            roadie().chat.stream(
                ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hi"))),
            ).toList()
        } catch (e: Throwable) {
            thrown = e
        }
        assertInstanceOf(ApiConnectionException::class.java, thrown)
    }

    @Test
    @Timeout(15, unit = TimeUnit.SECONDS)
    fun `cancelling the collector during a stalled read surfaces cancellation`() {
        // Real time (runBlocking, not runTest) so the delay actually elapses.
        runBlocking {
            // Chunked framing (open-ended) held by a Stall: the client reads the
            // first event, then blocks reading the next chunk that never arrives.
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .chunkedBody("data: {\"type\":\"content_delta\",\"index\":0,\"delta\":\"hi\"}\n\n", 64)
                    .onResponseBody(SocketEffect.Stall)
                    .build(),
            )

            val connected = CompletableDeferred<Unit>()
            var caught: Throwable? = null
            val job = launch(Dispatchers.IO) {
                try {
                    roadie().chat.stream(
                        ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hi"))),
                    ).onStart { connected.complete(Unit) }.collect { }
                } catch (e: CancellationException) {
                    caught = e
                    throw e
                }
            }

            connected.await()
            delay(300) // let the pump connect and reach the blocking read on the stalled body
            job.cancelAndJoin()
            assertInstanceOf(CancellationException::class.java, caught)
        }
    }

    @Test
    fun `a stream line exceeding the 4 MiB cap fails with a decoding error`() = runTest {
        // One un-terminated `data:` line far larger than the 4 MiB frame cap.
        val huge = "data: " + "a".repeat(5 * 1024 * 1024)
        server.enqueue(sseResponse(huge))

        var thrown: Throwable? = null
        try {
            roadie().chat.stream(
                ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hi"))),
            ).toList()
        } catch (e: Throwable) {
            thrown = e
        }
        assertInstanceOf(ApiDecodingException::class.java, thrown)
    }
}
