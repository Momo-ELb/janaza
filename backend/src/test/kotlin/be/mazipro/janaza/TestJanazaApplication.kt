package be.mazipro.janaza

import org.springframework.boot.fromApplication
import org.springframework.boot.with

// Runs the backend against a throwaway PostGIS container: ./gradlew bootTestRun
fun main(args: Array<String>) {
    fromApplication<JanazaApplication>().with(TestcontainersConfiguration::class).run(*withDefaultFirebaseProject(args))
}

private const val PROJECT_ID_ARGUMENT = "--janaza.firebase.project-id="

/**
 * [args], with the Firebase project of the local stack when they do not name one: FIREBASE_PROJECT_ID if it is set
 * (environment or infra/.env), else janaza-local, where no real token is valid.
 */
internal fun withDefaultFirebaseProject(args: Array<String>): Array<String> =
    if (args.any { it.startsWith(PROJECT_ID_ARGUMENT) }) {
        args
    } else {
        arrayOf("$PROJECT_ID_ARGUMENT\${FIREBASE_PROJECT_ID:janaza-local}", *args)
    }
