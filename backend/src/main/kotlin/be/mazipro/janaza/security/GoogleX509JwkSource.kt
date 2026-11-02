package be.mazipro.janaza.security

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.KeySourceException
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.JWKSelector
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.KeyUse
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.proc.SecurityContext
import org.slf4j.LoggerFactory
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock

/**
 * Firebase public keys, read from Google's X.509 list (StageKamp ADR 0006): a JSON object of key IDs to PEM certificates.
 * Google's JWKS endpoint is not used: on 2026-10-25 it listed 2 keys against 4 in the X.509 list, so tokens signed during
 * a key rotation would have been refused.
 *
 * - The list is downloaded on first use and kept for the max-age of its Cache-Control header (at most [MAX_TTL]).
 * - A token signed with an unknown key ID triggers a new download, at most once per [MIN_FETCH_INTERVAL]: forged key IDs
 *   must not make the backend flood Google.
 * - The same interval applies after a failed download (network error, HTTP error, malformed list). Meanwhile the keys
 *   already known stay in use, past their max-age but for [MAX_STALENESS] at most. Tokens cannot be verified
 *   ([KeySourceException], answered with 503) without usable keys, nor when they name an unknown key while the last
 *   download failed: Google may have published that key since.
 * - Only a token that names its key is matched: Firebase ID tokens always have a kid.
 *
 * Thread-safe: downloads are serialized. A token whose key is known never waits for a download: while another thread
 * replaces expired keys, it is checked against them.
 */
