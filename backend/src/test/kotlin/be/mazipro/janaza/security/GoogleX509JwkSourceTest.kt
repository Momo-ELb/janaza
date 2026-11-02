package be.mazipro.janaza.security

import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestFirebase
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.KeySourceException
import com.nimbusds.jose.jwk.JWKMatcher
import com.nimbusds.jose.jwk.JWKSelector
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import java.io.IOException
import java.net.ConnectException
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Google's X.509 key list behind a fake fetcher and a clock moved by hand. */
class GoogleX509JwkSourceTest {
    private val clock = MutableClock(TEST_NOW)
    private val responses = ArrayDeque<() -> KeyListResponse>()
    private val downloads = AtomicInteger()
    private val source =
        GoogleX509JwkSource(
            {
                downloads.incrementAndGet()
                responses.removeFirst().invoke()
            },
            clock,
        )

    @Test
    fun `downloads the list on first use and returns the key the token names`() {
        responses += keyList("k1", "k2")

        assertEquals(listOf("k1"), keyIdsFor("k1"))
        assertEquals(listOf("k2"), keyIdsFor("k2"))
        assertEquals(1, downloads.get())
    }

    @Test
    fun `keeps the keys for the max-age of the response`() {
        responses += keyList("k1", cacheControl = "public, max-age=19800, must-revalidate, no-transform")
        keyIdsFor("k1")

        clock.now = TEST_NOW.plusSeconds(19_799)

        assertEquals(listOf("k1"), keyIdsFor("k1"))
        assertEquals(1, downloads.get())
    }

    @Test
    fun `downloads the list again once its max-age has passed`() {
        responses += keyList("k1", cacheControl = "max-age=600")
        responses += keyList("k2")
        keyIdsFor("k1")

        clock.now = TEST_NOW.plusSeconds(600)

        assertEquals(emptyList(), keyIdsFor("k1"), "k1 was rotated out")
        assertEquals(listOf("k2"), keyIdsFor("k2"))
        assertEquals(2, downloads.get())
    }

    @Test
    fun `keeps the keys 5 minutes without max-age and a day at most`() {
        responses += keyList("k1", cacheControl = null)
        responses += keyList("k1", cacheControl = "max-age=999999999")
        responses += keyList("k1")
        keyIdsFor("k1")

        clock.now = TEST_NOW.plus(Duration.ofMinutes(5))
        keyIdsFor("k1")
        clock.now = clock.now.plus(Duration.ofDays(1)).minusSeconds(1)
        keyIdsFor("k1")
        assertEquals(2, downloads.get())

        clock.now = clock.now.plusSeconds(1)
        keyIdsFor("k1")
        assertEquals(3, downloads.get())
    }

    @Test
    fun `downloads the list again for an unknown key, at most once a minute`() {
        responses += keyList("k1")
        responses += keyList("k1", "k2")
        keyIdsFor("k1")

        clock.now = TEST_NOW.plusSeconds(59)
        assertEquals(emptyList(), keyIdsFor("k2"), "too soon after the first download")
        clock.now = TEST_NOW.plusSeconds(60)
        assertEquals(listOf("k2"), keyIdsFor("k2"), "published since")
        clock.now = TEST_NOW.plusSeconds(90)
        assertEquals(emptyList(), keyIdsFor("forged"))
        assertEquals(emptyList(), keyIdsFor("forged-again"))

        assertEquals(2, downloads.get())
    }

    @Test
    fun `downloads the list again for an unknown key at once when the clock went back, without waiting for it to catch up`() {
        responses += keyList("k1")
        responses += keyList("k1", "k2")
        clock.now = TEST_NOW.plus(Duration.ofHours(1))
        keyIdsFor("k1")

        clock.now = TEST_NOW
        assertEquals(listOf("k2"), keyIdsFor("k2"))
        clock.now = TEST_NOW.plusSeconds(59)
        assertEquals(emptyList(), keyIdsFor("forged"), "once a minute again, from the earlier time on")

        assertEquals(2, downloads.get())
    }

