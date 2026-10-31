package be.mazipro.janaza.reference

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.reference.RolledBackSql.Companion.rolledBack
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import javax.sql.DataSource
import kotlin.test.assertEquals

/**
 * The cemetery table of V4 (M2-10; B1, N10, ADR 0003 and 0006): a valid existing cemetery and a planned one without
 * address nor location are accepted, then each constraint refuses the row that breaks it. Every row is rolled back.
 */
class CemeteryTableTests
    @Autowired
    constructor(
        private val dataSource: DataSource,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-10 B1 accepts an existing cemetery, and a planned one without address nor location`() {
            rolledBack(dataSource) {
                insert("organization", OrganizationTableTests.COLUMNS, OrganizationTableTests.COMMUNE)
                insert("cemetery", COLUMNS, EXISTING)
                insert(
                    "cemetery",
                    COLUMNS,
                    EXISTING +
                        mapOf(
                            "key" to "parcelle-fictif-prevue",
                            "status" to "PLANNED",
                            "address" to null,
                            "location" to null,
                            "residents" to "UNKNOWN",
                            "resident_communes" to "{}",
                            "concession" to "UNKNOWN",
                            "concession_bodies" to null,
                            "concession_years" to "{}",
                            "places_available" to null,
                            "places_sources" to null,
                            "places_verified_at" to null,
                        ),
                )

                assertEquals(2L, single("SELECT count(*) FROM cemetery WHERE name LIKE 'Fictif %'", Long::class.java))
            }
        }

        @Test
        fun `B1 V8 accepts a cemetery in Beersel managed by a Brussels commune, in the region of its place`() {
            rolledBack(dataSource) {
                insert("organization", OrganizationTableTests.COLUMNS, OrganizationTableTests.COMMUNE)
                insert(
                    "cemetery",
                    COLUMNS,
                    EXISTING +
                        mapOf("key" to "cimetiere-fictif-beersel", "commune_nis" to "23003", "location" to "SRID=4326;POINT(4.30 50.76)"),
                )

                assertEquals(
                    "FLANDERS 21001",
                    single(
                        """
                        SELECT cm.region || ' ' || mg.commune_nis FROM cemetery c
                        JOIN commune cm ON cm.nis_code = c.commune_nis
                        JOIN organization mg ON mg.content_key = c.manager_key
                        WHERE c.key = 'cimetiere-fictif-beersel'
                        """,
                        String::class.java,
                    ),
                )
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedRows")
        fun `M2-10 refuses a row that breaks a constraint`(
            case: String,
            row: Map<String, String?>,
            expected: Refusal,
        ) {
            rolledBack(dataSource) {
                insert("organization", OrganizationTableTests.COLUMNS, OrganizationTableTests.COMMUNE)

                assertEquals(expected, refusal("cemetery", COLUMNS, row), case)
            }
        }

        companion object {
            val COLUMNS =
                mapOf(
                    "key" to "text",
                    "revision" to "integer",
                    "name" to "text",
                    "name_nl" to "text",
                    "commune_nis" to "text",
                    "manager_key" to "text",
                    "status" to "text",
                    "plot_type" to "text",
                    "address" to "text",
                    "location" to "geography",
                    "residents" to "text",
                    "resident_communes" to "text[]",
                    "concession" to "text",
                    "concession_bodies" to "smallint",
                    "concession_years" to "smallint[]",
                    "shroud" to "text",
                    "orientation" to "text",
                    "places_available" to "integer",
                    "places_sources" to "jsonb",
                    "places_verified_at" to "date",
                    "phones" to "jsonb",
                    "email" to "text",
                    "website" to "text",
                    "note" to "jsonb",
                    "sources" to "jsonb",
                    "verified_at" to "date",
                    "imported_at" to "timestamptz",
                    "withdrawn_at" to "timestamptz",
                )

            private const val SOURCES = """[{"label": "Fictif règlement communal", "url": "https://www.example.org/reglement"}]"""

            /** Managed by the commune entry of [OrganizationTableTests.COMMUNE]. */
            val EXISTING: Map<String, String?> =
                mapOf(
                    "key" to "cimetiere-fictif-test",
                    "revision" to "1",
                    "name" to "Fictif Cimetière de test",
                    "name_nl" to "Fictief Begraafplaats",
                    "commune_nis" to "21001",
                    "manager_key" to "commune-fictif-test",
                    "status" to "EXISTING",
                    "plot_type" to "MULTIFAITH",
                    "address" to "Avenue Fictive 3, 1070 Anderlecht",
                    "location" to "SRID=4326;POINT(4.284 50.818)",
                    "residents" to "RESIDENTS_ONLY",
                    "resident_communes" to "{21001,21012}",
                    "concession" to "REQUIRED",
                    "concession_bodies" to "3",
                    "concession_years" to "{30,50}",
                    "shroud" to "UNKNOWN",
                    "orientation" to "QIBLA",
                    "places_available" to "120",
                    "places_sources" to SOURCES,
                    "places_verified_at" to "2026-10-28",
                    "phones" to """[{"number": "+3220000005", "label": "CEMETERY"}]""",
                    "note" to """{"fr": "Fictif note", "nl": {"status": "a_traduire"}}""",
                    "sources" to SOURCES,
                    "verified_at" to "2026-10-28",
                    "imported_at" to "2026-10-29T10:00:00Z",
                )

            private fun check(constraint: String) = Refusal(SqlStates.CHECK, constraint)

            @JvmStatic
            fun refusedRows(): List<Arguments> =
                listOf(
                    arguments("an existing cemetery without location", EXISTING + ("location" to null), check("cemetery_existing_located")),
                    arguments("places without sources", EXISTING + ("places_sources" to null), check("cemetery_places_sourced")),
                    arguments("places without date", EXISTING + ("places_verified_at" to null), check("cemetery_places_sourced")),
                    arguments("a date of places without places", EXISTING + ("places_available" to null), check("cemetery_places_sourced")),
                    arguments(
                        "residents only without communes",
                        EXISTING + ("resident_communes" to "{}"),
                        check("cemetery_residents_only_communes"),
                    ),
                    arguments(
                        "an unknown manager",
                        EXISTING + ("manager_key" to "commune-inconnue"),
                        Refusal(SqlStates.FOREIGN_KEY, "cemetery_manager_key_fkey"),
                    ),
                    arguments(
                        "an unknown commune",
                        EXISTING + ("commune_nis" to "99999"),
                        Refusal(SqlStates.FOREIGN_KEY, "cemetery_commune_nis_fkey"),
                    ),
                    arguments(
                        "a concession of 0 bodies",
                        EXISTING + ("concession_bodies" to "0"),
                        check("cemetery_concession_bodies_check"),
                    ),
                    arguments(
                        "a concession of 0 years",
                        EXISTING + ("concession_years" to "{0}"),
                        check("cemetery_concession_years_check"),
                    ),
                    arguments(
                        "a concession of 100 years",
                        EXISTING + ("concession_years" to "{30,100}"),
                        check("cemetery_concession_years_check"),
                    ),
                    arguments("an unknown shroud value", EXISTING + ("shroud" to "YES"), check("cemetery_shroud_check")),
                    arguments("an unknown orientation", EXISTING + ("orientation" to "NORTH"), check("cemetery_orientation_check")),
                    arguments("an unknown status", EXISTING + ("status" to "CLOSED"), check("cemetery_status_check")),
                    arguments(
                        "a resident commune that is not a code",
                        EXISTING + ("resident_communes" to "{2100}"),
                        check("cemetery_resident_communes_check"),
                    ),
                    arguments("negative places", EXISTING + ("places_available" to "-1"), check("cemetery_places_available_check")),
                    arguments("empty sources", EXISTING + ("sources" to "[]"), check("cemetery_sources_check")),
                    arguments("no sources", EXISTING + ("sources" to null), Refusal(SqlStates.NOT_NULL, "sources")),
                    arguments("a key that is not a key", EXISTING + ("key" to "Cimetiere_Fictif"), check("cemetery_key_check")),
                    arguments("a note that is not an object", EXISTING + ("note" to "[]"), check("cemetery_note_check")),
                ) + refusedArrays()

            /** V7: no NULL nor empty element, one element per value, one dimension (a {30,NULL} made the lists fail). */
            private fun refusedArrays(): List<Arguments> =
                listOf(
                    arguments(
                        "a NULL resident commune",
                        EXISTING + ("resident_communes" to "{21001,NULL}"),
                        check("cemetery_resident_communes_check"),
                    ),
                    arguments(
                        "an empty resident commune",
                        EXISTING + ("resident_communes" to "{21001,\"\"}"),
                        check("cemetery_resident_communes_check"),
                    ),
                    arguments(
                        "two resident communes in one element",
                        EXISTING + ("resident_communes" to "{\"21001,21012\"}"),
                        check("cemetery_resident_communes_check"),
                    ),
                    arguments(
                        "resident communes in two dimensions",
                        EXISTING + ("resident_communes" to "{{21001},{21012}}"),
                        check("cemetery_resident_communes_check"),
                    ),
                    arguments(
                        "a NULL concession duration",
                        EXISTING + ("concession_years" to "{30,NULL}"),
                        check("cemetery_concession_years_check"),
                    ),
                    arguments(
                        "concession durations in two dimensions",
                        EXISTING + ("concession_years" to "{{30},{50}}"),
                        check("cemetery_concession_years_check"),
                    ),
                )
        }
    }
