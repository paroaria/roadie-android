package ai.paroaria.roadie.auth

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory cache of a single short-lived client token and its expiry, guarded by
 * a [Mutex] so concurrent callers never race on the entry. A device
 * [TokenProvider] caches minted tokens here and re-mints shortly before expiry (or
 * on a 401). The client token is never persisted — only in-memory, iOS parity.
 *
 * @param nowMillis injectable wall clock (epoch millis), overridable in tests.
 */
public class ClientTokenCache(
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(val token: String, val expiresAtEpochMs: Long)

    private val mutex = Mutex()
    private var entry: Entry? = null

    /** The cached token if it stays valid at least [leewaySeconds] from now, else `null`. */
    public suspend fun token(leewaySeconds: Long = DEFAULT_LEEWAY_SECONDS): String? =
        mutex.withLock {
            val current = entry ?: return null
            val remainingMs = current.expiresAtEpochMs - nowMillis()
            if (remainingMs > leewaySeconds * 1000) current.token else null
        }

    public suspend fun store(token: String, expiresAtEpochMs: Long): Unit =
        mutex.withLock { entry = Entry(token, expiresAtEpochMs) }

    public suspend fun clear(): Unit = mutex.withLock { entry = null }

    public companion object {
        /** Re-mint when the cached token has less than this long to live. */
        public const val DEFAULT_LEEWAY_SECONDS: Long = 60
    }
}
