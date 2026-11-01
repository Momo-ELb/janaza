package be.mazipro.janaza.report

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** JANAZA_TEAM_CONTACT_EMAIL as written, checked by [TeamContact.check]. */
@ConfigurationProperties("janaza")
data class TeamContactProperties(
    val teamContactEmail: String? = null,
)

/**
 * The address a family can write to when the report route refuses a report (S4; M2-18 and M2-19 spec, section 10.3):
 * returned in the teamContact extension of every 429 of POST /api/v1/reports. Required: equipe@janaza.invalid locally,
 * in the tests and in e2e; the team's privacy address in production (M2-37).
 */
class TeamContact private constructor(
    val email: String,
) {
    override fun toString(): String = "TeamContact(email=$email)"

    companion object {
        private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

        /** The contact of [email], or the reason the backend cannot start. */
        fun check(email: String?): TeamContact {
            require(email != null && EMAIL.matches(email)) {
                "janaza.team-contact-email (JANAZA_TEAM_CONTACT_EMAIL) is required: the e-mail address of the team"
            }
            return TeamContact(email)
        }
    }
}

/** The contact of the team, checked when the application starts. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TeamContactProperties::class)
class TeamContactConfiguration {
    @Bean
    fun teamContact(properties: TeamContactProperties): TeamContact = TeamContact.check(properties.teamContactEmail)
}
