# Roadie Android SDK

Kotlin SDK for the [Roadie](https://roadie.paroaria.ai) AI gateway.

## Modules

- **`roadie-core`** — the full data-plane surface: chat (streaming + non-streaming),
  embeddings, images, and feedback, with static-token auth. A pure Kotlin/JVM
  library (OkHttp + kotlinx.serialization + coroutines) with no Android-framework
  dependency, so it builds and unit-tests with just Gradle and a JDK, and is
  consumable from any Android app.
- `roadie-playintegrity` — *(planned)* the Google Play Integrity device-auth
  `TokenProvider`.

## Requirements

- JDK 17+ (the Gradle toolchain provisions one if absent).
- Kotlin 2.x, coroutines.

## Quick start

```kotlin
import ai.paroaria.roadie.Roadie
import ai.paroaria.roadie.RoadieConfig
import ai.paroaria.roadie.auth.StaticTokenProvider
import ai.paroaria.roadie.chat.ChatMessage
import ai.paroaria.roadie.chat.ChatRequest
import ai.paroaria.roadie.chat.ChatStreamEvent

val roadie = Roadie(
    config = RoadieConfig(baseUrl = "https://gateway.roadie.paroaria.ai"),
    tokenProvider = StaticTokenProvider(System.getenv("ROADIE_TOKEN")),
)

// Non-streaming
val response = roadie.chat.create(
    ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hello")))
)
println(response.text)

// Streaming
roadie.chat.stream(
    ChatRequest(model = "smart", messages = listOf(ChatMessage.user("Hello")))
).collect { event ->
    if (event is ChatStreamEvent.ContentDelta) print(event.delta)
}

// Embeddings
val vectors = roadie.embeddings
    .create(ai.paroaria.roadie.embeddings.EmbeddingRequest(model = "embed", input = "hello"))
    .vectors

// Images
val png = roadie.images.generate(prompt = "a watercolor fox")
```

## Build & test

```bash
./gradlew :roadie-core:test
```
