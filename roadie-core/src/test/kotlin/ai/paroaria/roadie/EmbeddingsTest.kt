package ai.paroaria.roadie

import ai.paroaria.roadie.embeddings.EmbeddingRequest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class EmbeddingsTest {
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
    fun `create sends a single string as a one-element input array`() = runTest {
        server.enqueue(
            jsonResponse(
                200,
                """
                {"id":"req_e","model":"openai/text-embedding-3-small","provider":"openai",
                 "data":[{"index":0,"embedding":[0.1,0.2]}],
                 "usage":{"input_tokens":4,"output_tokens":0,"total_tokens":4,"source":"provider"}}
                """.trimIndent(),
            ),
        )

        val response = roadie().embeddings.create(EmbeddingRequest(model = "embed", input = "hello"))

        assertEquals(listOf(listOf(0.1, 0.2)), response.vectors)
        assertEquals("req_e", response.requestId)

        val recorded = server.takeRequest()
        assertEquals("/v1/embeddings", recorded.url.encodedPath)
        val input = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject["input"]!!.jsonArray
        assertEquals(1, input.size)
        assertEquals("hello", input[0].jsonPrimitive.content)
    }

    @Test
    fun `vectors are returned in input order regardless of wire order`() = runTest {
        server.enqueue(
            jsonResponse(
                200,
                """
                {"id":"req_e","model":"m","provider":"openai",
                 "data":[{"index":1,"embedding":[0.3,0.4]},{"index":0,"embedding":[0.1,0.2]}],
                 "usage":{"input_tokens":8,"output_tokens":0,"total_tokens":8,"source":"provider"}}
                """.trimIndent(),
            ),
        )

        val response = roadie().embeddings.create(
            EmbeddingRequest(model = "embed", input = listOf("a", "b")),
        )

        assertEquals(listOf(listOf(0.1, 0.2), listOf(0.3, 0.4)), response.vectors)
    }
}
