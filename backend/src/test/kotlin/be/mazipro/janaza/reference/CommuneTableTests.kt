package be.mazipro.janaza.reference

import be.mazipro.janaza.PostgisIntegrationTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The communes of V2__create_commune.sql, a port of StageKamp's migration (M2-09, ADR 0001). */
class CommuneTableTests
    @Autowired
    constructor(
        private val jdbc: JdbcClient,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-09 holds the 19 Brussels communes of StageKamp, with their codes, names and region`() {
            val rows =
                jdbc
                    .sql("SELECT nis_code, name_fr, name_nl, region FROM commune WHERE nis_code LIKE '21%' ORDER BY nis_code")
                    .query { rs, _ -> listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) }
                    .list()

            assertEquals(BRUSSELS_COMMUNES.map { (nis, fr, nl) -> listOf(nis, fr, nl, "BRUSSELS") }, rows)
        }

        @Test
        fun `B1 V8 adds Beersel and Wezembeek-Oppem in Flanders, where Forest and Etterbeek manage a cemetery`() {
            val rows =
                jdbc
                    .sql("SELECT nis_code, name_fr, name_nl, region FROM commune WHERE region <> 'BRUSSELS' ORDER BY nis_code")
                    .query { rs, _ -> listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) }
                    .list()

            assertEquals(
                listOf(
                    listOf("23003", "Beersel", "Beersel", "FLANDERS"),
                    listOf("23103", "Wezembeek-Oppem", "Wezembeek-Oppem", "FLANDERS"),
                ),
                rows,
            )
            assertEquals(21L, jdbc.sql("SELECT count(*) FROM commune").query(Long::class.java).single())
        }

        @Test
        fun `M2-09 V2 differs from StageKamp's migration by its first line only`() {
            val janaza = resource("db/migration/V2__create_commune.sql")
            val stageKamp = resource("reference/stagekamp-V2__create_commune.sql")

            assertEquals(
                "-- Port of StageKamp V2__create_commune.sql (ADR 0001): same table, same 19 Brussels communes.",
                janaza.decodeToString().lineSequence().first(),
            )
            assertContentEquals(afterFirstLine(stageKamp), afterFirstLine(janaza))
        }

        private fun afterFirstLine(bytes: ByteArray): ByteArray = bytes.copyOfRange(bytes.indexOf('\n'.code.toByte()) + 1, bytes.size)

        private fun resource(path: String): ByteArray =
            checkNotNull(javaClass.classLoader.getResourceAsStream(path)) { "$path is not on the classpath" }.use { it.readAllBytes() }

        companion object {
            /** Statbel, TU_COM_REFNIS (nomenclature of 2026-10-24), as in StageKamp. */
            val BRUSSELS_COMMUNES =
                listOf(
                    Triple("21001", "Anderlecht", "Anderlecht"),
                    Triple("21002", "Auderghem", "Oudergem"),
                    Triple("21003", "Berchem-Sainte-Agathe", "Sint-Agatha-Berchem"),
                    Triple("21004", "Bruxelles", "Brussel"),
                    Triple("21005", "Etterbeek", "Etterbeek"),
                    Triple("21006", "Evere", "Evere"),
                    Triple("21007", "Forest", "Vorst"),
                    Triple("21008", "Ganshoren", "Ganshoren"),
                    Triple("21009", "Ixelles", "Elsene"),
                    Triple("21010", "Jette", "Jette"),
                    Triple("21011", "Koekelberg", "Koekelberg"),
                    Triple("21012", "Molenbeek-Saint-Jean", "Sint-Jans-Molenbeek"),
                    Triple("21013", "Saint-Gilles", "Sint-Gillis"),
                    Triple("21014", "Saint-Josse-ten-Noode", "Sint-Joost-ten-Node"),
                    Triple("21015", "Schaerbeek", "Schaarbeek"),
                    Triple("21016", "Uccle", "Ukkel"),
                    Triple("21017", "Watermael-Boitsfort", "Watermaal-Bosvoorde"),
                    Triple("21018", "Woluwe-Saint-Lambert", "Sint-Lambrechts-Woluwe"),
                    Triple("21019", "Woluwe-Saint-Pierre", "Sint-Pieters-Woluwe"),
                )
        }
    }
