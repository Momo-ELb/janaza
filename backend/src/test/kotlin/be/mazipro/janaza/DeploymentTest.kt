package be.mazipro.janaza

import be.mazipro.janaza.security.FirebaseProperties
import org.flywaydb.core.api.configuration.FluentConfiguration
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * JANAZA_ENVIRONMENT (M2-16 spec, section 3.1; privacy review of the sprint 3 specs, P4): required, tied to an exact
 * Firebase project in production and staging, and to the host of JANAZA_PUBLIC_BASE_URL; the startup is refused otherwise.
 */
class DeploymentTest {
    @Test
    fun `P4 refuses to start without JANAZA_ENVIRONMENT`() {
        val failure = assertFailsWith<IllegalArgumentException> { Deployment.check(null, "janaza-test", LOCAL_URL) }

        assertEquals("janaza.environment (JANAZA_ENVIRONMENT) is required: one of local, test, e2e, staging, production", failure.message)
    }

    @ParameterizedTest(name = "{0} with the Firebase project {1}")
    @CsvSource(
        "PRODUCTION, janaza-test",
        "PRODUCTION, janaza-staging",
        "STAGING, janaza-prod",
        "STAGING, janaza-test",
        "LOCAL, janaza-prod",
        "TEST, janaza-prod",
        "E2E, janaza-staging",
    )
    fun `P4 ties production and staging to their exact project, and refuses the production project elsewhere`(
        environment: JanazaEnvironment,
        project: String,
    ) {
        val url = if (environment.isLocal) LOCAL_URL else PUBLIC_URL

        val failure = assertFailsWith<IllegalArgumentException> { Deployment.check(environment, project, url) }

        assertTrue("requires the Firebase project (FIREBASE_PROJECT_ID)" in failure.message.orEmpty(), failure.message)
    }

