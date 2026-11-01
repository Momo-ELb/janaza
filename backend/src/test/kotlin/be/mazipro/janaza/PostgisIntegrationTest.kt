package be.mazipro.janaza

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/** A content location without any file: the import at startup finds nothing to do. */
const val NO_CONTENT = "classpath:no-content/"

/**
 * Base class for tests that need the full application and a real PostGIS database.
 * Sharing one configuration lets Spring reuse a single context and container across test classes.
 * The clock is fixed at [TEST_NOW], and ID tokens come from the fake Firebase project [TestFirebase].
 *
 * No content is imported at startup ([NO_CONTENT]): the tests of the directory insert their own rows, and those of the
 * import (M2-12) import their cases by hand, then remove them.
 */
@Import(TestcontainersConfiguration::class, FixedClockConfiguration::class)
// Swagger UI is off by default (production); the tests check it as the local stack serves it.
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "springdoc.swagger-ui.enabled=true",
        "janaza.firebase.project-id=${TestFirebase.PROJECT_ID}",
        "janaza.content.location=$NO_CONTENT",
        // The published checklists only, whatever the environment says; a test that serves drafts says so itself.
        "janaza.content.serve-drafts=false",
        // The tests run the passes of the hourly job themselves, at the instants they choose (M2-20 spec, section 2).
        "janaza.retention.scheduling-enabled=false",
    ],
)
@AutoConfigureMockMvc
@Suppress("UtilityClassWithPublicConstructor") // A base class: its subclasses inherit the Spring test configuration.
abstract class PostgisIntegrationTest {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun firebaseKeys(registry: DynamicPropertyRegistry) {
            registry.add("janaza.firebase.public-keys-url") { TestFirebase.keysUrl }
        }
    }
}
