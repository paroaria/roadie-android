package ai.paroaria.roadie.internal

import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.Cost
import ai.paroaria.roadie.Usage
import ai.paroaria.roadie.chat.ChatStreamEvent
import ai.paroaria.roadie.chat.FinishReason
import ai.paroaria.roadie.chat.ToolCallChunk
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * An incremental Server-Sent Events decoder for the `/v1/chat` stream. It is fed
 * one complete line at a time (the CR/LF already stripped) and mirrors the
 * gateway's SSE framing exactly: `data:` field values accumulate within an event,
 * a blank line dispatches the accumulated payload, `:`-prefixed lines are
 * heartbeat comments, and a payload of `[DONE]` is the terminal sentinel. Each
 * dispatched JSON payload is decoded into a [ChatStreamEvent]; an unrecognized
 * frame `type` is skipped so additive wire changes never break the client.
 */
internal class ChatStreamDecoder {
    /** A decoder step's output: a parsed event to yield, or the terminal sentinel. */
    sealed interface Output {
        data class Event(val event: ChatStreamEvent) : Output
        data object Done : Output
    }

    private val dataLines = mutableListOf<String>()
    private var dataBytes = 0

    /** Consumes one SSE line, returning the (usually zero) outputs it completed. */
    fun consume(line: String): List<Output> {
        if (line.isEmpty()) return dispatch()
        if (line.startsWith(":")) return emptyList() // comment / heartbeat
        if (line.startsWith("data:")) {
            var value = line.substring(DATA_PREFIX_LEN)
            if (value.startsWith(" ")) value = value.substring(1) // strip one leading space
            dataLines.add(value)
            // Bound the accumulated `data:` payload across lines: an upstream emitting
            // `data:` lines with no blank separator would otherwise grow unbounded.
            dataBytes += value.toByteArray(Charsets.UTF_8).size
            if (dataBytes > MAX_BUFFERED_BYTES) {
                throw ApiDecodingException("A streamed event exceeded the buffer limit.")
            }
        }
        // Other SSE fields (event:, id:, retry:) are unused by the gateway.
        return emptyList()
    }

    /** Flushes a final event that arrived without a trailing blank line (EOF). */
    fun flush(): List<Output> = dispatch()

    private fun dispatch(): List<Output> {
        if (dataLines.isEmpty()) return emptyList()
        val payload = dataLines.joinToString(separator = "\n")
        dataLines.clear()
        dataBytes = 0
        if (payload == "[DONE]") return listOf(Output.Done)
        val event = parse(payload) ?: return emptyList() // unknown frame type — skip
        return listOf(Output.Event(event))
    }

    private fun parse(payload: String): ChatStreamEvent? {
        val frame = try {
            RoadieJson.decodeFromString(StreamFrameWire.serializer(), payload)
        } catch (e: Exception) {
            throw ApiDecodingException("A streamed event could not be read.", cause = e)
        }
        return when (frame.type) {
            "message_start" ->
                ChatStreamEvent.MessageStart(frame.model ?: "", frame.providerRequestId)
            "content_delta" ->
                ChatStreamEvent.ContentDelta(frame.delta ?: "")
            "tool_call_delta" ->
                ChatStreamEvent.ToolCallDelta(
                    ToolCallChunk(
                        index = frame.index ?: 0,
                        id = frame.id,
                        name = frame.name,
                        argumentsDelta = frame.argumentsDelta ?: "",
                    ),
                )
            "usage" -> frame.usage?.let { ChatStreamEvent.UsageEvent(it) }
            "message_end" ->
                ChatStreamEvent.MessageEnd(
                    finishReason = frame.finishReason?.let { FinishReason(it) },
                    usage = frame.usage,
                    cost = frame.cost,
                )
            "error" ->
                ChatStreamEvent.Error(
                    errorFromStreamError(
                        type = frame.error?.type,
                        code = frame.error?.code,
                        message = frame.error?.message,
                        requestId = frame.error?.requestId,
                    ),
                )
            else -> null
        }
    }

    private companion object {
        const val DATA_PREFIX_LEN = 5 // "data:".length

        /**
         * Upper bound on a single event's accumulated `data:` payload, mirroring the
         * gateway and TypeScript SDK's 4 MiB guard so a stream that never emits a
         * blank separator cannot grow the buffer without limit.
         */
        const val MAX_BUFFERED_BYTES = 4 * 1024 * 1024
    }
}

/**
 * The union of every stream-frame field, all optional so a single lenient decode
 * covers all frame types. `type` discriminates which fields are set.
 */
@Serializable
private data class StreamFrameWire(
    val type: String,
    // message_start
    val model: String? = null,
    val providerRequestId: String? = null,
    // content_delta / tool_call_delta
    val index: Int? = null,
    val delta: String? = null,
    val id: String? = null,
    val name: String? = null,
    val argumentsDelta: String? = null,
    // message_end (snake_case wire shapes)
    @SerialName("finish_reason") val finishReason: String? = null,
    val usage: Usage? = null,
    val cost: Cost? = null,
    // error
    val error: StreamErrorWire? = null,
)

/** The §21.1 error envelope carried by an `error` frame. */
@Serializable
private data class StreamErrorWire(
    val type: String? = null,
    val code: String? = null,
    val message: String? = null,
    @SerialName("request_id") val requestId: String? = null,
)
