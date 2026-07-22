package ai.paroaria.roadie.internal

import kotlinx.serialization.json.Json

/**
 * The single JSON codec every wire model shares.
 *
 *  - `ignoreUnknownKeys` — additive wire changes (a new response field) never
 *    break decoding.
 *  - `explicitNulls = false` — a `null` optional is omitted from an encoded
 *    request body (matching the gateway's "absent means default") and a missing
 *    response key decodes to `null`.
 *  - `encodeDefaults = true` — a request field carrying its default value (e.g.
 *    `n = 1`, `stream = false`) is still written, so the body is explicit.
 */
internal val RoadieJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    // A `null` (or unknown enum) sent for a field that has a default decodes to the
    // default rather than throwing — additive/loose wire changes stay non-fatal.
    coerceInputValues = true
}
