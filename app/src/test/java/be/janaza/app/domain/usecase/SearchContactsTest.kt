package be.janaza.app.domain.usecase

import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.sampleDirectory
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchContactsTest {
    private val search = SearchContacts()

    private fun ids(query: ContactQuery) = search(sampleDirectory(), query).map { it.id }

    @Test
    fun `an empty query returns everything in the original order`() {
        assertEquals(
            listOf("doctor-on-duty", "consulate-antwerp", "consulate-liege", "cemetery-brussels"),
            ids(ContactQuery()),
        )
    }

    @Test
    fun `ignores accents, case and punctuation`() {
        assertEquals(listOf("consulate-liege"), ids(ContactQuery("LIEGE")))
        assertEquals(listOf("consulate-liege"), ids(ContactQuery("  liège, consulat ")))
        assertEquals(listOf("consulate-liege"), ids(ContactQuery("l'exemple")))
    }

    @Test
    fun `finds a contact in every language and by number`() {
        assertEquals(4, ids(ContactQuery("(nl)")).size)
        assertEquals(listOf("doctor-on-duty"), ids(ContactQuery("1733")))
    }

    @Test
    fun `filters by category and country`() {
        assertEquals(listOf("cemetery-brussels"), ids(ContactQuery(category = ContactCategory.CEMETERY)))
        assertEquals(
            listOf("consulate-antwerp"),
            ids(ContactQuery(category = ContactCategory.CONSULATE, country = "TR")),
        )
    }

    @Test
    fun `puts the family's region first and keeps the others`() {
        assertEquals(
            listOf("consulate-liege", "consulate-antwerp"),
            ids(ContactQuery(category = ContactCategory.CONSULATE, region = Region.WALLONIA)),
        )
    }

    @Test
    fun `emergency numbers stay on top whatever the region`() {
        assertEquals(
            listOf("doctor-on-duty", "cemetery-brussels", "consulate-antwerp", "consulate-liege"),
            ids(ContactQuery(region = Region.BRUSSELS)),
        )
    }

    @Test
    fun `returns nothing when a word is missing`() {
        assertEquals(emptyList<String>(), ids(ContactQuery("consulat introuvable")))
    }
}
