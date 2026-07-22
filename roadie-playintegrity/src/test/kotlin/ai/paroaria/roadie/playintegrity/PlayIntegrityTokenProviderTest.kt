package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.ApiConnectionException
import ai.paroaria.roadie.RoadieConfig
import ai.paroaria.roadie.RoadieConfigurationException
import ai.paroaria.roadie.auth.ClientTokenCache
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.time.Duration.Companion.hours

class PlayIntegrityTokenProviderTest {
    // A fixed P-256 SPKI DER (same golden key as DeviceDerivationsTest).
    private val spkiDer: ByteArray = Base64.getDecoder().decode(
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE83oVnY4tjGEilTuRHwK+pmdICXzn" +
            "uISGKHscHTjbbK63+cAzn/FC4dD4qTX2LQNzf1dxmUWyZNtiSkf8XxYfpg==",
    )
    private val challenge = "challenge-xyz"

    private var clock = 1_000_000_000_000L

    private fun provider(
        keyManager: FakeDeviceKeyManager = FakeDeviceKeyManager(spkiDer),
        integrity: FakeIntegrityTokenFetcher = FakeIntegrityTokenFetcher(),
        endpoints: FakeDeviceEndpointClient = FakeDeviceEndpointClient(challenge),
        onboarding: FakeOnboardingStore = FakeOnboardingStore(),
        options: PlayIntegrityOptions = PlayIntegrityOptions(),
        publishableKey: String? = "rd_pk_test",
    ): PlayIntegrityTokenProvider = PlayIntegrityTokenProvider(
        config = RoadieConfig(baseUrl = "https://gateway.example", publishableKey = publishableKey),
        options = options,
        keyManager = keyManager,
        integrity = integrity,
        endpoints = endpoints,
        onboarding = onboarding,
        cache = ClientTokenCache(nowMillis = { clock }),
        nowMillis = { clock },
    )

    private suspend fun captureError(block: suspend () -> Unit): Throwable? =
        try {
            block()
            null
        } catch (e: Throwable) {
            e
        }

    @Test
    fun `first run attests, binds the derived nonce, and persists onboarding after success`() = runTest {
        val keyManager = FakeDeviceKeyManager(spkiDer)
        val integrity = FakeIntegrityTokenFetcher()
        val endpoints = FakeDeviceEndpointClient(challenge)
        val onboarding = FakeOnboardingStore()

        val token = provider(keyManager, integrity, endpoints, onboarding).authorizationToken()

        assertEquals("rd_ct_test", token)
        assertEquals(1, endpoints.attests.size)
        assertTrue(endpoints.asserts.isEmpty())

        // The Play Integrity nonce is bound to the challenge + key id exactly as the gateway recomputes.
        val expectedNonce = DeviceDerivations.nonce(challenge, DeviceDerivations.keyIdBytes(spkiDer))
        assertEquals(listOf(expectedNonce), integrity.nonces)

        val attest = endpoints.attests.single()
        assertEquals(DeviceDerivations.keyId(spkiDer), attest.keyId)
        assertEquals(DeviceDerivations.base64(spkiDer), attest.publicKey)
        assertEquals("integrity-token-abc", attest.integrityToken)
        assertEquals(DeviceDerivations.base64(byteArrayOf(10, 20, 30, 40)), attest.keyProof)
        assertEquals(challenge, attest.challenge)

        // The key proof signs the challenge's UTF-8 bytes.
        assertArrayEquals(challenge.toByteArray(Charsets.UTF_8), keyManager.signedMessages.single())

        // Onboarding persisted only after the successful mint.
        assertEquals(clock, onboarding.lastAttest)
    }

    @Test
    fun `a returning device within the refresh window asserts without Play Integrity`() = runTest {
        val integrity = FakeIntegrityTokenFetcher()
        val endpoints = FakeDeviceEndpointClient(challenge)
        val onboarding = FakeOnboardingStore().apply { lastAttest = clock - 1.hours.inWholeMilliseconds }

        provider(integrity = integrity, endpoints = endpoints, onboarding = onboarding).authorizationToken()

        assertEquals(1, endpoints.asserts.size)
        assertTrue(endpoints.attests.isEmpty())
        assertTrue(integrity.nonces.isEmpty()) // no Play Integrity call on the hot path

        val assert = endpoints.asserts.single()
        assertEquals(DeviceDerivations.keyId(spkiDer), assert.keyId)
        assertEquals(DeviceDerivations.base64(byteArrayOf(10, 20, 30, 40)), assert.assertion)
        assertEquals(challenge, assert.challenge)
    }

    @Test
    fun `an attest older than the refresh interval re-attests`() = runTest {
        val endpoints = FakeDeviceEndpointClient(challenge)
        val onboarding = FakeOnboardingStore().apply { lastAttest = clock - 13.hours.inWholeMilliseconds }

        provider(endpoints = endpoints, onboarding = onboarding).authorizationToken()

        assertEquals(1, endpoints.attests.size)
        assertTrue(endpoints.asserts.isEmpty())
    }

    @Test
    fun `a failed attest does not persist onboarding`() = runTest {
        val endpoints = FakeDeviceEndpointClient(challenge).apply {
            attestError = ApiConnectionException("boom")
        }
        val onboarding = FakeOnboardingStore()

        val error = captureError { provider(endpoints = endpoints, onboarding = onboarding).authorizationToken() }

        assertInstanceOf(ApiConnectionException::class.java, error)
        assertNull(onboarding.lastAttest) // never onboarded → next run still attests
        assertTrue(onboarding.recorded.isEmpty())
    }

    @Test
    fun `a fresh token is served from cache without re-minting`() = runTest {
        val endpoints = FakeDeviceEndpointClient(challenge)
        val provider = provider(endpoints = endpoints)

        val first = provider.authorizationToken()
        val second = provider.authorizationToken()

        assertEquals(first, second)
        assertEquals(1, endpoints.challengeCount) // only the first call minted
    }

    @Test
    fun `invalidateToken forces a re-mint on the next call`() = runTest {
        val endpoints = FakeDeviceEndpointClient(challenge)
        val provider = provider(endpoints = endpoints)

        provider.authorizationToken()
        provider.invalidateToken()
        provider.authorizationToken()

        assertEquals(2, endpoints.challengeCount)
    }

    @Test
    fun `a missing publishable key fails with a configuration error before any network call`() = runTest {
        val endpoints = FakeDeviceEndpointClient(challenge)

        val error = captureError { provider(endpoints = endpoints, publishableKey = null).authorizationToken() }

        assertInstanceOf(RoadieConfigurationException::class.java, error)
        assertEquals(0, endpoints.challengeCount)
    }

    @Test
    fun `refreshAttestation forces an attest even within the refresh window`() = runTest {
        val endpoints = FakeDeviceEndpointClient(challenge)
        val onboarding = FakeOnboardingStore().apply { lastAttest = clock } // just attested
        val provider = provider(endpoints = endpoints, onboarding = onboarding)

        provider.refreshAttestation()

        assertEquals(1, endpoints.attests.size) // forced attest despite a fresh onboarding time
        assertTrue(endpoints.asserts.isEmpty())

        // The forced mint is cached — a subsequent authorization serves it without a new mint.
        provider.authorizationToken()
        assertEquals(1, endpoints.challengeCount)
    }
}
