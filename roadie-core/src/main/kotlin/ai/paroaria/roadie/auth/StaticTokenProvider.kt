package ai.paroaria.roadie.auth

import ai.paroaria.roadie.RoadieConfigurationException

/**
 * A [TokenProvider] returning a fixed token supplied at construction: a `rd_sk_…`
 * secret key or a pre-minted client token. The dev / server path. Its
 * [invalidateToken] is the interface default (a no-op), so the transport's single
 * remint-on-401 retry re-sends the same token exactly once and never loops.
 */
public class StaticTokenProvider(private val token: String) : TokenProvider {
    override suspend fun authorizationToken(): String {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            throw RoadieConfigurationException("No Roadie token was configured for StaticTokenProvider.")
        }
        return trimmed
    }
}
