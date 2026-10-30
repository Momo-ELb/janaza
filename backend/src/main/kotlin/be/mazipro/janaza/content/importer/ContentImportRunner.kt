package be.mazipro.janaza.content.importer

import be.mazipro.janaza.api.describeSafely
import be.mazipro.janaza.content.ContentProperties
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component

/**
 * Imports the content at startup (ADR 0006, point 6; M2-12 spec, section 3). Spring Boot moves the readiness probe to
 * UP only after the runners: Compose's healthcheck waits for the end of the import.
 *
 * The backend starts whatever happens to the import (ADR 0006, amendment of 2026-10-29): rejected content keeps the
 * previous one, and an unexpected failure is logged without any value (ADR 0003, point 1). Neither is a reason to stop
 * the hourly purge or the broadcast of announcements.
 */
@Component
class ContentImportRunner(
    private val importer: ContentImporter,
    private val properties: ContentProperties,
) : ApplicationRunner {
    // The import must never stop the backend: any failure is logged, and the previous content stays.
    @Suppress("TooGenericExceptionCaught")
    override fun run(args: ApplicationArguments) {
        if (properties.gitCommitIgnored) log.warn("GIT_COMMIT is not a git commit (7 to 40 hexadecimal digits): the import records none")
        try {
            importer.importContent(readContent(properties.location), properties.gitCommit, properties.allowWithdrawAllChecklists)
        } catch (exception: Exception) {
            log.error("Content import failed, previous content kept: {}", describeSafely(exception))
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(ContentImportRunner::class.java)
    }
}
