package be.mazipro.janaza.security

import be.mazipro.janaza.TestFirebase
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The HTTP download of the key list, against a local server. */
class HttpKeyListFetcherTest {
    private var handler: (HttpExchange) -> Unit = { it.respond(200, TestFirebase.keyList()) }
    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/certs") { exchange -> handler(exchange) }
            start()
        }
    private val url = URI("http://127.0.0.1:${server.address.port}/certs")
    private val fetcher = HttpKeyListFetcher(url, timeout = Duration.ofMillis(500))

    @AfterEach
    fun stop() {
        fetcher.close()
        server.stop(0)
    }

    @Test
    fun `returns the status, the body and the Cache-Control header`() {
        handler = { it.respond(200, TestFirebase.keyList(), "public, max-age=19800, must-revalidate, no-transform") }

        val response = fetcher.fetch()

        assertEquals(200, response.status)
        assertEquals(TestFirebase.keyList(), response.body)
        assertEquals("public, max-age=19800, must-revalidate, no-transform", response.cacheControl)
    }

    @Test
    fun `returns the other statuses as they are, without following redirects`() {
        handler = { it.respond(503, "unavailable") }
        assertEquals(503, fetcher.fetch().status)

        handler = { exchange ->
            exchange.responseHeaders.add("Location", "https://attacker.example/keys")
            exchange.respond(302, "")
        }
        assertEquals(302, fetcher.fetch().status)
    }

    @Test
    fun `refuses a body larger than 64 KiB`() {
        handler = { it.respond(200, "x".repeat(HttpKeyListFetcher.MAX_BODY_BYTES.toInt() + 1)) }

        assertFailsWith<IOException> { fetcher.fetch() }
    }

    @Test
    fun `gives up on a server that does not answer in time`() {
        handler = {
            Thread.sleep(3_000)
            it.respond(200, TestFirebase.keyList())
        }
        val start = System.nanoTime()

        assertFailsWith<IOException> { fetcher.fetch() }
        assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(2))
    }

    @Test
    fun `gives up on a body that never ends`() {
        handler = { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write("{".toByteArray())
            exchange.responseBody.flush()
            Thread.sleep(3_000)
            exchange.close()
        }

        assertFailsWith<IOException> { fetcher.fetch() }
    }

    @Test
    fun `reports an unreachable server as an IOException`() {
        server.stop(0)

        assertFailsWith<IOException> { fetcher.fetch() }
    }

    private fun HttpExchange.respond(
        status: Int,
        body: String,
        cacheControl: String? = null,
    ) {
        val bytes = body.toByteArray()
        cacheControl?.let { responseHeaders.add("Cache-Control", it) }
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
