package be.mazipro.janaza

import org.springframework.boot.fromApplication
import org.springframework.boot.with

// Runs the backend against a throwaway PostGIS container: ./gradlew bootTestRun
fun main(args: Array<String>) {
    fromApplication<JanazaApplication>().with(TestcontainersConfiguration::class).run(*withLocalDefaults(args))
}

/**
 * The settings of the local stack, each from the environment (or infra/.env) when it is set there: the Firebase project
 * janaza-local, where no real token is valid, the environment `local` and the public pages on localhost (M2-16).
 */
private val LOCAL_DEFAULTS =
    linkedMapOf(
        "--janaza.firebase.project-id=" to "\${FIREBASE_PROJECT_ID:janaza-local}",
        "--janaza.environment=" to "\${JANAZA_ENVIRONMENT:local}",
        "--janaza.public-base-url=" to "\${JANAZA_PUBLIC_BASE_URL:http://localhost:4321}",
    )

/** [args], with the settings of the local stack that they do not name. */
internal fun withLocalDefaults(args: Array<String>): Array<String> =
    (LOCAL_DEFAULTS.filterKeys { argument -> args.none { it.startsWith(argument) } }.map { (argument, value) -> argument + value } + args)
        .toTypedArray()
