package ai.paroaria.roadie.playintegrity

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * Golden-vector tests for the device-identity derivations. The expected values were
 * computed with Node using the SAME crypto the gateway uses
 * (`apps/gateway/src/routes/android-device-tokens.ts`,
 * `packages/auth/src/play-integrity.ts`): a byte drift here silently fails on the
 * server as a `nonce_mismatch` / key-id mismatch, so these are pinned.
 */
class DeviceDerivationsTest {
    // A fixed P-256 public key (SPKI DER) generated with Node.
    private val spkiDer: ByteArray = Base64.getDecoder().decode(
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE83oVnY4tjGEilTuRHwK+pmdICXzn" +
            "uISGKHscHTjbbK63+cAzn/FC4dD4qTX2LQNzf1dxmUWyZNtiSkf8XxYfpg==",
    )
    private val challenge = "Zm9vYmFyLWNoYWxsZW5nZS0wMTIzNDU2Nzg5YWJj"
    private val expectedKeyId = "8vVERRbHpWEBGCPRNU/ySVgH7aHW2uPUIBAzQOvdC+8="
    private val expectedNonce = "SVaAL3dkkNjLbmsRz1MeD-_U0gB-vo9LKlbko9PfwRw"

    @Test
    fun `keyId is standard base64 of sha256(spki)`() {
        assertEquals(expectedKeyId, DeviceDerivations.keyId(spkiDer))
    }

    @Test
    fun `keyIdBytes are the 32 bytes the server decodes keyId back to`() {
        val bytes = DeviceDerivations.keyIdBytes(spkiDer)
        assertEquals(32, bytes.size)
        assertArrayEquals(Base64.getDecoder().decode(expectedKeyId), bytes)
    }

    @Test
    fun `nonce matches base64url-nopad of sha256(utf8(challenge) + keyIdBytes)`() {
        val nonce = DeviceDerivations.nonce(challenge, DeviceDerivations.keyIdBytes(spkiDer))
        assertEquals(expectedNonce, nonce)
    }

    @Test
    fun `nonce is url-safe and unpadded (Node base64url parity)`() {
        val nonce = DeviceDerivations.nonce(challenge, DeviceDerivations.keyIdBytes(spkiDer))
        assertFalse(nonce.contains("="), "nonce must not be padded")
        assertFalse(nonce.contains("+"), "nonce must be url-safe")
        assertFalse(nonce.contains("/"), "nonce must be url-safe")
    }

    @Test
    fun `base64 encodes the public-key and signature fields as standard padded base64`() {
        assertEquals(Base64.getEncoder().encodeToString(spkiDer), DeviceDerivations.base64(spkiDer))
    }

    @Test
    fun `a SHA256withECDSA signature over utf8(challenge) verifies with the public key`() {
        // The gateway verifies the key proof / assertion as SHA256withECDSA over the
        // challenge's UTF-8 bytes with a DER signature; confirm that exact contract.
        val keyPair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val message = challenge.toByteArray(Charsets.UTF_8)

        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(message)
            sign()
        }
        val verified = Signature.getInstance("SHA256withECDSA").run {
            initVerify(keyPair.public)
            update(message)
            verify(signature)
        }
        assertTrue(verified)
    }
}
