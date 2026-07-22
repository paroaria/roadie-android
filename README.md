# Roadie Android SDK

Kotlin SDK for the [Roadie](https://roadie.paroaria.ai) AI gateway — unified chat
(streaming + non-streaming), embeddings, images, and feedback, with anonymous
on-device authentication via Google Play Integrity.

## Modules

| Module | Coordinates | What it is |
| --- | --- | --- |
| **roadie-core** | `ai.paroaria.roadie:roadie-core` | The data-plane surface: chat, embeddings, images, feedback, plus `StaticTokenProvider`. A pure Kotlin/JVM library (OkHttp + kotlinx.serialization + coroutines, no Android-framework dependency) — builds and unit-tests with just Gradle and a JDK, and is consumable from any Android app. |
| **roadie-playintegrity** | `ai.paroaria.roadie:roadie-playintegrity` | The Android device-auth `TokenProvider`: a Google Play Integrity classic verdict + a hardware-backed Android Keystore key, exchanged for a short-lived client token. Depends on `roadie-core`. |

## Requirements

- **JDK 17** to build (the Gradle toolchain provisions one if absent).
- **Kotlin 2.2.10** — both modules share this version (it is the Kotlin that
  Android Gradle Plugin 9's built-in Kotlin bundles), so the published family has a
  single metadata version and one minimum consumer Kotlin.
- **`roadie-core`**: any JVM/Android project (no minimum Android API on its own).
- **`roadie-playintegrity`**: `minSdk 24`, `compileSdk 36`, AGP 9+.

### Core-library desugaring (consumers on API < 26)

`roadie-playintegrity` (and `roadie-core`'s retry backoff) use `java.time` on a
`minSdk 24` baseline. Library-level desugaring does **not** propagate to consumers,
so a consuming app that supports **API level 24 or 25** must enable core-library
desugaring itself:

```kotlin
android {
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
```

Apps whose own `minSdk` is **26 or higher** need no desugaring — `java.time` is
available natively.

## Quick start

### Dev / server: a static token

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

### Production Android: anonymous device auth

Mint per-device client tokens from a **publishable key** (`rd_pk_…`) — no end-user
account, no secret in the app:

```kotlin
import ai.paroaria.roadie.Roadie
import ai.paroaria.roadie.RoadieConfig
import ai.paroaria.roadie.playintegrity.PlayIntegrityOptions
import ai.paroaria.roadie.playintegrity.PlayIntegrityTokenProvider

val config = RoadieConfig(
    baseUrl = "https://gateway.roadie.paroaria.ai",
    publishableKey = "rd_pk_…", // required for device auth
)

val roadie = Roadie(
    config = config,
    tokenProvider = PlayIntegrityTokenProvider(
        context = applicationContext,
        config = config,
        options = PlayIntegrityOptions(
            // Set for apps distributed OUTSIDE Google Play; Play-distributed apps may omit it.
            cloudProjectNumber = 123456789012L,
        ),
    ),
)
```

The provider attests with Play Integrity on first run (and re-attests when the last
attest is older than `PlayIntegrityOptions.attestRefreshInterval`, default 12h),
otherwise mints with a cheap Keystore assertion. Call
`PlayIntegrityTokenProvider.refreshAttestation()` to force an immediate re-attest
(e.g. from a paywall).

**Setup:** device auth requires a linked Google Cloud project number and Play
Console / Play Integrity configuration on the project. See the Roadie device-auth
setup guide (`https://roadie.paroaria.ai/docs/android-device-auth`).

## Build & test

```bash
# roadie-core (pure JVM)
./gradlew :roadie-core:test

# roadie-playintegrity (Android library; needs the Android SDK)
ANDROID_HOME=/path/to/Android/sdk ./gradlew :roadie-playintegrity:testDebugUnitTest
```

Instrumented tests (`roadie-playintegrity/src/androidTest`) exercise the real
Android Keystore and require a connected device or emulator.
