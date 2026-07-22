package ai.paroaria.roadie

import ai.paroaria.roadie.auth.TokenProvider
import ai.paroaria.roadie.chat.ChatResource
import ai.paroaria.roadie.embeddings.EmbeddingsResource
import ai.paroaria.roadie.feedback.FeedbackResource
import ai.paroaria.roadie.images.ImagesResource
import ai.paroaria.roadie.internal.AuthInterceptor
import ai.paroaria.roadie.internal.AuthorizedSender
import ai.paroaria.roadie.internal.RetryInterceptor
import okhttp3.OkHttpClient
import kotlin.time.toJavaDuration

/**
 * The Roadie client — the SDK's entry point. Construct it once with a
 * [RoadieConfig] and a [TokenProvider], then use the resource surfaces:
 * [chat], [embeddings], [images], and [feedback]. Every call authorizes through a
 * shared transport (Bearer token per attempt, one 401 remint, transient retry with
 * backoff, and a reused `Idempotency-Key` on idempotent calls).
 *
 * @param config gateway location, image model, and timeouts.
 * @param tokenProvider supplies the `Authorization: Bearer …` value per call.
 * @param httpClient optional custom OkHttp client (proxies, TLS, test dispatchers);
 *   when `null`, a client is built from the config's timeouts. The SDK's auth and
 *   retry interceptors are always layered on, preserving a supplied client's own
 *   configuration.
 */
public class Roadie(
    public val config: RoadieConfig,
    tokenProvider: TokenProvider,
    httpClient: OkHttpClient? = null,
) {
    /** Chat completions — non-streaming ([ChatResource.create]) and streaming ([ChatResource.stream]). */
    public val chat: ChatResource

    /** Text embeddings. */
    public val embeddings: EmbeddingsResource

    /** Image generation and editing. */
    public val images: ImagesResource

    /** Request-scoped thumbs feedback. */
    public val feedback: FeedbackResource

    init {
        val client = (httpClient ?: defaultClient(config)).newBuilder()
            // Order matters: Retry is outermost, so each transient retry re-invokes
            // Auth for a fresh per-attempt bearer token.
            .addInterceptor(RetryInterceptor(config.maxRetries))
            .addInterceptor(AuthInterceptor(tokenProvider))
            .build()
        val sender = AuthorizedSender(client, tokenProvider, config.baseUrl)
        chat = ChatResource(sender)
        embeddings = EmbeddingsResource(sender)
        images = ImagesResource(sender, config.imageModel)
        feedback = FeedbackResource(sender)
    }

    private companion object {
        fun defaultClient(config: RoadieConfig): OkHttpClient =
            OkHttpClient.Builder()
                .callTimeout(config.resourceTimeout.toJavaDuration())
                .connectTimeout(config.requestTimeout.toJavaDuration())
                .readTimeout(config.requestTimeout.toJavaDuration())
                .writeTimeout(config.requestTimeout.toJavaDuration())
                .build()
    }
}
