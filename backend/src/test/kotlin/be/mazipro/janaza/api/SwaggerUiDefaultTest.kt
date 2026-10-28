package be.mazipro.janaza.api

import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource
import org.springframework.mock.env.MockEnvironment
import kotlin.test.assertEquals

/** Swagger UI is off unless SPRINGDOC_SWAGGER_UI_ENABLED turns it on (the local stack does). */
class SwaggerUiDefaultTest {
    private fun swaggerUiEnabled(vararg variables: Pair<String, String>): Boolean? {
        val environment = MockEnvironment()
        variables.forEach { (name, value) -> environment.setProperty(name, value) }
        YamlPropertySourceLoader()
            .load("application", ClassPathResource("application.yaml"))
            .forEach { environment.propertySources.addLast(it) }
        return environment.getProperty("springdoc.swagger-ui.enabled", Boolean::class.java)
    }

    @Test
    fun `is off when the variable is not set, as in production`() {
        assertEquals(false, swaggerUiEnabled())
    }

    @Test
    fun `is on when the variable says so`() {
        assertEquals(true, swaggerUiEnabled("SPRINGDOC_SWAGGER_UI_ENABLED" to "true"))
    }
}
