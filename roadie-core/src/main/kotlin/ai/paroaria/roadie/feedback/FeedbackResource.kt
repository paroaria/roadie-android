package ai.paroaria.roadie.feedback

import ai.paroaria.roadie.internal.AuthorizedSender
import ai.paroaria.roadie.internal.jsonBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A request-scoped thumbs rating (§21.2). */
public enum class FeedbackRating(public val wire: String) {
    UP("up"),
    DOWN("down"),
}

/**
 * The feedback surface (§21.2): [submit] posts a thumbs-up/down for a prior chat
 * or embeddings response, keyed by that response's gateway request id. Returns on
 * a successful acknowledgement; throws on failure.
 */
public class FeedbackResource internal constructor(private val sender: AuthorizedSender) {

    /**
     * Submits [rating] (with an optional [comment]) for the response identified by
     * [requestId] — the `requestId` of the chat/embeddings response being rated.
     *
     * @throws ai.paroaria.roadie.RoadieException on any HTTP failure.
     */
    public suspend fun submit(requestId: String, rating: FeedbackRating, comment: String? = null) {
        val request = FeedbackRequest(requestId = requestId, rating = rating.wire, comment = comment)
        sender.post(PATH, jsonBody(FeedbackRequest.serializer(), request), idempotent = true)
    }

    private companion object {
        const val PATH = "v1/feedback"
    }
}

/** `POST /v1/feedback` body: `{ request_id, rating, comment? }`. */
@Serializable
private data class FeedbackRequest(
    @SerialName("request_id") val requestId: String,
    val rating: String,
    val comment: String? = null,
)
