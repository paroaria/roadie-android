package ai.paroaria.roadie.auth

/**
 * Supplies the bearer token for every Roadie request. Swapping the provider —
 * a static token today, a `PlayIntegrityTokenProvider` (roadie-playintegrity)
 * later — changes nothing at the call site.
 */
public interface TokenProvider {
    /**
     * Returns a bearer token: a `rd_sk_…` secret key, a pre-minted client token,
     * or a freshly minted device client token. Called per HTTP attempt, so a
     * retried request always re-authorizes.
     */
    public suspend fun authorizationToken(): String

    /**
     * Discards any cached token so the next [authorizationToken] re-mints. Called
     * after an authorized call is rejected with a 401 (the cached client token may
     * have just expired). The default is a no-op: a static token has nothing to
     * invalidate — and because it then returns the SAME token, the caller's single
     * remint-retry cannot loop.
     */
    public suspend fun invalidateToken() {}
}
