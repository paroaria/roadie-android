package ai.paroaria.roadie.embeddings

import ai.paroaria.roadie.Cost
import ai.paroaria.roadie.EndUser
import ai.paroaria.roadie.GatewayInfo
import ai.paroaria.roadie.Usage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A `POST /v1/embeddings` request body (§21.2). `input` is always sent as an
 * array; the single-string convenience constructor wraps one input.
 */
@Serializable
public data class EmbeddingRequest(
    /** Alias or explicit `"provider/model"` id. */
    val model: String,
    val input: List<String>,
    /** Optional output dimensionality, for models that support truncation. */
    val dimensions: Int? = null,
    val user: EndUser? = null,
) {
    /** Convenience for embedding a single string. */
    public constructor(
        model: String,
        input: String,
        dimensions: Int? = null,
        user: EndUser? = null,
    ) : this(model, listOf(input), dimensions, user)
}

/**
 * One embedding vector paired with the index of the input it corresponds to
 * (§21.2). Providers may return vectors out of order; [index] restores it.
 */
@Serializable
public data class Embedding(
    val index: Int,
    val embedding: List<Double>,
)

/**
 * The embeddings response (§21.2). [requestId] is the gateway request id (`id` on
 * the wire).
 */
@Serializable
public data class EmbeddingResponse(
    @SerialName("id") val requestId: String,
    val model: String,
    val provider: String,
    val data: List<Embedding>,
    val usage: Usage,
    @SerialName("provider_request_id") val providerRequestId: String? = null,
    val cost: Cost? = null,
    val gateway: GatewayInfo? = null,
) {
    /** The embedding vectors in input order (sorted by [Embedding.index]) — one per input. */
    val vectors: List<List<Double>> get() = data.sortedBy { it.index }.map { it.embedding }
}
