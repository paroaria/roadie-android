package ai.paroaria.roadie

import ai.paroaria.roadie.images.ImageBackground
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Base64

class ImagesTest {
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

    private fun imageResponse(bytes: ByteArray) =
        jsonResponse(200, """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(bytes)}"}]}""")

    @Test
    fun `generate posts JSON with the opaque default and decodes the image bytes`() = runTest {
        val expected = byteArrayOf(1, 2, 3, 4, 5)
        server.enqueue(imageResponse(expected))

        val bytes = roadie().images.generate(prompt = "a cat")

        assertTrue(expected.contentEquals(bytes))

        val recorded = server.takeRequest()
        assertEquals("/openai/v1/images/generations", recorded.url.encodedPath)
        assertTrue(recorded.headers["Content-Type"]?.startsWith("application/json") == true)
        val body = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertEquals("gpt-image-1", body["model"]?.jsonPrimitive?.content)
        assertEquals("a cat", body["prompt"]?.jsonPrimitive?.content)
        assertEquals("opaque", body["background"]?.jsonPrimitive?.content) // generate default
        assertEquals("auto", body["size"]?.jsonPrimitive?.content)
        assertEquals("high", body["quality"]?.jsonPrimitive?.content)
        assertEquals("1", body["n"]?.jsonPrimitive?.content)
    }

    @Test
    fun `edit posts multipart with the transparent default and the exact field order`() = runTest {
        val expected = byteArrayOf(9, 8, 7)
        server.enqueue(imageResponse(expected))

        val bytes = roadie().images.edit(image = byteArrayOf(1, 1, 1), prompt = "make it blue")

        assertTrue(expected.contentEquals(bytes))

        val recorded = server.takeRequest()
        assertEquals("/openai/v1/images/edits", recorded.url.encodedPath)
        assertTrue(recorded.headers["Content-Type"]?.startsWith("multipart/form-data") == true)

        val body = recorded.body!!.utf8()
        // Field order: model, prompt, n, size, background, quality, then the image file.
        val order = listOf(
            """name="model"""",
            """name="prompt"""",
            """name="n"""",
            """name="size"""",
            """name="background"""",
            """name="quality"""",
            """name="image"; filename="selection.png"""",
        ).map { body.indexOf(it) }
        assertTrue(order.all { it >= 0 }, "a field was missing from the multipart body")
        assertEquals(order.sorted(), order, "multipart fields were out of order")
        assertTrue(body.contains("transparent"), "edit should default background to transparent")
    }

    @Test
    fun `edit appends the mask file after the image when provided`() = runTest {
        server.enqueue(imageResponse(byteArrayOf(1)))

        roadie().images.edit(
            image = byteArrayOf(2),
            mask = byteArrayOf(3),
            prompt = "erase",
            background = ImageBackground.OPAQUE,
        )

        val body = server.takeRequest().body!!.utf8()
        val imageAt = body.indexOf("""name="image"; filename="selection.png"""")
        val maskAt = body.indexOf("""name="mask"; filename="mask.png"""")
        assertTrue(imageAt >= 0 && maskAt > imageAt, "mask must follow the image part")
    }
}
