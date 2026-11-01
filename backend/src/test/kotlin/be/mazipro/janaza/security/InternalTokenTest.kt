package be.mazipro.janaza.security

import be.mazipro.janaza.report.TeamContact
import be.mazipro.janaza.report.TeamContactConfiguration
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * JANAZA_INTERNAL_TOKEN and JANAZA_TEAM_CONTACT_EMAIL (M2-19 spec, sections 7.1 and 10.3): required, the startup is
 * refused without them; the token, 32 visible ASCII characters at least, is compared in constant time and never quoted.
 */
class InternalTokenTest {
    private val runner = ApplicationContextRunner().withUserConfiguration(InternalTokenConfiguration::class.java)

    @Test
    fun `M2-19 the backend does not start without JANAZA_INTERNAL_TOKEN, nor with 31 characters, and never quotes it`() {
        listOf("janaza.internal-token=", "janaza.internal-token=${SECRET.take(31)}", "janaza.internal-token=${SECRET.take(31)} ")
            .forEach { property ->
                runner.withPropertyValues(property).run { context ->
                    val failure = messages(assertNotNull(context.startupFailure))
                    assertTrue("JANAZA_INTERNAL_TOKEN" in failure, failure)
                    assertFalse(SECRET.take(31) in failure, failure)
                }
            }
        runner.run { context -> assertNotNull(context.startupFailure) }
        runner.withPropertyValues("janaza.internal-token=${SECRET.take(32)}").run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.getBean(InternalToken::class.java).matches(SECRET.take(32)))
        }
    }

    @Test
    fun `P5 matches the exact token only, and never prints it`() {
        val token = InternalToken.check(SECRET)

        assertTrue(token.matches(SECRET))
        listOf(null, "", SECRET.dropLast(1), SECRET + "x", SECRET.uppercase()).forEach { assertFalse(token.matches(it), "$it") }
        assertEquals("InternalToken(<redacted>)", token.toString())
        assertEquals("InternalTokenProperties(internalToken=<redacted>)", InternalTokenProperties(SECRET).toString())
        val refused = assertFailsWith<IllegalArgumentException> { InternalToken.check("Fictif secret avec des espaces, assez long") }
        assertFalse("Fictif" in refused.message.orEmpty())
    }

    @Test
    fun `S4 the backend does not start without the address of the team`() {
        val teamRunner = ApplicationContextRunner().withUserConfiguration(TeamContactConfiguration::class.java)

        listOf("janaza.team-contact-email=", "janaza.team-contact-email=equipe", "janaza.team-contact-email=a b@janaza.invalid").forEach {
            teamRunner.withPropertyValues(it).run { context ->
                assertTrue("JANAZA_TEAM_CONTACT_EMAIL" in messages(assertNotNull(context.startupFailure)), it)
            }
        }
        teamRunner.withPropertyValues("janaza.team-contact-email=equipe@janaza.invalid").run { context ->
            assertEquals("equipe@janaza.invalid", context.getBean(TeamContact::class.java).email)
            assertEquals("TeamContact(email=equipe@janaza.invalid)", context.getBean(TeamContact::class.java).toString())
        }
    }

    private fun messages(failure: Throwable): String = generateSequence(failure) { it.cause }.joinToString(" / ") { it.message.orEmpty() }

    private companion object {
        const val SECRET = "test-only-internal-token-0123456789abcdef"
    }
}
