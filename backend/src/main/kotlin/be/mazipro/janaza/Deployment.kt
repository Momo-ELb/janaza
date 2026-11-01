package be.mazipro.janaza

import be.mazipro.janaza.security.FirebaseProperties
import org.flywaydb.core.api.Location
import org.flywaydb.core.api.configuration.FluentConfiguration
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Where the backend runs (JANAZA_ENVIRONMENT; M2-16 spec, section 3.1): required, without a default, so that a forgotten
 * value shows at the deployment and not at the first named announcement. Written in lower case: `local`, `test`, `e2e`,
 * `staging` or `production`.
 */
enum class JanazaEnvironment {
    LOCAL,
    TEST,
    E2E,
    STAGING,
    PRODUCTION,
    ;

    /** The value of JANAZA_ENVIRONMENT. */
    val value: String get() = name.lowercase(Locale.ROOT)

    /** A developer's machine or CI: no real user, a test Firebase project and a public address on localhost. */
    val isLocal: Boolean get() = this == LOCAL || this == TEST || this == E2E
}

/**
 * The deployment settings as written: JANAZA_ENVIRONMENT, and JANAZA_PUBLIC_BASE_URL, the address of the public pages
 * (Astro) that the short links and the withdrawal links point to. Both are checked by [Deployment.check].
 */
@ConfigurationProperties("janaza")
data class DeploymentProperties(
    val environment: JanazaEnvironment? = null,
    val publicBaseUrl: String? = null,
)

/**
 * The deployment, consistent with its Firebase project and its public address (privacy review of the sprint 3 specs,
 * P4): a production can never start labelled staging, nor a staging labelled production, and a host that serves a public
 * address can never be `local`, `test` or `e2e` (the driven clock of the e2e stack, M2-20).
 */
class Deployment private constructor(
    val environment: JanazaEnvironment,
    /** The public address without a trailing slash: `https://janaza.be`, `http://localhost:4321`. */
    val publicBaseUrl: String,
) {
    /** The public page of an announcement, by its short id (ADR 0005, point 2). */
    fun announcementUrl(shortId: String): String = "$publicBaseUrl/$shortId"

    /** The family's withdrawal link (C6, R7): shown once to the publisher, never logged. */
    fun withdrawalUrl(token: String): String = "$publicBaseUrl/retrait/$token"

    override fun toString(): String = "Deployment(environment=${environment.value}, publicBaseUrl=$publicBaseUrl)"

    companion object {
        private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1")

        /**
         * The deployment of [environment], or the reason it cannot start: the environment is required; production and
         * staging each require their exact Firebase project, and the local environments a test project, so that the
         * production project is refused anywhere else; the local environments require a public address on localhost,
         * staging and production an https address on another host.
         */
        fun check(
            environment: JanazaEnvironment?,
            firebaseProjectId: String,
            publicBaseUrl: String?,
        ): Deployment {
            requireNotNull(environment) {
                "janaza.environment (JANAZA_ENVIRONMENT) is required: one of ${JanazaEnvironment.entries.joinToString { it.value }}"
            }
            val project =
                when (environment) {
                    JanazaEnvironment.PRODUCTION -> setOf(FirebaseProperties.PRODUCTION_PROJECT_ID)
                    JanazaEnvironment.STAGING -> setOf(FirebaseProperties.STAGING_PROJECT_ID)
                    else -> FirebaseProperties.TEST_PROJECT_IDS
                }
            require(firebaseProjectId in project) {
                "janaza.environment (JANAZA_ENVIRONMENT) ${environment.value} requires the Firebase project " +
                    "(FIREBASE_PROJECT_ID) ${project.joinToString(" or ")}"
            }
            val url = baseUrl(publicBaseUrl)
            requireNotNull(url) {
                "janaza.public-base-url (JANAZA_PUBLIC_BASE_URL) is required: an absolute http(s) URL without path, query " +
                    "or fragment"
            }
            val local = url.host.lowercase(Locale.ROOT) in LOCAL_HOSTS
            if (environment.isLocal) {
                require(local) {
                    "janaza.public-base-url (JANAZA_PUBLIC_BASE_URL) must be on localhost or 127.0.0.1 in ${environment.value}"
                }
            } else {
                require(url.scheme == "https" && !local) {
                    "janaza.public-base-url (JANAZA_PUBLIC_BASE_URL) must be an https URL on a public host in ${environment.value}"
                }
            }
            return Deployment(environment, url.toString().removeSuffix("/"))
        }

        /** [text] as an absolute http(s) URL with a host and nothing after it but a slash, or null. */
        private fun baseUrl(text: String?): URI? {
            val url =
                try {
                    URI(text.orEmpty())
                } catch (_: URISyntaxException) {
                    return null
                }
            val bare = url.rawUserInfo == null && url.rawQuery == null && url.rawFragment == null && url.rawPath.orEmpty() in setOf("", "/")
            return url.takeIf { it.scheme in setOf("http", "https") && !it.host.isNullOrEmpty() && bare }
        }
    }
}

/**
 * Adds `classpath:db/nonprod` to the Flyway locations, except in production (M2-16 spec, section 3.2): its afterMigrate
 * callback adds the constraint that only lets a fictitious deceased name in. The file is in every image; the environment
 * decides whether it runs.
 */
class NonProductionNameGuard(
    private val environment: JanazaEnvironment,
) : FlywayConfigurationCustomizer {
    override fun customize(configuration: FluentConfiguration) {
        if (environment != JanazaEnvironment.PRODUCTION) configuration.locations(*configuration.locations, NON_PRODUCTION_LOCATION)
    }

    companion object {
        val NON_PRODUCTION_LOCATION: Location = Location.fromPath("classpath:", "db/nonprod")

        /** The constraint the callback adds (db/nonprod/afterMigrate.sql). */
        const val CONSTRAINT = "announcement_fictitious_name_nonprod"
    }
}

/** The deployment, checked when the application starts, before Flyway migrates anything. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeploymentProperties::class)
class DeploymentConfiguration {
    @Bean
    fun deployment(
        properties: DeploymentProperties,
        firebase: FirebaseProperties,
    ): Deployment = Deployment.check(properties.environment, firebase.projectId, properties.publicBaseUrl)

    @Bean
    fun nonProductionNameGuard(deployment: Deployment): NonProductionNameGuard = NonProductionNameGuard(deployment.environment)
}
