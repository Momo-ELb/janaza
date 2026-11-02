package be.mazipro.janaza

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A night of incident starts the backend with LOGGING_LEVEL_ROOT=TRACE (application.yaml): the binding of the properties,
 * the creation of the beans, Hikari, Flyway and its afterMigrate callback (the non-production guard of the names), the
 * import of the content and the condition report all log at startup. None of them writes the internal token nor the
 * password of the database (privacy review of M2-23, M5; N16). The backend holds no Firebase secret: a project id and the
 * address of Google's public certificates, both public.
 */
@ExtendWith(OutputCaptureExtension::class)
class StartupLogsTests {
    @Test
    fun `M5 N16 started at root TRACE, the backend logs neither the internal token nor the database password`(output: CapturedOutput) {
        val logging = LoggingSystem.get(javaClass.classLoader)
        val rootLevel: LogLevel? = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.configuredLevel
        val database =
            PostgreSQLContainer(DockerImageName.parse(TestcontainersConfiguration.POSTGIS_IMAGE).asCompatibleSubstituteFor("postgres"))
                .withPassword(DATABASE_PASSWORD)
        database.use {
            it.start()
            // Testcontainers' own lines come before: only the output of the backend is read.
            val start = output.toString().length
            try {
                SpringApplicationBuilder(JanazaApplication::class.java)
                    .run(
                        "--logging.level.root=TRACE",
                        "--server.port=0",
                        "--spring.datasource.url=${it.jdbcUrl}",
                        "--spring.datasource.username=${it.username}",
                        "--spring.datasource.password=$DATABASE_PASSWORD",
                        "--janaza.internal-token=$INTERNAL_TOKEN",
                        "--janaza.firebase.project-id=${TestFirebase.PROJECT_ID}",
                        "--janaza.content.location=$NO_CONTENT",
                        "--janaza.retention.scheduling-enabled=false",
                    ).use { context -> assertTrue(context.isRunning) }
            } finally {
                logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
            }
            val startup = output.toString().substring(start)

            // The test means something only if TRACE lines were written, the afterMigrate callback included.
            assertTrue(startup.lines().any { " TRACE " in it }, "no TRACE line: the root level did not change")
            assertTrue("afterMigrate" in startup, "the callback of Flyway did not run")
            assertEquals(emptyList(), startup.lines().filter { INTERNAL_TOKEN in it || DATABASE_PASSWORD in it })
        }
    }

    private companion object {
        /** 32 visible ASCII characters at least, as the backend requires. */
        const val INTERNAL_TOKEN = "Fictif-jeton-interne-marque-0123456789"
        const val DATABASE_PASSWORD = "Fictif-mot-de-passe-marque-0123"
    }
}
