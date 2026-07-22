package ai.paroaria.roadie

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Immutable configuration for a [Roadie] client: where the gateway lives, which
 * image model to request, the request/resource timeouts image generation needs
 * (tens of seconds is normal), and the transient-retry ceiling.
 */
public data class RoadieConfig(
    /**
     * Gateway origin, e.g. `https://gateway.roadie.paroaria.ai`. The native surface
     * is mounted under `/v1` and the OpenAI-compatible surface under `/openai/v1`.
     */
    val baseUrl: HttpUrl,
    /**
     * Publishable key (`rd_pk_…`). Unused on the static-token path; the device
     * token provider (roadie-playintegrity) needs it to mint client tokens.
     */
    val publishableKey: String? = null,
    /**
     * Catalog model id sent as the JSON/multipart `model` field on image calls, so
     * a successor model can be adopted without an SDK change.
     */
    val imageModel: String = "gpt-image-1",
    /** Per-request timeout. Mirrors the app's direct-OpenAI client (180s). */
    val requestTimeout: Duration = 180.seconds,
    /** Whole-call (connect + read + write) ceiling. Mirrors the app's client (300s). */
    val resourceTimeout: Duration = 300.seconds,
    /** Max transient (429/408/5xx/network) retries, honoring `Retry-After`. */
    val maxRetries: Int = 2,
) {
    /** Convenience: build a config from a string base URL. */
    public constructor(
        baseUrl: String,
        publishableKey: String? = null,
        imageModel: String = "gpt-image-1",
        requestTimeout: Duration = 180.seconds,
        resourceTimeout: Duration = 300.seconds,
        maxRetries: Int = 2,
    ) : this(baseUrl.toHttpUrl(), publishableKey, imageModel, requestTimeout, resourceTimeout, maxRetries)
}