    @Test
    fun `matches only a token that names its key`() {
        responses += keyList("k1")

        assertEquals(emptyList(), keyIdsFor(null))
        assertEquals(0, downloads.get())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failedDownloads")
    fun `keeps the known keys when a download fails, and tries again a minute later`(
        failure: String,
        response: () -> KeyListResponse,
    ) {
        responses += keyList("k1", cacheControl = "max-age=60")
        responses += response
        responses += keyList("k2")
        keyIdsFor("k1")

        clock.now = TEST_NOW.plusSeconds(60)
        assertEquals(listOf("k1"), keyIdsFor("k1"), "$failure: the expired keys stay in use")
        clock.now = TEST_NOW.plusSeconds(119)
        assertEquals(listOf("k1"), keyIdsFor("k1"))
        assertEquals(2, downloads.get())

        clock.now = TEST_NOW.plusSeconds(120)
        assertEquals(listOf("k2"), keyIdsFor("k2"))
        assertEquals(3, downloads.get())
    }

    @Test
    fun `cannot verify a token with an unknown key while the list cannot be downloaded`() {
        responses += keyList("k1", cacheControl = "max-age=60")
        responses += { throw ConnectException("Connection refused") }
        responses += keyList("k1", "k2")
        keyIdsFor("k1")
        clock.now = TEST_NOW.plusSeconds(60)
        assertEquals(listOf("k1"), keyIdsFor("k1"), "the download fails, the known key still verifies")

        clock.now = TEST_NOW.plusSeconds(70)
        assertFailsWith<KeySourceException>("Google may have published k2 since") { keyIdsFor("k2") }

        clock.now = TEST_NOW.plusSeconds(120)
        assertEquals(listOf("k2"), keyIdsFor("k2"))
        clock.now = TEST_NOW.plusSeconds(130)
        assertEquals(emptyList(), keyIdsFor("forged"), "the list is current again: an unknown key is refused")
    }

    @Test
    fun `stops trusting expired keys after 7 days without a download`() {
        responses += keyList("k1", cacheControl = "max-age=60")
        repeat(2) { responses += { throw ConnectException("Connection refused") } }
        keyIdsFor("k1")
        val expiry = TEST_NOW.plusSeconds(60)

        clock.now = expiry + GoogleX509JwkSource.MAX_STALENESS - Duration.ofSeconds(1)
        assertEquals(listOf("k1"), keyIdsFor("k1"))
        clock.now = expiry + GoogleX509JwkSource.MAX_STALENESS
        assertFailsWith<KeySourceException> { keyIdsFor("k1") }
    }

    @Test
    fun `checks a token with a known key without waiting for a download in progress`() {
        val downloading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val slowSource =
            GoogleX509JwkSource(
                {
                    if (calls.incrementAndGet() > 1) {
                        downloading.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    }
                    keyList(*(if (calls.get() == 1) arrayOf("k1") else arrayOf("k1", "k2")), cacheControl = "max-age=60").invoke()
                },
                clock,
            )
        keyIdsFor("k1", slowSource)
        clock.now = TEST_NOW.plusSeconds(60)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val newKey = pool.submit<List<String?>> { keyIdsFor("k2", slowSource) }
            assertTrue(downloading.await(5, TimeUnit.SECONDS))
            val start = System.nanoTime()

            assertEquals(listOf("k1"), keyIdsFor("k1", slowSource))
            assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(1), "the expired key served at once")

            release.countDown()
            assertEquals(listOf("k2"), newKey.get(5, TimeUnit.SECONDS))
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `cannot verify without any key, and tries again a minute later`() {
        responses += { throw ConnectException("Connection refused") }
        responses += keyList("k1")

        assertFailsWith<KeySourceException> { keyIdsFor("k1") }
        clock.now = TEST_NOW.plusSeconds(59)
        assertFailsWith<KeySourceException> { keyIdsFor("k1") }
        assertEquals(1, downloads.get())

        clock.now = TEST_NOW.plusSeconds(60)
        assertEquals(listOf("k1"), keyIdsFor("k1"))
    }

    @Test
    fun `skips the unusable entries of a list and keeps the others`() {
        val good = TestFirebase.keyList(listOf("good")).removeSurrounding("{", "}")
        responses += {
            KeyListResponse(
                200,
                """{$good, "garbage": "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----", "number": 42, " ": "x"}""",
                "max-age=3600",
            )
        }

        assertEquals(listOf("good"), keyIdsFor("good"))
        assertTrue(!source.hasKey("garbage") && !source.hasKey("number") && source.hasKey("good"))
    }

    @Test
    fun `downloads once for concurrent requests that find no key`() {
        val release = CountDownLatch(1)
        val slowSource =
            GoogleX509JwkSource(
                {
                    downloads.incrementAndGet()
                    release.await(5, TimeUnit.SECONDS)
                    keyList("k1").invoke()
                },
                clock,
            )
        val pool = Executors.newFixedThreadPool(8)
        try {
            val lookups = (1..8).map { pool.submit<List<String?>> { keyIdsFor("k1", slowSource) } }
            Thread.sleep(100)
            release.countDown()

            lookups.forEach { assertEquals(listOf("k1"), it.get(10, TimeUnit.SECONDS)) }
            assertEquals(1, downloads.get())
        } finally {
            pool.shutdownNow()
        }
    }

    /** The key IDs that the source returns for an RS256 token signed with [keyId], as Nimbus asks for them. */
    private fun keyIdsFor(
        keyId: String?,
        source: GoogleX509JwkSource = this.source,
    ): List<String?> {
        val header = JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build()
        return source.get(JWKSelector(JWKMatcher.forJWSHeader(header)), null).map { it.keyID }
    }

    companion object {
        fun keyList(
            vararg keyIds: String,
            cacheControl: String? = "public, max-age=3600",
        ): () -> KeyListResponse = { KeyListResponse(200, TestFirebase.keyList(keyIds.toList()), cacheControl) }

        private fun body(body: String): () -> KeyListResponse = { KeyListResponse(200, body, "max-age=3600") }

        @JvmStatic
        fun failedDownloads(): List<Arguments> =
            listOf(
                arguments("network error", { throw ConnectException("Connection refused") }),
                arguments("timeout", { throw HttpTimeoutException("request timed out") }),
                arguments("body too large", { throw IOException("body exceeds capacity") }),
                arguments("HTTP 503", { KeyListResponse(503, "Service Unavailable", null) }),
                arguments("HTTP 404", { KeyListResponse(404, "{}", "max-age=3600") }),
                arguments("not JSON", body("<html>Sorry</html>")),
                arguments("empty body", body("")),
                arguments("JSON array", body("""["k2"]""")),
                arguments("empty object", body("{}")),
                arguments("not certificates", body("""{"k2": "not a certificate", "k3": {"pem": "x"}}""")),
                arguments("truncated JSON", body(TestFirebase.keyList(listOf("k2")).dropLast(10))),
            )
    }
}

class CacheControlTest {
    @Test
    fun `reads the max-age directive in seconds`() {
        assertEquals(Duration.ofSeconds(19_800), CacheControl.maxAge("public, max-age=19800, must-revalidate, no-transform"))
        assertEquals(Duration.ofSeconds(60), CacheControl.maxAge("MAX-AGE=60"))
        assertEquals(Duration.ofSeconds(60), CacheControl.maxAge("max-age=\"60\""))
    }

    @Test
    fun `treats no-store and no-cache as a max-age of zero`() {
        assertEquals(Duration.ZERO, CacheControl.maxAge("no-store"))
        assertEquals(Duration.ZERO, CacheControl.maxAge("no-cache, max-age=600"))
    }

    @Test
    fun `has no max-age without a usable directive`() {
        listOf(null, "", "public", "max-age=", "max-age=abc", "max-age=-1", "max-age=99999999999").forEach {
            assertEquals(null, CacheControl.maxAge(it), "$it")
        }
    }
}
