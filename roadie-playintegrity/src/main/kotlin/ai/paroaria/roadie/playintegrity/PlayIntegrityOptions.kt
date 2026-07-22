package ai.paroaria.roadie.playintegrity

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * Tuning for [PlayIntegrityTokenProvider], beyond the gateway location + publishable
 * key carried by `RoadieConfig`.
 */
public data class PlayIntegrityOptions(
    /**
     * The linked Google Cloud project number. Apps distributed OUTSIDE Google Play
     * (or via an SDK) must set it so Play Integrity can attribute the request;
     * Play-distributed apps may leave it `null`.
     */
    val cloudProjectNumber: Long? = null,
    /**
     * Re-attest (a fresh Play Integrity verdict) instead of the cheap Keystore
     * assert when the last successful attest is older than this. This keeps Play
     * Integrity off the hot path while guaranteeing the durable Device Recall
     * "free consumed" bit — which the gateway writes only at attest — is refreshed
     * within this window after a device exhausts its quota. Default 12 hours.
     */
    val attestRefreshInterval: Duration = 12.hours,
    /** Android Keystore alias for the durable device EC key. */
    val keyAlias: String = DEFAULT_KEY_ALIAS,
    /** EncryptedSharedPreferences file name holding the onboarding state. */
    val prefsFileName: String = DEFAULT_PREFS_FILE,
) {
    public companion object {
        public const val DEFAULT_KEY_ALIAS: String = "roadie_device_key"
        public const val DEFAULT_PREFS_FILE: String = "roadie_device_auth"
    }
}
