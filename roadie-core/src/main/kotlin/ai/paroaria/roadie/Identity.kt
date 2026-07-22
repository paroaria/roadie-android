package ai.paroaria.roadie

import kotlinx.serialization.Serializable

/**
 * End-user identity forwarded with a chat or embeddings request (§21.2 `user`) so
 * the gateway can attribute usage and enforce per-end-user limits.
 */
@Serializable
public data class EndUser(
    val id: String,
    val plan: String? = null,
)
