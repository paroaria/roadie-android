package ai.paroaria.roadie

import ai.paroaria.roadie.auth.TokenProvider
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** Builds a [Roadie] pointed at [server], using [provider] for auth. */
internal fun roadieFor(
    server: MockWebServer,
    provider: TokenProvider,
    imageModel: String = "gpt-image-1",
): Roadie = Roadie(
    config = RoadieConfig(
        baseUrl = server.url("/"),
        publishableKey = "rd_pk_test",
        imageModel = imageModel,
    ),
    tokenProvider = provider,
)

/** A JSON [MockResponse] with the given status and body. */
internal fun jsonResponse(code: Int, body: String, vararg headers: Pair<String, String>): MockResponse {
    val builder = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
    for ((name, value) in headers) builder.addHeader(name, value)
    return builder.build()
}

/** A Server-Sent Events [MockResponse] carrying [body] verbatim. */
internal fun sseResponse(body: String): MockResponse =
    MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "text/event-stream")
        .body(body)
        .build()

/**
 * A [TokenProvider] that hands out tokens from [tokens] in order — advancing to
 * the next entry on each [invalidateToken] — and records every token it issued
 * plus the number of invalidations. Used to exercise the per-attempt fetch and the
 * 401-remint-once control flow. When the sequence is a single entry it behaves
 * like a static provider (the loop guard case).
 */
internal class SequenceTokenProvider(private val tokens: List<String>) : TokenProvider {
    private val lock = Any()
    private var index = 0

    val issued: MutableList<String> = mutableListOf()
    var invalidateCount: Int = 0
        private set

    override suspend fun authorizationToken(): String = synchronized(lock) {
        val token = tokens[index.coerceAtMost(tokens.lastIndex)]
        issued.add(token)
        token
    }

    override suspend fun invalidateToken(): Unit = synchronized(lock) {
        invalidateCount += 1
        if (index < tokens.lastIndex) index += 1
    }
}
