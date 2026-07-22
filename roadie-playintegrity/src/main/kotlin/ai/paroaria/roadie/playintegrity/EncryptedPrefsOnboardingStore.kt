// EncryptedSharedPreferences / MasterKey are soft-deprecated by AndroidX but remain
// the plan-mandated on-device encrypted store; the deprecation is acknowledged here.
@file:Suppress("DEPRECATION")

package ai.paroaria.roadie.playintegrity

import ai.paroaria.roadie.RoadieConfigurationException
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * The real [OnboardingStore]: the last-attest timestamp in an
 * EncryptedSharedPreferences file, so the onboarding state (which drives
 * attest-vs-assert) is at-rest encrypted with an AndroidKeystore master key. The
 * short-lived client TOKEN is never persisted here — only the onboarding metadata.
 */
internal class EncryptedPrefsOnboardingStore(
    private val context: Context,
    private val fileName: String,
) : OnboardingStore {

    private val prefs: SharedPreferences by lazy(::openPrefs)

    override fun lastAttestAtMillis(): Long? {
        val value = prefs.getLong(KEY_LAST_ATTEST, ABSENT)
        return if (value >= 0) value else null
    }

    override fun recordAttest(atMillis: Long) {
        prefs.edit().putLong(KEY_LAST_ATTEST, atMillis).apply()
    }

    private fun openPrefs(): SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        throw RoadieConfigurationException("Encrypted preferences are unavailable on this device.", e)
    }

    private companion object {
        const val KEY_LAST_ATTEST = "last_attest_at_millis"
        const val ABSENT = -1L
    }
}
