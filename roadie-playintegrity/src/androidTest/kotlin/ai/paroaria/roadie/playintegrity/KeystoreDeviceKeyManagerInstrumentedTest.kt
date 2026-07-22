package ai.paroaria.roadie.playintegrity

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Instrumented (device-gated) test for the real [KeystoreDeviceKeyManager]. It requires
 * a connected Android device or emulator (Android Keystore is not available under a
 * plain JVM unit test) and is therefore NOT run in this environment — it is written for
 * on-device CI.
 *
 * It verifies the load-bearing crypto contract the gateway checks: the generated
 * Android Keystore P-256 key yields an X.509 SPKI DER public key, and a
 * `SHA256withECDSA` DER signature over the challenge's UTF-8 bytes verifies with that
 * public key. It also confirms `keyId = base64(sha256(spki))` is stable across calls
 * (the same durable device identity).
 */
@RunWith(AndroidJUnit4::class)
class KeystoreDeviceKeyManagerInstrumentedTest {
    @Test
    fun signatureOverChallengeVerifiesWithThePublicKey() {
        val alias = "roadie_device_key_test_${System.nanoTime()}"
        val manager = KeystoreDeviceKeyManager(alias)
        val challenge = "instrumented-challenge-0123456789abcdef"
        val message = challenge.toByteArray(Charsets.UTF_8)

        val spkiDer = manager.publicKeySpkiDer()
        val signature = manager.sign(message)

        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spkiDer))
        val verified = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(message)
            verify(signature)
        }
        assertTrue("the key proof must verify with the device public key", verified)

        // keyId is the durable device identity: stable across reads of the same alias.
        val keyId = DeviceDerivations.keyId(spkiDer)
        assertEquals(keyId, DeviceDerivations.keyId(manager.publicKeySpkiDer()))
        assertEquals(32, MessageDigest.getInstance("SHA-256").digest(spkiDer).size)
    }
}
