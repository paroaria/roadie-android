package ai.paroaria.roadie

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Token accounting for a request (§21.2 `usage`). `totalTokens` equals
 * `inputTokens + outputTokens`; `cachedInputTokens` / `imageInputTokens` are
 * always a subset of `inputTokens`. `source` is `"provider"` when the numbers are
 * the provider's own and `"estimated"` when the gateway estimated them.
 */
@Serializable
public data class Usage(
    @SerialName("input_tokens") val inputTokens: Int,
    @SerialName("output_tokens") val outputTokens: Int,
    @SerialName("total_tokens") val totalTokens: Int,
    @SerialName("cached_input_tokens") val cachedInputTokens: Int? = null,
    @SerialName("reasoning_tokens") val reasoningTokens: Int? = null,
    @SerialName("image_input_tokens") val imageInputTokens: Int? = null,
    val source: String,
)

/** The gateway's estimated provider cost for a request (§21.2 `cost`). */
@Serializable
public data class Cost(
    @SerialName("estimated_usd") val estimatedUsd: Double,
)

/**
 * Routing metadata the gateway attaches to a response (§21.2 `gateway`): whether
 * a fallback target served the request, how many retries it took, and the total
 * gateway-observed latency.
 */
@Serializable
public data class GatewayInfo(
    @SerialName("fallback_used") val fallbackUsed: Boolean,
    val retries: Int,
    @SerialName("latency_ms") val latencyMs: Double,
)
