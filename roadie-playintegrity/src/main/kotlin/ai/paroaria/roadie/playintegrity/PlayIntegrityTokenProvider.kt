package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.RoadieConfig
import ai.paroaria.roadie.RoadieConfigurationException
import ai.paroaria.roadie.auth.ClientTokenCache
import ai.paroaria.roadie.auth.TokenProvider
import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A [TokenProvider] that mints short-lived Roadie client tokens by proving the app
 * is a genuine build on a real device — a Google Play Integrity classic verdict plus
 * a hardware-backed Android Keystore EC key — and exchanging that proof at the
 * gateway's `/v1/device/android/{challenge,attest,assert}` routes. No end-user
 * account, no secret key; the
 * device becomes the end user.
 *
 * The client token lives only in an in-memory [ClientTokenCache] and is re-minted
 * shortly before expiry (or after a 401 via [invalidateToken]); only the durable
 * device key (Android Keystore) and the onboarding time (EncryptedSharedPreferences)
 * persist.
 *
 * Attest vs. assert: the first run — and any run whose last attest is older than
 * [PlayIntegrityOptions.attestRefreshInterval] — performs a full **attest** (a fresh
 * Play Integrity verdict), so the gateway can (re)write the durable Device Recall
 * "free consumed" bit within the refresh window after quota exhaustion. Every other
 * mint uses the cheap Keystore **assert**, keeping Play Integrity off the hot path.
 * [refreshAttestation] forces an immediate attest (e.g. from a paywall).
 *
 * The production constructor builds the real Android collaborators; the internal
 * constructor injects fakes for JVM unit tests.
 */
public class PlayIntegrityTokenProvider internal constructor(
    private val config: RoadieConfig,
    private val options: PlayIntegrityOptions,
    private val keyManager: DeviceKeyManager,
    private val integrity: IntegrityTokenFetcher,
    private val endpoints: DeviceEndpointClient,
    private val onboarding: OnboardingStore,
    private val cache: ClientTokenCache,
    private val nowMillis: () -> Long,
) : TokenProvider {

    /**
     * Production initializer: real Android Keystore + Play Integrity +
     * EncryptedSharedPreferences, and an OkHttp device-endpoint client.
     */
    public constructor(
        context: Context,
        config: RoadieConfig,
        options: PlayIntegrityOptions = PlayIntegrityOptions(),
    ) : this(
        config = config,
        options = options,
        keyManager = KeystoreDeviceKeyManager(options.keyAlias),
        integrity = PlayIntegrityTokenFetcher(context.applicationContext, options.cloudProjectNumber),
        endpoints = HttpDeviceEndpointClient(config),
        onboarding = EncryptedPrefsOnboardingStore(context.applicationContext, options.prefsFileName),
        cache = ClientTokenCache(),
        nowMillis = System::currentTimeMillis,
    )

    // Single-flight: concurrent callers that miss the cache mint once, not N times.
    private val mintMutex = Mutex()

    override suspend fun authorizationToken(): String {
        cache.token()?.let { return it }
        return mintMutex.withLock {
            cache.token() ?: mint(forceAttest = false)
        }
    }

    override suspend fun invalidateToken() {
        cache.clear()
    }

    /**
     * Forces an immediate re-attest (a fresh Play Integrity verdict) and caches the
     * resulting token. Call this when the app knows the device just became relevant
     * to the free-tier guard (e.g. showing a paywall), so the gateway writes the
     * Device Recall bit now rather than at the next refresh window.
     */
    public suspend fun refreshAttestation() {
        mintMutex.withLock { mint(forceAttest = true) }
    }

    private suspend fun mint(forceAttest: Boolean): String {
        requirePublishableKey()
        val spkiDer = keyManager.publicKeySpkiDer()
        val keyId = DeviceDerivations.keyId(spkiDer)
        val challenge = endpoints.challenge()
        val minted = if (forceAttest || shouldAttest()) {
            attestMint(spkiDer, keyId, challenge)
        } else {
            assertMint(keyId, challenge)
        }
        cache.store(minted.token, minted.expiresAtEpochMs)
        return minted.token
    }

    /** Attest on the first run (never onboarded) or when the last attest is stale. */
    private fun shouldAttest(): Boolean {
        val last = onboarding.lastAttestAtMillis() ?: return true
        return nowMillis() - last > options.attestRefreshInterval.inWholeMilliseconds
    }

    private suspend fun attestMint(spkiDer: ByteArray, keyId: String, challenge: String): MintedToken {
        val nonce = DeviceDerivations.nonce(challenge, DeviceDerivations.keyIdBytes(spkiDer))
        val integrityToken = integrity.requestToken(nonce)
        val keyProof = keyManager.sign(challengeBytes(challenge))
        val minted = endpoints.attest(
            AttestRequest(
                keyId = keyId,
                publicKey = DeviceDerivations.base64(spkiDer),
                integrityToken = integrityToken,
                keyProof = DeviceDerivations.base64(keyProof),
                challenge = challenge,
            ),
        )
        // Persist onboarding ONLY after a successful attest+mint, so a failed attest
        // never leaves the device believing it can assert.
        onboarding.recordAttest(nowMillis())
        return minted
    }

    private suspend fun assertMint(keyId: String, challenge: String): MintedToken {
        val assertion = keyManager.sign(challengeBytes(challenge))
        return endpoints.assert(
            AssertRequest(
                keyId = keyId,
                assertion = DeviceDerivations.base64(assertion),
                challenge = challenge,
            ),
        )
    }

    private fun requirePublishableKey() {
        val key = config.publishableKey?.trim()
        if (key.isNullOrEmpty()) {
            throw RoadieConfigurationException(
                "A Roadie publishable key (rd_pk_…) is required for Play Integrity device auth.",
            )
        }
    }

    private fun challengeBytes(challenge: String): ByteArray = challenge.toByteArray(Charsets.UTF_8)
}
