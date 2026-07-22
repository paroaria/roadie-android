package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.RoadieConfigurationException
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * The real [DeviceKeyManager]: a durable P-256 keypair in the Android Keystore
 * (alias [alias]), StrongBox-backed when the hardware supports it with a TEE
 * fallback, used only for `SHA256withECDSA` signing. Private key material never
 * leaves the secure element. Any Keystore failure surfaces as a
 * [RoadieConfigurationException] so it fails visibly rather than silently.
 */
internal class KeystoreDeviceKeyManager(private val alias: String) : DeviceKeyManager {

    override fun publicKeySpkiDer(): ByteArray = guarded("The Android Keystore is unavailable on this device.") {
        ensureKey()
        val certificate = androidKeyStore().getCertificate(alias)
            ?: throw RoadieConfigurationException("The Roadie device key is missing from the Android Keystore.")
        // For an EC public key, `encoded` is X.509 SubjectPublicKeyInfo (SPKI) DER.
        certificate.publicKey.encoded
    }

    override fun sign(message: ByteArray): ByteArray = guarded("The Android Keystore could not sign the challenge.") {
        ensureKey()
        val privateKey = androidKeyStore().getKey(alias, null) as PrivateKey
        Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initSign(privateKey)
            update(message)
            sign()
        }
    }

    /** Ensures the device keypair exists, generating it (StrongBox first, TEE fallback) on first use. */
    private fun ensureKey() {
        if (androidKeyStore().containsAlias(alias)) return
        try {
            generateKey(strongBox = true)
        } catch (strongBoxFailure: Exception) {
            // StrongBox unavailable (or it rejected the spec) → TEE-backed fallback.
            runCatching { androidKeyStore().deleteEntry(alias) }
            generateKey(strongBox = false)
        }
    }

    private fun generateKey(strongBox: Boolean) {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(EC_CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE).apply {
            initialize(builder.build())
            generateKeyPair()
        }
    }

    private fun androidKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private inline fun <T> guarded(message: String, block: () -> T): T =
        try {
            block()
        } catch (e: RoadieConfigurationException) {
            throw e
        } catch (e: Exception) {
            throw RoadieConfigurationException(message, e)
        }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
        const val EC_CURVE = "secp256r1" // P-256 / prime256v1
    }
}
