package be.mazipro.janaza.security

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated
import java.net.URI

/**
 * Firebase Authentication settings (StageKamp ADR 0006). The backend does not start without a valid [projectId]: every ID token
 * is checked against it (aud and iss claims). Keys come from Google's list over https; another list is accepted only
 * for the test projects ([TEST_PROJECT_IDS]), whose tokens are signed with test keys.
 */
@ConfigurationProperties("janaza.firebase")
@Validated
data class FirebaseProperties(
    /** FIREBASE_PROJECT_ID: the Firebase project whose ID tokens are accepted. */
    @field:NotBlank(message = "is required: set FIREBASE_PROJECT_ID")
    @field:Pattern(regexp = PROJECT_ID_PATTERN, message = "must be a Firebase project ID: 6 to 30 lowercase letters, digits or hyphens")
    val projectId: String,
    /** FIREBASE_PUBLIC_KEYS_URL: Google's X.509 list of the keys that sign ID tokens. Replaced only by the end-to-end stack. */
    val publicKeysUrl: URI,
) {
    init {
        require(publicKeysUrl.scheme in setOf("https", "http") && !publicKeysUrl.host.isNullOrEmpty()) {
            "janaza.firebase.public-keys-url (FIREBASE_PUBLIC_KEYS_URL) must be an absolute http(s) URL"
        }
        val google =
            publicKeysUrl.host.equals(GOOGLE_PUBLIC_KEYS_URL.host, ignoreCase = true) && publicKeysUrl.path == GOOGLE_PUBLIC_KEYS_URL.path
        require(!google || publicKeysUrl.scheme == "https") {
            "janaza.firebase.public-keys-url (FIREBASE_PUBLIC_KEYS_URL) must use https for Google's key list"
        }
        require(google || projectId in TEST_PROJECT_IDS) {
            "janaza.firebase.public-keys-url (FIREBASE_PUBLIC_KEYS_URL) may differ from Google's key list only for the test " +
                "projects $TEST_PROJECT_IDS"
        }
    }

    /** The iss claim of the project's ID tokens. */
    val issuer: String get() = "$ISSUER_PREFIX$projectId"

    companion object {
        /** Google Cloud project IDs, which Firebase projects use: a lowercase letter first, no hyphen last. */
        const val PROJECT_ID_PATTERN = "^[a-z][a-z0-9-]{4,28}[a-z0-9]$"
        const val ISSUER_PREFIX = "https://securetoken.google.com/"

        /** Google's X.509 list of the keys that sign Firebase ID tokens. */
        val GOOGLE_PUBLIC_KEYS_URL: URI = URI("https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com")

        /** Projects of the local stack, the backend tests and the end-to-end tests: no real user signs in there. */
        val TEST_PROJECT_IDS = setOf("janaza-local", "janaza-test", "janaza-e2e")

        /**
         * The projects of production and staging, the only ones JANAZA_ENVIRONMENT=production and staging accept
         * (privacy review of the sprint 3 specs, P4). Provisional names: M2-37 sets them when it creates the projects.
         */
        const val PRODUCTION_PROJECT_ID = "janaza-prod"
        const val STAGING_PROJECT_ID = "janaza-staging"
    }
}
