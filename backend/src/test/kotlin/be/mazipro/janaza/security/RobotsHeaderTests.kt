package be.mazipro.janaza.security

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals

/**
 * ADR 0005, point 4 (M2-21 spec, section 9): the API answers `X-Robots-Tag: noindex` on every route, a public one, an
 * admin one, an unknown one, and the refusals of the firewall, which a real servlet container answers.
 */
@Transactional
class RobotsHeaderTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val environment: Environment,
    ) : PostgisIntegrationTest() {
        @Test
        fun `ADR 0005 a public route, an admin route, an unknown route and a refused token all answer noindex`() {
            jdbc.insertAccount(ADMIN_UID, admin = true)
            val admin = TestIdToken(uid = ADMIN_UID).bearer()

            listOf(
                mockMvc.get("/api/v1/announcements") { param("commune", "21004") } to 200,
                mockMvc.get("/api/v1/communes") to 200,
                mockMvc.get("/api/v1/admin/announcements") { header(HttpHeaders.AUTHORIZATION, admin) } to 200,
                mockMvc.get("/api/v1/no-such-route") { header(HttpHeaders.AUTHORIZATION, admin) } to 404,
                mockMvc.get("/api/v1/admin/announcements") to 401,
                mockMvc.get("/api/v1/internal/announcements/AbCdEfGhIj") to 404,
            ).forEach { (result, status) ->
                val response = result.andReturn().response
                assertEquals(status, response.status)
                assertEquals("noindex", response.getHeader(SecurityConfiguration.ROBOTS_HEADER), "$status")
            }
        }

        @Test
        fun `ADR 0005 a request the firewall refuses answers noindex too`() {
            val response =
                HttpClient.newHttpClient().send(
                    HttpRequest
                        .newBuilder(
                            URI("http://localhost:${environment.getRequiredProperty("local.server.port")}/api/v1/communes;x=1"),
                        ).build(),
                    HttpResponse.BodyHandlers.ofString(),
                )

            assertEquals(400, response.statusCode())
            assertEquals(listOf("noindex"), response.headers().allValues(SecurityConfiguration.ROBOTS_HEADER))
        }

        private companion object {
            const val ADMIN_UID = "test-uid-robots-admin"
        }
    }
