package be.janaza.app.domain

import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.Condition
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SmallRulesTest {
    @Test
    fun `Belgian numbers are grouped`() {
        assertEquals("+32 2 548 93 40", PhoneNumbers.format("+3225489340"))
        assertEquals("+32 3 820 71 00", PhoneNumbers.format("+3238207100"))
        assertEquals("+32 10 12 34 56", PhoneNumbers.format("+3210123456"))
        assertEquals("+32 486 48 00 90", PhoneNumbers.format("+32486480090"))
    }

    @Test
    fun `short, foreign and odd numbers stay as they are`() {
        assertEquals("112", PhoneNumbers.format("112"))
        assertEquals("1733", PhoneNumbers.format("1733"))
        assertEquals("+212537000000", PhoneNumbers.format("+212537000000"))
        assertEquals("+3212", PhoneNumbers.format("+3212"))
    }

    @Test
    fun `content is old after six months`() {
        val verified = LocalDate.of(2026, 12, 24)
        assertFalse(ContentAge.isOld(verified, verified))
        assertFalse(ContentAge.isOld(verified, LocalDate.of(2027, 6, 24)))
        assertTrue(ContentAge.isOld(verified, LocalDate.of(2027, 6, 25)))
    }

    @Test
    fun `an empty condition always matches and every criterion counts`() {
        assertTrue(Condition().matches(HOME_BRUSSELS_BELGIUM))
        assertTrue(
            Condition(setOf(DeathPlace.HOME), setOf(Region.BRUSSELS), setOf(BurialPlan.BELGIUM)).matches(HOME_BRUSSELS_BELGIUM),
        )
        assertFalse(Condition(places = setOf(DeathPlace.HOSPITAL)).matches(HOME_BRUSSELS_BELGIUM))
        assertFalse(Condition(regions = setOf(Region.FLANDERS)).matches(HOME_BRUSSELS_BELGIUM))
        assertFalse(Condition(burials = setOf(BurialPlan.TURKEY)).matches(HOME_BRUSSELS_BELGIUM))
    }

    @Test
    fun `an unknown language falls back to French`() {
        assertEquals("Bonjour", text("Bonjour").forLanguage("ar"))
        assertEquals("Bonjour (nl)", text("Bonjour").forLanguage("nl"))
        assertEquals("Bonjour (en)", text("Bonjour").forLanguage("en"))
    }
}
