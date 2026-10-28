package be.mazipro.janaza.security

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** One download of Google's list of Firebase public keys. */
class KeyListResponse(
    val status: Int,
    val body: String,
    /** The Cache-Control header, which says how long the keys stay valid. */
    val cacheControl: String?,
)

/** Downloads the list of Firebase public keys. */
fun interface KeyListFetcher {
    /** Throws [IOException] when the server cannot be reached in time or sends too large a body. */
    fun fetch(): KeyListResponse
}

/**
 * [KeyListFetcher] over HTTP. A download has [timeout] in total, body included, so a slow or stalled server never holds
 * a request thread for long, and its body is capped at [MAX_BODY_BYTES] (Google's list of four keys is about 7 KB).
 */
class HttpKeyListFetcher(
    private val url: URI,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) : KeyListFetcher,
    AutoCloseable {
    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build()

    override fun fetch(): KeyListResponse {
        val request =
            HttpRequest
                .newBuilder(url)
                .timeout(timeout)
                .header("Accept", "application/json")
                .GET()
                .build()
        val response =
            await(client.sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY_BYTES)))
        return KeyListResponse(
            status = response.statusCode(),
            body = response.body().decodeToString(),
            cacheControl = response.headers().firstValue("Cache-Control").orElse(null),
        )
    }

    override fun close() = client.close()

    /** The result of [download] within the timeout; any failure as an [IOException], after which the download is cancelled. */
    private fun <T> await(download: CompletableFuture<T>): T {
        val failure =
            try {
                return download.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
            } catch (exception: TimeoutException) {
                IOException("no complete response within $timeout", exception)
            } catch (exception: ExecutionException) {
                // Keeps the type of the network error (connection refused, body too large...) for the log.
                exception.cause as? IOException ?: IOException("download failed", exception)
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                IOException("interrupted", exception)
            }
        download.cancel(true)
        throw failure
    }

    companion object {
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(5)
        const val MAX_BODY_BYTES = 64L * 1024
    }
}
