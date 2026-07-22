package ai.paroaria.roadie.chat

import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.internal.AuthorizedSender
import ai.paroaria.roadie.internal.ChatStreamDecoder
import ai.paroaria.roadie.internal.decodeJson
import ai.paroaria.roadie.internal.jsonBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import java.io.ByteArrayOutputStream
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
    public fun stream(request: ChatRequest): Flow<ChatStreamEvent> = flow {
        val body = jsonBody(ChatRequest.serializer(), request.copy(stream = true))
        val response = sender.openStream(PATH, body)
        // Cancelling the collector closes the response, unblocking a stalled read.
        val closeOnCancel = currentCoroutineContext().job.invokeOnCompletion { response.close() }
        try {
            pump(response.body.byteStream(), this)
        } finally {
            closeOnCancel.dispose()
            response.close()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Reads the SSE byte stream, splitting on `\n` (UTF-8-safe: `0x0A` never
     * appears inside a multi-byte codepoint), decoding each line, and emitting
     * events until a terminal frame or EOF.
     */
    private suspend fun pump(input: InputStream, collector: FlowCollector<ChatStreamEvent>) {
        val decoder = ChatStreamDecoder()
        val line = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)

        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read == -1) break
            for (i in 0 until read) {
                val byte = buffer[i]
                if (byte == NEWLINE) {
                    if (emit(decoder.consume(decodeLine(line)), collector)) return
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
            if (emit(decoder.consume(decodeLine(line)), collector)) return
        }
        emit(decoder.flush(), collector)
    }

    /** Emits the decoder outputs; returns `true` when the stream is terminal (`[DONE]` or a yielded error). */
    private suspend fun emit(
        outputs: List<ChatStreamDecoder.Output>,
        collector: FlowCollector<ChatStreamEvent>,
    ): Boolean {
        for (output in outputs) {
            when (output) {
                is ChatStreamDecoder.Output.Done -> return true
                is ChatStreamDecoder.Output.Event -> {
                    collector.emit(output.event)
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
