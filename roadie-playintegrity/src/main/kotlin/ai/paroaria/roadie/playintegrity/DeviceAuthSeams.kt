package ai.paroaria.roadie.playintegrity

/**
 * The injectable collaborators the device-auth flow depends on. Each hides a
 * platform capability (Android Keystore, Play Integrity, EncryptedSharedPreferences)
 * or the device-endpoint HTTP behind an interface, so [PlayIntegrityTokenProvider]'s
 * attest/assert/mint orchestration is unit-tested on the JVM with fakes and the real
 * Android implementations are exercised only by instrumented tests.
 */

/** Produces + uses the device's hardware-backed Android Keystore EC identity. */
public interface DeviceKeyManager {
    /**
     * Ensures the P-256 device keypair exists (StrongBox-backed when available, TEE
     * otherwise) and returns its public key as X.509 SubjectPublicKeyInfo (SPKI) DER.
     */
    public fun publicKeySpkiDer(): ByteArray

    /** Signs [message] with the device private key (`SHA256withECDSA`), returning the DER signature. */
    public fun sign(message: ByteArray): ByteArray
}

/** Fetches a Google Play Integrity classic verdict token bound to [nonce]. */
public interface IntegrityTokenFetcher {
    public suspend fun requestToken(nonce: String): String
}

/** Persists device onboarding state — the time of the last successful attest. */
public interface OnboardingStore {
    /** Epoch millis of the last successful attest, or `null` if the device has never onboarded. */
    public fun lastAttestAtMillis(): Long?

    /** Records a successful attest at [atMillis]; written only AFTER the mint succeeds. */
    public fun recordAttest(atMillis: Long)
}

/**
 * The gateway `POST /v1/device/android/{challenge,attest,assert}` surface. Each call
 * is a single attempt with NO retry — the challenge is single-use, so a blind retry
 * would reuse an already-consumed challenge.
 */
public interface DeviceEndpointClient {
    /** Issues a fresh single-use challenge (`{ challenge, expires_in }`). */
    public suspend fun challenge(): String

    /** Onboards the device: verdict + key proof, then mint. */
    public suspend fun attest(request: AttestRequest): MintedToken

    /** A returning device: a fresh Keystore signature over a new challenge, then mint. */
    public suspend fun assert(request: AssertRequest): MintedToken
}

/** `POST /v1/device/android/attest` body. */
public data class AttestRequest(
    val keyId: String,
    val publicKey: String,
    val integrityToken: String,
    val keyProof: String,
    val challenge: String,
)

/** `POST /v1/device/android/assert` body. */
public data class AssertRequest(
    val keyId: String,
    val assertion: String,
    val challenge: String,
)

/** A minted client token: `{ token, expires_at, end_user_id }` with `expires_at` resolved to epoch millis. */
public data class MintedToken(
    val token: String,
    val expiresAtEpochMs: Long,
    val endUserId: String,
)
