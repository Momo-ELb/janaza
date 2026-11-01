package be.mazipro.janaza

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** ./gradlew bootTestRun: the settings default to the local stack's, unless the caller names them. */
class TestJanazaApplicationTest {
    @Test
    fun `keeps the settings the caller passes`() {
        val args =
            arrayOf(
                "--debug",
                "--janaza.firebase.project-id=x",
                "--janaza.environment=local",
                "--janaza.public-base-url=http://localhost:1",
            )

        assertEquals(args.toList(), withLocalDefaults(args).toList())
    }

    @Test
    fun `defaults to the environment variables, else to the local stack's project, environment and public address`() {
        assertEquals(
            listOf(
                "--janaza.firebase.project-id=\${FIREBASE_PROJECT_ID:janaza-local}",
                "--janaza.environment=\${JANAZA_ENVIRONMENT:local}",
                "--janaza.public-base-url=\${JANAZA_PUBLIC_BASE_URL:http://localhost:4321}",
                "--debug",
            ),
            withLocalDefaults(arrayOf("--debug")).toList(),
        )
    }

    @Test
    fun `M2-16 adds only the settings the caller leaves out`() {
        assertEquals(
            listOf(
                "--janaza.environment=\${JANAZA_ENVIRONMENT:local}",
                "--janaza.firebase.project-id=x",
                "--janaza.public-base-url=http://a",
            ),
            withLocalDefaults(arrayOf("--janaza.firebase.project-id=x", "--janaza.public-base-url=http://a")).toList(),
        )
    }
}
