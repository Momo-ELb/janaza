package be.mazipro.janaza.security

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The roles are read in the database on every request, never from the token (ADR 0003, point 3; M2-15 spec, sections 4
 * and 8): a custom claim opens nothing, and a right removed in the database takes effect at the next request with the same
 * token. Every test is rolled back.
 */
@Transactional
@ExtendWith(OutputCaptureExtension::class)
class RolesFromDatabaseTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
    ) : PostgisIntegrationTest() {
        @Test
        fun `N7 ADR 0003 a token that claims the admin role opens no admin route`() {
            jdbc.insertAccount(UID)
            listOf(
                mapOf("admin" to true),
                mapOf("role" to "ADMIN"),
                mapOf("roles" to listOf("ADMIN", "PUBLISHER")),
                mapOf("is_admin" to true, "isAdmin" to true),
            ).forEach { claims ->
                val token = TestIdToken(uid = UID, extraClaims = claims).bearer()
                mockMvc.get(ADMIN_ROUTE) { header(HttpHeaders.AUTHORIZATION, token) }.andExpect { forbidden() }
                mockMvc.get(PUBLISHER_ROUTE) { header(HttpHeaders.AUTHORIZATION, token) }.andExpect { forbidden() }
            }
        }

        @Test
        fun `N7 an admin route checks is_admin without creating an account`() {
            mockMvc.get(ADMIN_ROUTE) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer()) }.andExpect { forbidden() }

            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account WHERE firebase_uid = ?", Int::class.java, UID))
        }

        @Test
        fun `ADR 0003 is_admin removed in the database closes the admin routes at the next request, with the same token`() {
            val id = jdbc.insertAccount(UID, admin = true)
            val token = TestIdToken(uid = UID).bearer()
            mockMvc.get(ADMIN_ROUTE) { header(HttpHeaders.AUTHORIZATION, token) }.andExpect { status { isOk() } }

            jdbc.update("UPDATE account SET is_admin = false WHERE id = ?", id)

            mockMvc.get(ADMIN_ROUTE) { header(HttpHeaders.AUTHORIZATION, token) }.andExpect { forbidden() }
            mockMvc
                .post(ADMIN_ROUTE) {
                    header(HttpHeaders.AUTHORIZATION, token)
                    contentType = MediaType.APPLICATION_JSON
                    content = "{}"
                }.andExpect { forbidden() }
        }

        @Test
        fun `ADR 0003 E1 an active publisher opens the publisher routes, until its revocation, with the same token`() {
            val account = jdbc.insertAccount(UID)
            val publisher = jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée du portail"), accountId = account)
            val token = TestIdToken(uid = UID).bearer()
            // Past the authorization, no publisher route exists yet (M2-16): the 404 of an unknown route.
            publisherRoute(token).andExpect { status { isNotFound() } }

            jdbc.update("UPDATE publisher SET revoked_at = ? WHERE id = ?", Timestamp.from(TEST_NOW), publisher)

            publisherRoute(token).andExpect { forbidden() }
        }

        @Test
        fun `E1 a publisher row that is not active opens nothing`() {
            val account = jdbc.insertAccount(UID)
            listOf(
                jdbc.insertPublisher(
                    jdbc.insertOrganization("Fictif Mosquée échue"),
                    accountId = account,
                    verifiedAt = TEST_NOW.minus(Duration.ofDays(365)),
                ),
                jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée purgée"), accountId = account, purgedAt = TEST_NOW),
                jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée retirée", withdrawn = true), accountId = account),
                // Invited, not linked yet.
                jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée invitée")),
            )

            publisherRoute(TestIdToken(uid = UID).bearer()).andExpect { forbidden() }
        }

        @Test
        fun `N7 a publisher is no admin, and an admin is no publisher`() {
            val account = jdbc.insertAccount(UID)
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée du portail"), accountId = account)
            jdbc.insertAccount("test-uid-admin-only", admin = true)

            mockMvc.get(ADMIN_ROUTE) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer()) }.andExpect { forbidden() }
            publisherRoute(TestIdToken(uid = "test-uid-admin-only").bearer()).andExpect { forbidden() }
        }

        @Test
        fun `N16 logs a refused role without the UID nor the route`(output: CapturedOutput) {
            mockMvc.get(ADMIN_ROUTE) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer()) }.andExpect { forbidden() }

            assertTrue("Security event: access denied, the account does not hold the role of the route" in output.out)
            assertFalse(UID in output.out)
        }

        private fun publisherRoute(token: String): ResultActionsDsl =
            mockMvc.get(PUBLISHER_ROUTE) { header(HttpHeaders.AUTHORIZATION, token) }

        private fun MockMvcResultMatchersDsl.forbidden() {
            status { isForbidden() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            jsonPath("$.type") { value("/problems/forbidden") }
            jsonPath("$.title") { value("Forbidden") }
            jsonPath("$.status") { value(403) }
            jsonPath("$.detail") { value("Your account does not have access to this resource") }
            header { doesNotExist(HttpHeaders.WWW_AUTHENTICATE) }
            header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
        }

        private companion object {
            const val UID = "test-uid-roles"
            const val ADMIN_ROUTE = "/api/v1/admin/publishers"
            const val PUBLISHER_ROUTE = "/api/v1/publisher/announcements"
        }
    }
