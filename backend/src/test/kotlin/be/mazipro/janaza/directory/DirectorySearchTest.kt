package be.mazipro.janaza.directory

import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.OpaqueCursor
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The cursors and the shared checks of the directory searches (M2-13 spec, sections 1 and 5). */
class DirectorySearchTest {
    @Test
    fun `M2-13 a cursor by name keeps a name that holds the separator of the cursor parts`() {
        val cursor = DirectoryCursor.ByName("Fictif | Mosquée « Centre »", "0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f")

        assertEquals(cursor, DirectoryCursor.decode(cursor.encode()) { true })
    }

    @Test
    fun `M2-13 a cursor by distance keeps its exact distance`() {
        val cursor = DirectoryCursor.ByDistance(1234.567891234, "cimetiere-fictif-test")

        assertEquals(cursor, DirectoryCursor.decode(cursor.encode()) { true })
    }

    @Test
    fun `M2-13 refuses a cursor of another kind, a negative distance, or an id of another kind of entry`() {
        listOf(
            OpaqueCursor.encode("x", "Fictif", "cimetiere-fictif-test"),
            OpaqueCursor.encode("d", -1.0, "cimetiere-fictif-test"),
            OpaqueCursor.encode("d", "NaN", "cimetiere-fictif-test"),
            OpaqueCursor.encode("n", "!!", "cimetiere-fictif-test"),
            DirectoryCursor.ByName("Fictif", "Cimetiere_Fictif").encode(),
        ).forEach { value ->
            val error = assertFailsWith<InvalidParameterException> { DirectoryCursor.decode(value) { it.matches(Regex("^[a-z-]+$")) } }
            assertEquals("cursor", error.parameter)
        }
    }

    @Test
    fun `M2-13 an invalid position reports every bound it breaks, and no circle`() {
        val checks = SearchChecks()

        assertEquals(null, checks.origin(-91.0, 181.0, 51.0))

        val error = assertFailsWith<InvalidParameterException> { checks.throwIfAny() }
        assertEquals(listOf("lat", "lon", "radiusKm"), error.errors.map { it.parameter })
        assertEquals(GeoCircle(50.8, 4.3, 10_000.0), SearchChecks().origin(50.8, 4.3, null))
    }
}
