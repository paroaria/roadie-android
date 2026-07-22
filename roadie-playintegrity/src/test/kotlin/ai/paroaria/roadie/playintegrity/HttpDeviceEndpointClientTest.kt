package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.AuthenticationException
import ai.paroaria.roadie.InvalidRequestException
import ai.paroaria.roadie.PermissionException
import ai.paroaria.roadie.RoadieConfig
import ai.paroaria.roadie.RoadieConfigurationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

class HttpDeviceEndpointClientTest {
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

    private fun client(publishableKey: String? = "rd_pk_test") =
        HttpDeviceEndpointClient(RoadieConfig(baseUrl = server.url("/"), publishableKey = publishableKey))

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private suspend fun captureError(block: suspend () -> Unit): Throwable? =
        try {
            block()
            null
        } catch (e: Throwable) {
            e
        }

    @Test
    fun `challenge issues a publishable-key-authorized POST`() = runTest {
        server.enqueue(json(201, """{"challenge":"chal-1","expires_in":300}"""))

        val challenge = client().challenge()

        assertEquals("chal-1", challenge)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/device/android/challenge", recorded.url.encodedPath)
        assertEquals("Bearer rd_pk_test", recorded.headers["Authorization"])
        assertEquals("roadie-sdk-kotlin/0.1.0", recorded.headers["User-Agent"])
    }

    @Test
    fun `attest posts the snake_case body and decodes the minted token`() = runTest {
        server.enqueue(
            json(
                201,
                """{"token":"rd_ct_x","expires_at":"2026-07-21T12:00:00.000Z","end_user_id":"android:hash"}""",
            ),
        )

        val minted = client().attest(
            AttestRequest(
                keyId = "KID",
                publicKey = "PUB",
                integrityToken = "ITOK",
                keyProof = "PROOF",
                challenge = "CHAL",
            ),
        )

        assertEquals("rd_ct_x", minted.token)
        assertEquals(Instant.parse("2026-07-21T12:00:00.000Z").toEpochMilli(), minted.expiresAtEpochMs)
        assertEquals("android:hash", minted.endUserId)

        val recorded = server.takeRequest()
        assertEquals("/v1/device/android/attest", recorded.url.encodedPath)
        val body = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertEquals("KID", body["key_id"]?.jsonPrimitive?.content)
        assertEquals("PUB", body["public_key"]?.jsonPrimitive?.content)
        assertEquals("ITOK", body["integrity_token"]?.jsonPrimitive?.content)
        assertEquals("PROOF", body["key_proof"]?.jsonPrimitive?.content)
        assertEquals("CHAL", body["challenge"]?.jsonPrimitive?.content)
    }

    @Test
    fun `assert posts the key_id, assertion, and challenge`() = runTest {
        server.enqueue(
            json(
                201,
                """{"token":"rd_ct_y","expires_at":"2026-07-21T12:00:00Z","end_user_id":"android:hash"}""",
            ),
        )

        val minted = client().assert(AssertRequest(keyId = "KID", assertion = "SIG", challenge = "CHAL"))

        assertEquals("rd_ct_y", minted.token)
        val recorded = server.takeRequest()
        assertEquals("/v1/device/android/assert", recorded.url.encodedPath)
        val body = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertEquals("KID", body["key_id"]?.jsonPrimitive?.content)
        assertEquals("SIG", body["assertion"]?.jsonPrimitive?.content)
        assertEquals("CHAL", body["challenge"]?.jsonPrimitive?.content)
    }

    @Test
    fun `an opaque device-auth rejection maps to AuthenticationException`() = runTest {
        server.enqueue(
            json(
                401,
                """{"error":{"type":"authentication_error","code":"invalid_device_attestation","message":"The provided device attestation is invalid."}}""",
            ),
        )

        val error = captureError { client().challenge() }
        assertInstanceOf(AuthenticationException::class.java, error)
    }

    @Test
    fun `a non-publishable credential maps to PermissionException`() = runTest {
        server.enqueue(
            json(403, """{"error":{"type":"permission_error","code":"publishable_key_required","message":"x"}}"""),
        )
        assertInstanceOf(PermissionException::class.java, captureError { client().challenge() })
    }

    @Test
    fun `a disabled project maps to InvalidRequestException`() = runTest {
        server.enqueue(
            json(400, """{"error":{"type":"invalid_request_error","code":"play_integrity_not_configured","message":"x"}}"""),
        )
        assertInstanceOf(InvalidRequestException::class.java, captureError { client().challenge() })
    }

    @Test
    fun `a present-but-non-primitive field maps to a decoding error`() = runTest {
        // `challenge` is an object, not a string — must surface as ApiDecodingException,
        // not a raw IllegalArgumentException.
        server.enqueue(json(201, """{"challenge":{"nested":true},"expires_in":300}"""))
        assertInstanceOf(ApiDecodingException::class.java, captureError { client().challenge() })
    }

    @Test
    fun `a missing publishable key fails before any request`() = runTest {
        val error = captureError { client(publishableKey = null).challenge() }
        assertInstanceOf(RoadieConfigurationException::class.java, error)
        assertEquals(0, server.requestCount)
    }
}
