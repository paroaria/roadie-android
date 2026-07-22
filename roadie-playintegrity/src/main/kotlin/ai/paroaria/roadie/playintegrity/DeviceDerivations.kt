package ai.paroaria.roadie.playintegrity

import okio.ByteString
import java.security.MessageDigest

/**
 * The device-identity derivations, kept pure (no Android, no framework classes) so
 * they are unit-tested against golden vectors on the JVM. Every value here MUST
 * match the gateway's recompute byte-for-byte — a drift is invisible client-side
 * and silently fails on the server as a `nonce_mismatch` / key-id mismatch.
 *
 * See `apps/gateway/src/routes/android-device-tokens.ts` and
 * `packages/auth/src/play-integrity.ts`:
 *  - `key_id`   = base64( sha256(SPKI DER of the public key) )    [server decodes it back to the 32 bytes]
 *  - `nonce`    = base64url_nopad( sha256( utf8(challenge) ‖ keyIdBytes ) )
 *  - the signed message (key proof / assertion) = the challenge string's UTF-8 bytes.
 */
internal object DeviceDerivations {
    /** The app-supplied `key_id`: standard base64 of `sha256(spkiDer)`. */
    fun keyId(spkiDer: ByteArray): String = ByteString.of(*sha256(spkiDer)).base64()

    /** The 32 canonical key-id bytes = `sha256(spkiDer)` — what the server decodes `key_id` back to. */
    fun keyIdBytes(spkiDer: ByteArray): ByteArray = sha256(spkiDer)

    /**
     * The Play Integrity classic-request nonce: base64url WITHOUT padding of
     * `sha256( utf8(challenge) ‖ keyIdBytes )`. The gateway recomputes exactly this
     * and rejects any mismatch (replay + key binding).
     */
    fun nonce(challenge: String, keyIdBytes: ByteArray): String {
        val message = challenge.toByteArray(Charsets.UTF_8) + keyIdBytes
        // Node's `base64url` is unpadded; okio pads, so strip the trailing '='.
        return ByteString.of(*sha256(message)).base64Url().trimEnd('=')
    }

    /** Standard base64 (with padding) of [bytes] — for the `public_key`, `key_proof`, and `assertion` fields. */
    fun base64(bytes: ByteArray): String = ByteString.of(*bytes).base64()

    private fun sha256(input: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(input)
}
