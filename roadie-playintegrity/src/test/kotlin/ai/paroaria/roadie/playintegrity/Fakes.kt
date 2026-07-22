package ai.paroaria.roadie.playintegrity

/** A [DeviceKeyManager] returning a fixed public key and a fixed signature, recording what it signed. */
internal class FakeDeviceKeyManager(
    private val spkiDer: ByteArray,
    private val signature: ByteArray = byteArrayOf(10, 20, 30, 40),
) : DeviceKeyManager {
    val signedMessages: MutableList<ByteArray> = mutableListOf()

    override fun publicKeySpkiDer(): ByteArray = spkiDer

    override fun sign(message: ByteArray): ByteArray {
        signedMessages.add(message)
        return signature
    }
}

/** An [IntegrityTokenFetcher] recording the nonces it was asked for; optionally fails. */
internal class FakeIntegrityTokenFetcher(private val token: String = "integrity-token-abc") : IntegrityTokenFetcher {
    val nonces: MutableList<String> = mutableListOf()
    var error: Throwable? = null

    override suspend fun requestToken(nonce: String): String {
        nonces.add(nonce)
        error?.let { throw it }
        return token
    }
}

/** An [OnboardingStore] backed by a single in-memory timestamp. */
internal class FakeOnboardingStore : OnboardingStore {
    var lastAttest: Long? = null
    val recorded: MutableList<Long> = mutableListOf()

    override fun lastAttestAtMillis(): Long? = lastAttest

    override fun recordAttest(atMillis: Long) {
        lastAttest = atMillis
        recorded.add(atMillis)
    }
}

/** A [DeviceEndpointClient] recording every call; scriptable challenge, mint result, and attest failure. */
internal class FakeDeviceEndpointClient(
    private val challengeValue: String = "challenge-xyz",
) : DeviceEndpointClient {
    var challengeCount: Int = 0
    val attests: MutableList<AttestRequest> = mutableListOf()
    val asserts: MutableList<AssertRequest> = mutableListOf()
    var attestError: Throwable? = null
    // A far-future expiry so the ClientTokenCache always treats a minted token as fresh.
    var minted: MintedToken = MintedToken(
        token = "rd_ct_test",
        expiresAtEpochMs = Long.MAX_VALUE / 2,
        endUserId = "android:hash",
    )

    override suspend fun challenge(): String {
        challengeCount += 1
        return challengeValue
    }

    override suspend fun attest(request: AttestRequest): MintedToken {
        attests.add(request)
        attestError?.let { throw it }
        return minted
    }

    override suspend fun assert(request: AssertRequest): MintedToken {
        asserts.add(request)
        return minted
    }
}
