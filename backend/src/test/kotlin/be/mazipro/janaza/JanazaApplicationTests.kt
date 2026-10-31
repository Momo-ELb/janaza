package be.mazipro.janaza

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The application starts on PostGIS with its migrations, and answers the health checks of Compose and of the deployment. */
class JanazaApplicationTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val environment: Environment,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        @Test
        fun `flyway migrations leave PostGIS available`() {
            val version = jdbc.queryForObject("select postgis_lib_version()", String::class.java)
            val migrations =
                jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank", String::class.java)

            assertTrue(version.orEmpty().startsWith("3."), "unexpected PostGIS version: $version")
            // V8 (communes outside the Region, sprint 3) is delivered in parallel: the lead renumbers before the merge.
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "9"), migrations)
        }

        @Test
        fun `limits the size and depth of the JSON the API parses`() {
            val constraints = jsonMapper.tokenStreamFactory().streamReadConstraints()

            assertEquals(1_048_576, constraints.maxDocumentLength)
            assertEquals(65_536, constraints.maxStringLength)
            assertEquals(64, constraints.maxNestingDepth)
        }

        @Test
        fun `health endpoint reports UP`() {
            listOf("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness").forEach { path ->
                val response = get(path)

                assertEquals(200, response.statusCode(), path)
                assertTrue(response.body().contains("\"status\":\"UP\""), "$path: ${response.body()}")
            }
        }

        @Test
        fun `exposes no other actuator endpoint`() {
            listOf("/actuator/env", "/actuator/info", "/actuator/metrics", "/actuator/beans").forEach { path ->
                // M2-15: deny by default, a route that is not public needs a token, then does not exist.
                assertEquals(401, get(path).statusCode(), path)
                assertEquals(404, get(path, TestIdToken().signed()).statusCode(), path)
            }
        }

        @Test
        fun `computes instants in UTC and date rules in Brussels time`() {
            assertEquals(ZoneOffset.UTC, TimeConfiguration().clock().zone)
            assertEquals("Europe/Brussels", BRUSSELS.id)
        }

        private fun get(
            path: String,
            token: String? = null,
        ): HttpResponse<String> {
            val port = environment.getRequiredProperty("local.server.port")
            val request =
                HttpRequest
                    .newBuilder(URI("http://localhost:$port$path"))
                    .apply { token?.let { header("Authorization", "Bearer $it") } }
                    .build()
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        }
    }
