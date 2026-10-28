package be.mazipro.janaza.security

import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The backend does not start without a valid Firebase project (StageKamp M1-08 spec, section 1). */
class FirebasePropertiesTest {
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(FirebaseProperties::class)
    class FirebasePropertiesConfiguration

    private val runner =
        ApplicationContextRunner()
            .withUserConfiguration(FirebasePropertiesConfiguration::class.java)
            .withPropertyValues("janaza.firebase.public-keys-url=$GOOGLE_KEYS")

    @Test
    fun `binds the project and the key list`() {
        runner.withPropertyValues("janaza.firebase.project-id=janaza-local").run { context ->
            assertNull(context.startupFailure)
            val properties = context.getBean(FirebaseProperties::class.java)
            assertEquals("janaza-local", properties.projectId)
            assertEquals("https://securetoken.google.com/janaza-local", properties.issuer)
            assertEquals(URI(GOOGLE_KEYS), properties.publicKeysUrl)
        }
    }

    @Test
    fun `refuses to start without a Firebase project`() {
        assertStartupFails()
        // application.yaml maps an unset FIREBASE_PROJECT_ID to an empty value.
        assertStartupFails("janaza.firebase.project-id=")
        assertStartupFails("janaza.firebase.project-id=   ")
    }

    @Test
    fun `refuses to start with something else than a Firebase project ID`() {
        listOf("Janaza", "janaza be", "short", "https://securetoken.google.com/janaza", "janaza-").forEach {
            assertStartupFails("janaza.firebase.project-id=$it")
        }
    }

    @Test
    fun `accepts another key list for the test projects only`() {
        listOf("janaza-local", "janaza-test", "janaza-e2e").forEach { project ->
            runner
                .withPropertyValues(
                    "janaza.firebase.project-id=$project",
                    "janaza.firebase.public-keys-url=http://firebase-keys:8080/certs",
                ).run { assertNull(it.startupFailure, project) }
        }
        listOf("https://keys.example.test/certs", "https://www.googleapis.com/robot/v1/metadata/x509/other").forEach {
            assertStartupFails("janaza.firebase.project-id=janaza-prod", "janaza.firebase.public-keys-url=$it")
        }
        runner.withPropertyValues("janaza.firebase.project-id=janaza-prod").run { assertNull(it.startupFailure) }
    }

    @Test
    fun `requires https for Google's key list`() {
        listOf("janaza-prod", "janaza-e2e").forEach {
            assertStartupFails(
                "janaza.firebase.project-id=$it",
                "janaza.firebase.public-keys-url=${GOOGLE_KEYS.replace("https:", "http:")}",
            )
        }
    }

    @Test
    fun `refuses to start with a key list URL that is not http(s)`() {
        listOf("file:///etc/passwd", "keys.json", "ftp://example.test/keys").forEach {
            assertStartupFails("janaza.firebase.project-id=janaza-local", "janaza.firebase.public-keys-url=$it")
        }
    }

    private fun assertStartupFails(vararg properties: String) {
        runner.withPropertyValues(*properties).run { context ->
            val failure = assertNotNull(context.startupFailure, properties.joinToString())
            val messages = generateSequence<Throwable>(failure) { it.cause }.joinToString(" / ") { it.message.orEmpty() }
            assertTrue("janaza.firebase" in messages, messages)
        }
    }

    private companion object {
        const val GOOGLE_KEYS = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"
    }
}