    @ParameterizedTest(name = "{0} at {1}")
    @CsvSource(
        "E2E, https://janaza.invalid",
        "LOCAL, http://janaza.invalid",
        "TEST, https://localhost.invalid",
        "PRODUCTION, http://localhost:4321",
        "PRODUCTION, https://127.0.0.1",
        "PRODUCTION, http://janaza.invalid",
        "STAGING, https://LOCALHOST",
    )
    fun `P4 ties the local environments to localhost, staging and production to https on a public host`(
        environment: JanazaEnvironment,
        url: String,
    ) {
        val project =
            when (environment) {
                JanazaEnvironment.PRODUCTION -> FirebaseProperties.PRODUCTION_PROJECT_ID
                JanazaEnvironment.STAGING -> FirebaseProperties.STAGING_PROJECT_ID
                else -> "janaza-e2e"
            }

        val failure = assertFailsWith<IllegalArgumentException> { Deployment.check(environment, project, url) }

        assertTrue("janaza.public-base-url (JANAZA_PUBLIC_BASE_URL) must" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `M2-17 requires an absolute http(s) public address without path, query, fragment nor user`() {
        listOf(
            null,
            "",
            "localhost:4321",
            "ftp://localhost",
            "http://localhost:4321/pages",
            "http://localhost?x=1",
            "http://localhost#x",
            "http://user@localhost",
            "http://local host",
        ).forEach { url ->
            val failure = assertFailsWith<IllegalArgumentException>(url) { Deployment.check(JanazaEnvironment.TEST, "janaza-test", url) }
            assertTrue("is required" in failure.message.orEmpty(), failure.message)
        }
    }

    @Test
    fun `P4 accepts each environment with its project and its address, and builds the links of the public pages`() {
        val local = Deployment.check(JanazaEnvironment.LOCAL, "janaza-local", "http://localhost:4321/")
        assertEquals("http://localhost:4321/AbCdEfGhIj", local.announcementUrl("AbCdEfGhIj"))
        assertEquals("http://localhost:4321/retrait/UUUUUUUUUUUUUUUUUUUUUU", local.withdrawalUrl("UUUUUUUUUUUUUUUUUUUUUU"))
        assertEquals("Deployment(environment=local, publicBaseUrl=http://localhost:4321)", local.toString())
        assertEquals(JanazaEnvironment.E2E, Deployment.check(JanazaEnvironment.E2E, "janaza-e2e", "http://127.0.0.1:4321").environment)
        assertEquals(JanazaEnvironment.TEST, Deployment.check(JanazaEnvironment.TEST, "janaza-test", "https://localhost").environment)
        assertEquals(
            "https://janaza.invalid",
            Deployment.check(JanazaEnvironment.STAGING, FirebaseProperties.STAGING_PROJECT_ID, "https://janaza.invalid").publicBaseUrl,
        )
        assertEquals(
            "https://janaza.invalid/AbCdEfGhIj",
            Deployment
                .check(
                    JanazaEnvironment.PRODUCTION,
                    FirebaseProperties.PRODUCTION_PROJECT_ID,
                    PUBLIC_URL,
                ).announcementUrl("AbCdEfGhIj"),
        )
    }

    @Test
    fun `P4 the projects of production and staging are distinct, and neither is a test project`() {
        assertFalse(FirebaseProperties.PRODUCTION_PROJECT_ID == FirebaseProperties.STAGING_PROJECT_ID)
        assertFalse(FirebaseProperties.PRODUCTION_PROJECT_ID in FirebaseProperties.TEST_PROJECT_IDS)
        assertFalse(FirebaseProperties.STAGING_PROJECT_ID in FirebaseProperties.TEST_PROJECT_IDS)
        listOf(FirebaseProperties.PRODUCTION_PROJECT_ID, FirebaseProperties.STAGING_PROJECT_ID).forEach {
            assertTrue(Regex(FirebaseProperties.PROJECT_ID_PATTERN).matches(it), it)
        }
    }

    @Test
    fun `M2-16 adds db-nonprod to the Flyway locations in every environment but production`() {
        JanazaEnvironment.entries.forEach { environment ->
            val configuration = FluentConfiguration().locations("classpath:db/migration")

            NonProductionNameGuard(environment).customize(configuration)

            val locations = configuration.locations.map { it.descriptor }
            val expected =
                if (environment ==
                    JanazaEnvironment.PRODUCTION
                ) {
                    listOf("classpath:db/migration")
                } else {
                    listOf("classpath:db/migration", "classpath:db/nonprod")
                }
            assertEquals(expected, locations, environment.value)
        }
    }

    @Test
    fun `P4 the application does not start without JANAZA_ENVIRONMENT, nor with a mismatched one`() {
        val runner =
            ApplicationContextRunner()
                .withUserConfiguration(DeploymentConfiguration::class.java, FirebaseConfiguration::class.java)
                .withPropertyValues(
                    "janaza.firebase.public-keys-url=${FirebaseProperties.GOOGLE_PUBLIC_KEYS_URL}",
                    "janaza.public-base-url=$LOCAL_URL",
                )

        runner.withPropertyValues("janaza.firebase.project-id=janaza-local", "janaza.environment=").run { context ->
            assertTrue("JANAZA_ENVIRONMENT" in messages(assertNotNull(context.startupFailure)))
        }
        runner.withPropertyValues("janaza.firebase.project-id=janaza-local", "janaza.environment=prod").run { context ->
            assertTrue("janaza.environment" in messages(assertNotNull(context.startupFailure)))
        }
        runner.withPropertyValues("janaza.firebase.project-id=janaza-prod", "janaza.environment=local").run { context ->
            assertTrue("FIREBASE_PROJECT_ID" in messages(assertNotNull(context.startupFailure)))
        }
        runner.withPropertyValues("janaza.firebase.project-id=janaza-local", "janaza.environment=local").run { context ->
            assertEquals(JanazaEnvironment.LOCAL, context.getBean(Deployment::class.java).environment)
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.boot.context.properties.EnableConfigurationProperties(FirebaseProperties::class)
    class FirebaseConfiguration

    private fun messages(failure: Throwable): String = generateSequence(failure) { it.cause }.joinToString(" / ") { it.message.orEmpty() }

    private companion object {
        const val LOCAL_URL = "http://localhost:4321"
        const val PUBLIC_URL = "https://janaza.invalid"
    }
}
