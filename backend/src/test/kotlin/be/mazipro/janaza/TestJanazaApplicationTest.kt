package be.mazipro.janaza

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** ./gradlew bootTestRun: the Firebase project defaults to the local stack's, unless the caller names one. */
class TestJanazaApplicationTest {
    @Test
    fun `keeps the Firebase project the caller passes`() {
        val args = arrayOf("--debug", "--janaza.firebase.project-id=x")

        assertEquals(args.toList(), withDefaultFirebaseProject(args).toList())
    }

    @Test
    fun `defaults to FIREBASE_PROJECT_ID, else to the local stack's project`() {
        assertEquals(
            listOf("--janaza.firebase.project-id=\${FIREBASE_PROJECT_ID:janaza-local}", "--debug"),
            withDefaultFirebaseProject(arrayOf("--debug")).toList(),
        )
    }
}
