package be.mazipro.janaza.shared.data.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest

private const val REQUEST_TIMEOUT_MS = 15_000L
private const val CONNECT_TIMEOUT_MS = 10_000L

/**
 * HTTP client of the app (M3-01 placeholder: no call is made yet).
 *
 * - No Logging plugin: a log line could hold a name, an email or a token (N16).
 * - No default Authorization header: anonymous calls (POST /reports, public reads) never carry the Firebase token.
 *   Authenticated calls will add it per request.
 */
fun createHttpClient(
    engine: HttpClientEngine,
    config: ApiConfig,
): HttpClient =
    HttpClient(engine) {
        expectSuccess = true
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MS
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
        }
        defaultRequest {
            url(config.baseUrl)
        }
    }
