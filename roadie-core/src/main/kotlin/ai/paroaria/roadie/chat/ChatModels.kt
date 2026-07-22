package ai.paroaria.roadie.chat

import ai.paroaria.roadie.Cost
import ai.paroaria.roadie.EndUser
import ai.paroaria.roadie.GatewayInfo
import ai.paroaria.roadie.Usage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A chat message role. `tool` messages carry a tool result and its [toolCallId];
 * the others carry plain text `content`.
 */
@Serializable
public enum class ChatRole {
    @SerialName("system") SYSTEM,
    @SerialName("user") USER,
    @SerialName("assistant") ASSISTANT,
    @SerialName("tool") TOOL,
}

/**
 * One message in a chat request. Content is plain text (the common mobile case);
 * a `tool` message additionally carries the [toolCallId] it answers (encoded as
 * `tool_call_id`).
 */
@Serializable
public data class ChatMessage(
    val role: ChatRole,
    val content: String,
    @SerialName("tool_call_id") val toolCallId: String? = null,
) {
    public companion object {
        /** A `system` instruction message. */
        public fun system(content: String): ChatMessage = ChatMessage(ChatRole.SYSTEM, content)

        /** A `user` message. */
        public fun user(content: String): ChatMessage = ChatMessage(ChatRole.USER, content)

        /** An `assistant` message (e.g. prior turns replayed for context). */
        public fun assistant(content: String): ChatMessage = ChatMessage(ChatRole.ASSISTANT, content)

        /** A `tool` result answering the call [toolCallId]. */
        public fun tool(content: String, toolCallId: String): ChatMessage =
            ChatMessage(ChatRole.TOOL, content, toolCallId)
    }
}

/**
 * A `POST /v1/chat` request body (§21.2). `stream` is managed by the SDK —
 * `chat.create` sends `false`, `chat.stream` sends `true` — so callers never set
 * it. Optional fields are omitted from the JSON when `null`. Note the wire field
 * is `max_output_tokens` (NOT `max_tokens`).
 */
@Serializable
public data class ChatRequest(
    /** Alias (e.g. `"smart"`) or explicit `"provider/model"` id. */
    val model: String,
    val messages: List<ChatMessage>,
    /** Sampling temperature on OpenAI's 0–2 scale; providers with a narrower range clamp. */
    val temperature: Double? = null,
    @SerialName("max_output_tokens") val maxOutputTokens: Int? = null,
    val user: EndUser? = null,
    /** Managed by the SDK; `create`/`stream` set it to match the method. */
    val stream: Boolean? = null,
)

/**
 * Why the model stopped generating (§21.2 `finish_reason`). An inline value class
 * over the raw wire string, so the four known reasons are exposed as constants and
 * an unrecognized future value is preserved rather than rejected.
 */
@JvmInline
@Serializable
public value class FinishReason(public val rawValue: String) {
    public companion object {
        /** The model reached a natural stopping point. */
        public val STOP: FinishReason = FinishReason("stop")

        /** The output hit the max-tokens limit. */
        public val LENGTH: FinishReason = FinishReason("length")

        /** The model emitted tool calls to be executed. */
        public val TOOL_CALLS: FinishReason = FinishReason("tool_calls")

        /** The content policy filtered the response. */
        public val CONTENT_FILTER: FinishReason = FinishReason("content_filter")
    }
}

/**
 * A text content part of an assistant message (§21.2). The response `content` is
 * always an array of these on the wire.
 */
@Serializable
public data class TextContentPart(
    val type: String = "text",
    val text: String,
)

/**
 * A tool call the assistant requested (§21.2). `function.arguments` is the raw
 * JSON string exactly as the provider produced it.
 */
@Serializable
public data class ToolCall(
    val id: String,
    val type: String = "function",
    val function: Function,
) {
    @Serializable
    public data class Function(
        val name: String,
        val arguments: String,
    )
}

/**
 * The assistant's reply message in a non-stream response (§21.2): text content
 * parts plus any tool calls (always an array, empty when none were made).
 */
@Serializable
public data class AssistantMessage(
    val role: ChatRole = ChatRole.ASSISTANT,
    val content: List<TextContentPart> = emptyList(),
    @SerialName("tool_calls") val toolCalls: List<ToolCall> = emptyList(),
) {
    /** The reply text, concatenating every text content part. */
    val text: String get() = content.joinToString(separator = "") { it.text }
}

/**
 * The normalized non-stream chat response (§21.2). [requestId] is the gateway's
 * own request id (`id` on the wire), distinct from the provider's
 * [providerRequestId].
 */
@Serializable
public data class ChatResponse(
    @SerialName("id") val requestId: String,
    /** Resolved `"provider/model"` id that served the request. */
    val model: String,
    val provider: String,
    val message: AssistantMessage,
    @SerialName("finish_reason") val finishReason: FinishReason,
    val usage: Usage,
    @SerialName("provider_request_id") val providerRequestId: String? = null,
    val cost: Cost? = null,
    val gateway: GatewayInfo? = null,
) {
    /** The assistant reply text — a convenience for `message.text`. */
    val text: String get() = message.text
}
