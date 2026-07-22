package ai.paroaria.roadie.chat

import ai.paroaria.roadie.ApiConnectionException
import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.internal.AuthorizedSender
import ai.paroaria.roadie.internal.ChatStreamDecoder
import ai.paroaria.roadie.internal.decodeJson
import ai.paroaria.roadie.internal.jsonBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * The chat surface (§21.2): [create] (non-streaming `POST /v1/chat`, returns the
 * normalized [ChatResponse]) and [stream] (streaming `POST /v1/chat` with
 * `stream = true`, a cold [Flow] of typed [ChatStreamEvent]s parsed from the SSE
 * frames). Both authorize through the shared [AuthorizedSender] (Bearer per
 * attempt, 401 remint-once, transient retry).
 */
public class ChatResource internal constructor(private val sender: AuthorizedSender) {

    /**
     * Runs a non-streaming completion. Carries an auto `Idempotency-Key` and is
     * retried on transient failures.
     *
     * @throws ai.paroaria.roadie.RoadieException on any HTTP/decoding failure.
     */
    public suspend fun create(request: ChatRequest): ChatResponse {
        val body = jsonBody(ChatRequest.serializer(), request.copy(stream = false))
        val bytes = sender.post(PATH, body, idempotent = true)
        return decodeJson(ChatResponse.serializer(), bytes)
    }

    /**
     * Runs a streaming completion, parsing the SSE frames into typed events. The
     * HTTP connection is established lazily when collection begins. The stream ends
     * on the `[DONE]` sentinel, on a terminal [ChatStreamEvent.Error] (yielded,
     * then the flow completes), or on end-of-stream. Transport, decoding, and
     * pre-stream HTTP failures are THROWN; cancelling the collector cancels the
     * underlying connection.
     */
    public fun stream(request: ChatRequest): Flow<ChatStreamEvent> = channelFlow {
        val body = jsonBody(ChatRequest.serializer(), request.copy(stream = true))
        val connection = sender.openStream(PATH, body)
        // A blocking socket read cannot observe coroutine cancellation itself, so a
        // sibling coroutine cancels the OkHttp call when this flow is cancelled —
        // OkHttp's sanctioned primitive, which closes the socket and unblocks the read.
        // (A completion handler on the reading coroutine would never fire, because it
        // only runs once the body finishes — impossible while blocked in read.)
        val canceller = launch {
            try {
                awaitCancellation()
            } finally {
                connection.call.cancel()
            }
        }
        try {
            pump(connection.response.body.byteStream()) { event -> send(event) }
        } finally {
            canceller.cancel()
            connection.response.close()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Reads the SSE byte stream, splitting on `\n` (UTF-8-safe: `0x0A` never
     * appears inside a multi-byte codepoint), decoding each line, and emitting
     * events until a terminal frame or EOF.
     */
    private suspend fun pump(input: InputStream, emit: suspend (ChatStreamEvent) -> Unit) {
        val decoder = ChatStreamDecoder()
        val line = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)

        while (true) {
            currentCoroutineContext().ensureActive()
            val read = try {
                input.read(buffer)
            } catch (e: IOException) {
                // A mid-stream transport failure. If the coroutine was cancelled (the
                // read was interrupted by tearing down the call), surface cancellation;
                // otherwise map the drop to a typed connection error.
                currentCoroutineContext().ensureActive()
                throw ApiConnectionException("The response stream was interrupted.", cause = e)
            }
            if (read == -1) break
            for (i in 0 until read) {
                val byte = buffer[i]
                if (byte == NEWLINE) {
                    if (deliver(decoder.consume(decodeLine(line)), emit)) return
                    line.reset()
                } else {
                    line.write(byte.toInt())
                    if (line.size() > MAX_LINE_BYTES) {
                        throw ApiDecodingException("A streamed line exceeded the buffer limit.")
                    }
                }
            }
        }

        // A final frame may arrive without a trailing newline.
        if (line.size() > 0) {
            if (deliver(decoder.consume(decodeLine(line)), emit)) return
        }
        deliver(decoder.flush(), emit)
    }

    /** Emits the decoder outputs; returns `true` when the stream is terminal (`[DONE]` or a yielded error). */
    private suspend fun deliver(
        outputs: List<ChatStreamDecoder.Output>,
        emit: suspend (ChatStreamEvent) -> Unit,
    ): Boolean {
        for (output in outputs) {
            when (output) {
                is ChatStreamDecoder.Output.Done -> return true
                is ChatStreamDecoder.Output.Event -> {
                    emit(output.event)
                    if (output.event is ChatStreamEvent.Error) return true
                }
            }
        }
        return false
    }

    /** Decodes one line's bytes as UTF-8, stripping a trailing CR from a `\r\n`. */
    private fun decodeLine(line: ByteArrayOutputStream): String {
        val bytes = line.toByteArray()
        val end = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == CARRIAGE_RETURN) bytes.size - 1 else bytes.size
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    private companion object {
        const val PATH = "v1/chat"
        const val READ_BUFFER_BYTES = 8 * 1024
        const val NEWLINE: Byte = 0x0A
        const val CARRIAGE_RETURN: Byte = 0x0D

        /**
         * Upper bound on a single un-terminated SSE line, mirroring the gateway and
         * TypeScript SDK's 4 MiB guard so a buggy/compromised upstream cannot OOM
         * the client with a never-ending line.
         */
        const val MAX_LINE_BYTES = 4 * 1024 * 1024
    }
}
