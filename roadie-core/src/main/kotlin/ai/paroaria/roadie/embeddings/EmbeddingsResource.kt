package ai.paroaria.roadie.embeddings

import ai.paroaria.roadie.internal.AuthorizedSender
import ai.paroaria.roadie.internal.decodeJson
import ai.paroaria.roadie.internal.jsonBody

/**
 * The embeddings surface (§21.2): [create] issues a non-streaming
 * `POST /v1/embeddings` (auto `Idempotency-Key`, retried on transient failures)
 * and returns one vector per input, in order.
 */
public class EmbeddingsResource internal constructor(private val sender: AuthorizedSender) {

    /**
     * Embeds `request.input`; `response.vectors` gives the vectors in input order.
     *
     * @throws ai.paroaria.roadie.RoadieException on any HTTP/decoding failure.
     */
    public suspend fun create(request: EmbeddingRequest): EmbeddingResponse {
        val body = jsonBody(EmbeddingRequest.serializer(), request)
        val bytes = sender.post(PATH, body, idempotent = true)
        return decodeJson(EmbeddingResponse.serializer(), bytes)
    }

    private companion object {
        const val PATH = "v1/embeddings"
    }
}
