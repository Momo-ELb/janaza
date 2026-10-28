package be.mazipro.janaza

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * Base class for tests that need the full application and a real PostGIS database.
 * Sharing one configuration lets Spring reuse a single context and container across test classes.
 * The clock is fixed at [TEST_NOW], and ID tokens come from the fake Firebase project [TestFirebase].
 */
@Import(TestcontainersConfiguration::class, FixedClockConfiguration::class)
// Swagger UI is off by default (production); the tests check it as the local stack serves it.
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "springdoc.swagger-ui.enabled=true",
        "janaza.firebase.project-id=${TestFirebase.PROJECT_ID}",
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
