package libs.cache

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

typealias CacheKey = String

/**
 * Grensesnitt for å lagre, hente og fjerne verdier per [CacheKey].
 *
 * Lar tokenklienten bruke [TokenCache] eller en annen cache med samme kontrakt.
 */
interface Cache<T> {
    suspend fun add(
        key: CacheKey,
        token: T,
    )

    suspend fun get(key: CacheKey): T?

    suspend fun rm(key: CacheKey)
}

/** Kontrakten [TokenCache] bruker for å avgjøre om et lagret token har utløpt. */
interface Token {
    fun isExpired(): Boolean
}

/**
 * Minnecache som fjerner utløpte tokens ved oppslag.
 *
 * [Mutex] beskytter tilgangen til lagrede tokens. Cachen deles bare av kallere som bruker
 * samme cacheinstans, og lagrer ingenting utenfor prosessen.
 */
class TokenCache<T : Token> : Cache<T> {
    private val tokens: HashMap<CacheKey, T> = hashMapOf()
    private val mutex = Mutex()

    override suspend fun add(
        key: CacheKey,
        token: T,
    ) {
        mutex.withLock {
            tokens[key] = token
        }
    }

    override suspend fun get(key: CacheKey): T? {
        mutex
            .withLock {
                tokens[key]
            }?.let {
                if (it.isExpired()) {
                    rm(key)
                }
            }

        return mutex.withLock {
            tokens[key]
        }
    }

    override suspend fun rm(key: CacheKey) {
        mutex.withLock {
            tokens.remove(key)
        }
    }
}
