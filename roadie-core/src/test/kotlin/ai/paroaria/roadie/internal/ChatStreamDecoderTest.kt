package ai.paroaria.roadie.internal

import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.AuthenticationException
import ai.paroaria.roadie.chat.ChatStreamEvent
import ai.paroaria.roadie.chat.FinishReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatStreamDecoderTest {
    private val decoder = ChatStreamDecoder()

    /** Feeds the given lines and returns the flattened outputs. */
    private fun feed(vararg lines: String): List<ChatStreamDecoder.Output> =
        lines.flatMap { decoder.consume(it) }

    private fun eventsOf(outputs: List<ChatStreamDecoder.Output>): List<ChatStreamEvent> =
        outputs.filterIsInstance<ChatStreamDecoder.Output.Event>().map { it.event }

    @Test
    fun `heartbeat comment lines are ignored`() {
        assertTrue(feed(": keep-alive", ": ping").isEmpty())
    }

    @Test
    fun `a data frame dispatches only on the blank line`() {
        val pending = decoder.consume("""data: {"type":"content_delta","index":0,"delta":"hi"}""")
        assertTrue(pending.isEmpty())
        val outputs = decoder.consume("")
        val event = assertInstanceOf(ChatStreamEvent.ContentDelta::class.java, eventsOf(outputs).single())
        assertEquals("hi", event.delta)
    }

    @Test
    fun `the leading space after data colon is stripped`() {
        val outputs = feed("""data: {"type":"content_delta","delta":"x"}""", "")
        assertEquals("x", (eventsOf(outputs).single() as ChatStreamEvent.ContentDelta).delta)
    }

    @Test
    fun `multiple data lines join with a newline before parsing`() {
        val outputs = feed(
            """data: {"type":"content_delta",""",
            """data: "delta":"split"}""",
            "",
        )
        assertEquals("split", (eventsOf(outputs).single() as ChatStreamEvent.ContentDelta).delta)
    }

    @Test
    fun `the DONE sentinel yields the terminal output`() {
        val outputs = feed("data: [DONE]", "")
        assertEquals(1, outputs.size)
        assertTrue(outputs.single() is ChatStreamDecoder.Output.Done)
    }

    @Test
    fun `message_start carries the camelCase provider request id`() {
        val outputs = feed(
            """data: {"type":"message_start","model":"openai/gpt-4o","providerRequestId":"prov_1"}""",
            "",
        )
        val event = eventsOf(outputs).single() as ChatStreamEvent.MessageStart
        assertEquals("openai/gpt-4o", event.model)
        assertEquals("prov_1", event.providerRequestId)
    }

    @Test
    fun `tool_call_delta carries the camelCase arguments delta`() {
        val outputs = feed(
            """data: {"type":"tool_call_delta","index":2,"id":"call_1","name":"lookup","argumentsDelta":"{\"q\":"}""",
            "",
        )
        val event = eventsOf(outputs).single() as ChatStreamEvent.ToolCallDelta
        assertEquals(2, event.delta.index)
        assertEquals("call_1", event.delta.id)
        assertEquals("lookup", event.delta.name)
        assertEquals("""{"q":""", event.delta.argumentsDelta)
    }

    @Test
    fun `message_end carries the snake_case finish reason usage and cost`() {
        val outputs = feed(
            """data: {"type":"message_end","finish_reason":"stop","usage":{"input_tokens":3,"output_tokens":5,"total_tokens":8,"source":"provider"},"cost":{"estimated_usd":0.001}}""",
            "",
        )
        val event = eventsOf(outputs).single() as ChatStreamEvent.MessageEnd
        assertEquals(FinishReason.STOP, event.finishReason)
        assertEquals(8, event.usage?.totalTokens)
        assertEquals(0.001, event.cost?.estimatedUsd)
    }

    @Test
    fun `an error frame is yielded as a terminal typed error, not thrown`() {
        val outputs = feed(
            """data: {"type":"error","error":{"type":"authentication_error","code":"expired","message":"gone","request_id":"req_9"}}""",
            "",
        )
        val event = eventsOf(outputs).single() as ChatStreamEvent.Error
        val error = assertInstanceOf(AuthenticationException::class.java, event.error)
        assertEquals("req_9", error.requestId)
    }

    @Test
    fun `an unknown frame type is skipped`() {
        assertTrue(eventsOf(feed("""data: {"type":"future_frame","x":1}""", "")).isEmpty())
    }

    @Test
    fun `flush dispatches a final frame with no trailing blank line`() {
        assertTrue(decoder.consume("""data: {"type":"content_delta","delta":"tail"}""").isEmpty())
        val event = eventsOf(decoder.flush()).single() as ChatStreamEvent.ContentDelta
        assertEquals("tail", event.delta)
    }

    @Test
    fun `data lines accumulating past the 4 MiB cap without a separator throw`() {
        // 1 MiB per line, no blank separator: the running total crosses 4 MiB.
        val oneMiB = "data: " + "a".repeat(1024 * 1024)
        assertThrows(ApiDecodingException::class.java) {
            repeat(5) { decoder.consume(oneMiB) }
        }
    }

    @Test
    fun `a standalone usage frame decodes when present`() {
        val outputs = feed(
            """data: {"type":"usage","usage":{"input_tokens":1,"output_tokens":2,"total_tokens":3,"source":"estimated"}}""",
            "",
        )
        val event = eventsOf(outputs).single() as ChatStreamEvent.UsageEvent
        assertEquals("estimated", event.usage.source)
        assertNull(event.usage.cachedInputTokens)
    }
}