class GoogleX509JwkSource(
    private val fetcher: KeyListFetcher,
    private val clock: Clock,
) : JWKSource<SecurityContext> {
    private class KeySet(
        val keys: JWKSet,
        val expiresAt: Instant,
    ) {
        fun isFresh(now: Instant): Boolean = now.isBefore(expiresAt)

        fun isUsable(now: Instant): Boolean = now.isBefore(expiresAt + MAX_STALENESS)

        fun hasAny(keyIds: Collection<String>): Boolean = keyIds.any { keys.getKeyByKeyId(it) != null }
    }

    private class KeyListException(
        message: String,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    @Volatile
    private var current: KeySet? = null

    // Written under the lock.
    @Volatile
    private var lastFetchFailed = false

    // Guarded by the lock.
    private var lastFetchAt: Instant? = null
    private val lock = ReentrantLock()

    override fun get(
        selector: JWKSelector,
        context: SecurityContext?,
    ): List<JWK> {
        val keyIds: Set<String?> = selector.matcher.keyIDs.orEmpty()
        if (keyIds.isEmpty() || null in keyIds) return emptyList()
        val wanted = keyIds.filterNotNull()
        val now = clock.instant()
        var keys = current
        if (keys == null || !keys.isFresh(now)) {
            // Expired keys that have the token's key serve while another thread downloads: only the others wait.
            keys = refresh(now, wait = keys == null || !keys.hasAny(wanted)) { it == null || !it.isFresh(now) }
        }
        if (keys != null && !keys.hasAny(wanted)) keys = refresh(now, wait = true) { it == null || !it.hasAny(wanted) }
        if (keys == null || !keys.isUsable(now)) throw KeySourceException("No usable Firebase public key")
        if (lastFetchFailed && !keys.hasAny(wanted)) throw KeySourceException("Unknown key ID while the key list cannot be downloaded")
        return selector.select(keys.keys)
    }

    /** True when the key list in use has [keyId]. */
    fun hasKey(keyId: String?): Boolean = keyId != null && current?.keys?.getKeyByKeyId(keyId) != null

    /**
     * Downloads the list when [needed] still holds once the lock is taken (another thread may just have done it) and the
     * last attempt is at least [MIN_FETCH_INTERVAL] old, or later than [now]. Without [wait], gives up at once if another
     * thread holds the lock. Returns the keys in use afterwards.
     */
    private fun refresh(
        now: Instant,
        wait: Boolean,
        needed: (KeySet?) -> Boolean,
    ): KeySet? {
        val locked =
            if (wait) {
                lock.lock()
                true
            } else {
                lock.tryLock()
            }
        if (!locked) return current
        try {
            if (needed(current) && mayDownload(lastFetchAt, now)) {
                lastFetchAt = now
                replaceKeys(now)
            }
        } finally {
            lock.unlock()
        }
        return current
    }

    /**
     * True when the last attempt, at [last], is at least [MIN_FETCH_INTERVAL] old at [now], or there was none. A clock that
     * went back (an NTP step, the e2e resetting its driven clock) does not wait for the earlier instant to come back: the
     * next download counts from now on.
     */
    private fun mayDownload(
        last: Instant?,
        now: Instant,
    ): Boolean = last == null || now.isBefore(last) || !now.isBefore(last + MIN_FETCH_INTERVAL)

    /** Replaces the keys in use by a new download, or keeps them and remembers that the download failed. */
    private fun replaceKeys(now: Instant) {
        try {
            current = download(now)
            lastFetchFailed = false
        } catch (exception: KeyListException) {
            lastFetchFailed = true
            log.warn("Firebase public keys not refreshed ({}); {} known keys stay in use", exception.message, current?.keys?.size() ?: 0)
        }
    }

    private fun download(now: Instant): KeySet {
        val response =
            try {
                fetcher.fetch()
            } catch (exception: IOException) {
                throw KeyListException("download failed: ${exception.javaClass.simpleName}: ${exception.message}", exception)
            }
        if (response.status != HTTP_OK) throw KeyListException("HTTP status ${response.status}")
        val keys = parse(response.body)
        val maxAge = (CacheControl.maxAge(response.cacheControl) ?: DEFAULT_TTL).coerceAtMost(MAX_TTL)
        log.info("Firebase public keys refreshed: {} keys, kept for {}", keys.size, maxAge)
        return KeySet(JWKSet(keys), now + maxAge)
    }

    private fun parse(body: String): List<JWK> {
        val list =
            try {
                JSON.readTree(body)
            } catch (exception: JacksonException) {
                throw KeyListException("not JSON", exception)
            }
        val entries = list?.takeIf { it.isObject }?.properties().orEmpty()
        val keys = entries.mapNotNull { (keyId, pem) -> rsaKey(keyId, pem) }
        if (keys.isEmpty()) {
            throw KeyListException(if (list?.isObject == true) "no usable key in ${entries.size} entries" else "not a JSON object")
        }
        if (keys.size < entries.size) log.warn("Skipped {} unusable entries of the Firebase key list", entries.size - keys.size)
        return keys
    }

    /** The key of an entry, or null when it is not a PEM certificate of an RSA key of 2048 bits or more. */
    private fun rsaKey(
        keyId: String,
        pem: JsonNode,
    ): RSAKey? =
        (if (keyId.isBlank() || !pem.isString) null else certificateKey(pem.asString()))
            ?.takeIf { it.modulus.bitLength() >= MIN_RSA_KEY_BITS }
            ?.let {
                RSAKey
                    .Builder(it)
                    .keyID(keyId)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .build()
            }

    private fun certificateKey(pem: String): RSAPublicKey? =
        try {
            CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream()).publicKey as? RSAPublicKey
        } catch (_: CertificateException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    companion object {
        /** Minimum time between two downloads, whatever triggers them. */
        val MIN_FETCH_INTERVAL: Duration = Duration.ofMinutes(1)

        /** How long keys are kept when the response has no max-age. */
        val DEFAULT_TTL: Duration = Duration.ofMinutes(5)

        /** Cap on the max-age of a response. Google's is about 6 hours. */
        val MAX_TTL: Duration = Duration.ofDays(1)

        /** How long expired keys stay in use while the list cannot be downloaded. Google rotates its keys every few days. */
        val MAX_STALENESS: Duration = Duration.ofDays(7)

        private const val MIN_RSA_KEY_BITS = 2048
        private const val HTTP_OK = 200
        private val JSON: JsonMapper = JsonMapper.builder().build()
        private val log = LoggerFactory.getLogger(GoogleX509JwkSource::class.java)
    }
}

/** The freshness directives of a Cache-Control header. */
internal object CacheControl {
    private val MAX_AGE = Regex("""max-age\s*=\s*"?(\d{1,10})"?""")

    /** The max-age directive; zero with no-store or no-cache; null when there is no usable max-age. */
    fun maxAge(header: String?): Duration? {
        val directives = header?.split(',')?.map { it.trim().lowercase() }.orEmpty()
        return if ("no-store" in directives || "no-cache" in directives) {
            Duration.ZERO
        } else {
            directives
                .firstNotNullOfOrNull { MAX_AGE.matchEntire(it)?.groupValues?.get(1) }
                ?.toLongOrNull()
                ?.let(Duration::ofSeconds)
        }
    }
}
