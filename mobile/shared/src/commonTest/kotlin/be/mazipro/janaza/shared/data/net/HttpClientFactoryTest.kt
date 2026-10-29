package be.mazipro.janaza.shared.data.net

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class HttpClientFactoryTest {
    private val config = ApiConfig("https://api.janaza.invalid/api/v1/")

    @Test
    fun `relative paths resolve under the API base URL`() =
        runTest {
            val engine = MockEngine { respondOk() }
            val client = createHttpClient(engine, config)

            client.get("cemeteries")

            assertEquals(
                "https://api.janaza.invalid/api/v1/cemeteries",
                engine.requestHistory
                    .single()
                    .url
                    .toString(),
            )
        }

    @Test
    fun `anonymous calls carry no Authorization header`() =
        runTest {
            val engine = MockEngine { respondOk() }
            val client = createHttpClient(engine, config)

            client.get("reports")

            assertNull(engine.requestHistory.single().headers[HttpHeaders.Authorization])
        }

    @Test
    fun `the API is reached over HTTPS under api v1 only`() {
        assertFailsWith<IllegalArgumentException> { ApiConfig("http://api.janaza.invalid/api/v1/") }
        assertFailsWith<IllegalArgumentException> { ApiConfig("https://api.janaza.invalid/") }
    }
}
