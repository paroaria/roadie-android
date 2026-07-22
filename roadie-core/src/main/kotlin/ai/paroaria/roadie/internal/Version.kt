package ai.paroaria.roadie.internal

/** The SDK version, surfaced in the `User-Agent` header. Bumped by the release process. */
internal const val ROADIE_SDK_VERSION: String = "0.1.0"

/** `User-Agent` value every request carries: `roadie-sdk-kotlin/<version>`. */
internal const val USER_AGENT: String = "roadie-sdk-kotlin/$ROADIE_SDK_VERSION"
