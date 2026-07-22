package ai.paroaria.roadie.chat

import ai.paroaria.roadie.Cost
import ai.paroaria.roadie.RoadieException
import ai.paroaria.roadie.Usage

/**
 * The typed events `chat.stream(...)` yields, one per parsed SSE frame. The wire
 * frames intentionally MIX casing (§16.1 / §21.2): `message_start`,
 * `content_delta`, and `tool_call_delta` carry the internal camelCase field names
 * (`providerRequestId`, `argumentsDelta`), while the terminal `message_end` uses
 * the snake_case §21.2 shapes (`finish_reason`, `usage`, `cost`). The [Error] case
 * surfaces a mid-stream `error` frame as a [RoadieException]; it is terminal —
 * nothing follows it, and it is YIELDED, not thrown.
 */
public sealed interface ChatStreamEvent {
    /** The stream opened. [providerRequestId] is present when the provider returned one. */
    public data class MessageStart(
        val model: String,
        val providerRequestId: String?,
    ) : ChatStreamEvent

    /** An incremental chunk of assistant text — concatenate these to build the reply. */
    public data class ContentDelta(val delta: String) : ChatStreamEvent

    /** An incremental chunk of a tool call's arguments. */
    public data class ToolCallDelta(val delta: ToolCallChunk) : ChatStreamEvent

    /**
     * A standalone usage frame. The current gateway folds usage into [MessageEnd]
     * and does not emit this; present for forward-compatibility.
     */
    public data class UsageEvent(val usage: Usage) : ChatStreamEvent

    /** The stream completed normally, carrying the final usage and estimated cost. */
    public data class MessageEnd(
        val finishReason: FinishReason?,
        val usage: Usage?,
        val cost: Cost?,
    ) : ChatStreamEvent

    /** A mid-stream failure (§16.3). Terminal — nothing follows it. */
    public data class Error(val error: RoadieException) : ChatStreamEvent
}

/**
 * An incremental tool-call chunk from a `tool_call_delta` frame. [id] and [name]
 * arrive on the first chunk of a given [index]; [argumentsDelta] accumulates the
 * JSON-encoded arguments across chunks.
 */
public data class ToolCallChunk(
    val index: Int,
    val id: String?,
    val name: String?,
    val argumentsDelta: String,
)
