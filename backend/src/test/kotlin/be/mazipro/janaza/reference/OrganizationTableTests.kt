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
 * The organization table of V3 (M2-09; B2-B4, N7, ADR 0003 and 0006): one valid row of each type is accepted, then
 * each constraint refuses the row that breaks it, and only that one. Every row is rolled back.
 */
class OrganizationTableTests
    @Autowired
    constructor(
        private val dataSource: DataSource,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-09 B2-B4 accepts a valid mosque, funeral home, commune, intercommunale and consulate`() {
            rolledBack(dataSource) {
                givenTheVerifyingAdmin()
                listOf(MOSQUE, FUNERAL_HOME, COMMUNE, INTERCOMMUNALE, CONSULATE).forEach { insert("organization", COLUMNS, it) }

                assertEquals(5L, single("SELECT count(*) FROM organization WHERE name LIKE 'Fictif %'", Long::class.java))
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedRows")
        fun `M2-09 refuses a row that breaks a constraint`(
            case: String,
            row: Map<String, String?>,
            expected: Refusal,
        ) {
            rolledBack(dataSource) {
                givenTheVerifyingAdmin()
                assertEquals(expected, refusal("organization", COLUMNS, row), case)
            }
        }

        @Test
        fun `M2-15 E2 refuses a verifier that is not an account, and forgets the verifier whose account is deleted`() {
            rolledBack(dataSource) {
                assertEquals(Refusal(SqlStates.FOREIGN_KEY, "organization_verified_by_fkey"), refusal("organization", COLUMNS, MOSQUE))

                givenTheVerifyingAdmin()
                insert("organization", COLUMNS, MOSQUE)
                single("DELETE FROM account WHERE id = CAST(:id AS uuid) RETURNING 1", Int::class.java, "id" to VERIFIER)

                assertEquals(
                    0L,
                    single("SELECT count(verified_by) FROM organization WHERE name = :name", Long::class.java, "name" to MOSQUE["name"]),
                )
            }
        }

        /** The admin account that verified [MOSQUE] (V9: organization.verified_by references account). */
        private fun RolledBackSql.givenTheVerifyingAdmin() {
            insert(
                "account",
                mapOf(
                    "id" to "uuid",
                    "firebase_uid" to "text",
                    "is_admin" to "boolean",
                    "last_active_on" to "date",
                    "created_at" to "timestamptz",
                    "updated_at" to "timestamptz",
                ),
                mapOf(
                    "id" to VERIFIER,
                    "firebase_uid" to "test-uid-verifier",
                    "is_admin" to "true",
                    "last_active_on" to "2026-10-28",
                    "created_at" to "2026-10-28T10:00:00Z",
                    "updated_at" to "2026-10-28T10:00:00Z",
                ),
            )
        }

        @Test
        fun `M2-09 A5 keeps one active commune entry per commune`() {
            rolledBack(dataSource) {
                insert("organization", COLUMNS, COMMUNE)

                assertEquals(
                    Refusal(SqlStates.UNIQUE, "organization_one_active_commune"),
                    refusal("organization", COLUMNS, COMMUNE + ("content_key" to "commune-fictif-test-bis")),
                )
            }
        }

        @Test
        fun `M2-09 A5 accepts a second commune entry once the first is withdrawn`() {
            rolledBack(dataSource) {
                insert("organization", COLUMNS, COMMUNE + ("withdrawn_at" to WITHDRAWN_AT))
                insert("organization", COLUMNS, COMMUNE + ("content_key" to "commune-fictif-test-bis"))

                assertEquals(
                    1L,
                    single(
                        "SELECT count(*) FROM organization WHERE content_key LIKE 'commune-fictif-test%' AND withdrawn_at IS NULL",
                        Long::class.java,
                    ),
                )
            }
        }

        @Test
        fun `M2-15 M2-16 targets the composite foreign keys with UNIQUE (id, type)`() {
            rolledBack(dataSource) {
                val definition =
                    single(
                        "SELECT pg_get_constraintdef(oid) FROM pg_constraint " +
                            "WHERE conname = 'organization_id_type_unique' AND conrelid = 'organization'::regclass AND contype = 'u'",
                        String::class.java,
                    )

                assertEquals("UNIQUE (id, type)", definition)
            }
        }

        companion object {
            val COLUMNS =
                mapOf(
                    "type" to "text",
                    "managed_by" to "text",
                    "content_key" to "text",
                    "content_revision" to "integer",
                    "name" to "text",
                    "name_nl" to "text",
                    "address" to "text",
                    "commune_nis" to "text",
                    "region" to "text",
                    "location" to "geography",
                    "languages" to "text[]",
                    "phones" to "jsonb",
                    "email" to "text",
                    "website" to "text",
                    "on_call" to "boolean",
                    "washing_room" to "boolean",
                    "services" to "text[]",
                    "repatriation_countries" to "text[]",
                    "service_regions" to "text[]",
                    "country" to "text",
                    "details" to "jsonb",
                    "sources" to "jsonb",
                    "verified_at" to "date",
                    "verified_by" to "uuid",
                    "withdrawn_at" to "timestamptz",
                )

            const val WITHDRAWN_AT = "2026-10-29T10:00:00Z"
            const val VERIFIER = "0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f"
            private const val SOURCES = """[{"label": "Fictif source officielle", "url": "https://www.example.org/source"}]"""

            val MOSQUE: Map<String, String?> =
                mapOf(
                    "type" to "MOSQUE",
                    "managed_by" to "BACKOFFICE",
                    "name" to "Fictif Mosquée de test",
                    "address" to "Rue Fictive 1, 1000 Bruxelles",
                    "commune_nis" to "21004",
                    "region" to "BRUSSELS",
                    "location" to "SRID=4326;POINT(4.35 50.85)",
                    "languages" to "{ar,fr}",
                    "phones" to """[{"number": "+3220000001", "label": "JANAZA", "always_open": true}]""",
                    "email" to "contact@example.org",
                    "website" to "https://www.example.org",
                    "on_call" to "true",
                    "washing_room" to "true",
                    "verified_at" to "2026-10-28",
                    "verified_by" to VERIFIER,
                )

            val FUNERAL_HOME: Map<String, String?> =
                mapOf(
                    "type" to "FUNERAL_HOME",
                    "managed_by" to "BACKOFFICE",
                    "name" to "Fictif Pompes funèbres de test",
                    "address" to "Chaussée Fictive 2, 9000 Gent",
                    "region" to "FLANDERS",
                    "location" to "SRID=4326;POINT(3.72 51.05)",
                    "languages" to "{nl,fr,tr}",
                    "services" to "{WASHING,TRANSPORT,REPATRIATION}",
                    "repatriation_countries" to "{MA,TR}",
                    "service_regions" to "{FLANDERS,BRUSSELS}",
                    "verified_at" to "2026-10-28",
                )

            val COMMUNE: Map<String, String?> =
                mapOf(
                    "type" to "COMMUNE",
                    "managed_by" to "CONTENT",
                    "content_key" to "commune-fictif-test",
                    "content_revision" to "1",
                    "name" to "Fictif Commune de test",
                    "name_nl" to "Fictief Gemeente",
                    "address" to "Place Fictive 1, 1070 Anderlecht",
                    "commune_nis" to "21001",
                    "region" to "BRUSSELS",
                    "location" to "SRID=4326;POINT(4.308 50.836)",
                    "phones" to """[{"number": "+3220000002", "label": "CIVIL_REGISTRY", "hours": []}]""",
                    "details" to """{"note": null}""",
                    "sources" to SOURCES,
                    "verified_at" to "2026-10-28",
                )

            val INTERCOMMUNALE: Map<String, String?> =
                COMMUNE + mapOf("type" to "INTERCOMMUNALE", "content_key" to "intercommunale-fictif-test", "commune_nis" to null)

            val CONSULATE: Map<String, String?> =
                mapOf(
                    "type" to "CONSULATE",
                    "managed_by" to "CONTENT",
                    "content_key" to "consulat-fictif-test",
                    "content_revision" to "2",
                    "name" to "Fictif Consulat de test",
                    "address" to "Rue Fictive 3, 2000 Antwerpen",
                    "region" to "FLANDERS",
                    "location" to "SRID=4326;POINT(4.40 51.22)",
                    "country" to "MA",
                    "details" to """{"jurisdiction": null, "documents": null}""",
                    "sources" to SOURCES,
                    "verified_at" to "2026-10-28",
                )

            /** [row] without the content fields, as the back office would write it. */
            private fun asBackoffice(row: Map<String, String?>): Map<String, String?> =
                row - setOf("content_key", "content_revision", "details", "sources") + ("managed_by" to "BACKOFFICE")

            private fun check(constraint: String) = Refusal(SqlStates.CHECK, constraint)

            @JvmStatic
            fun refusedRows(): List<Arguments> =
                listOf(
                    arguments(
                        "a mosque managed as content",
                        MOSQUE + mapOf("managed_by" to "CONTENT", "content_key" to "mosquee-fictif", "content_revision" to "1") +
                            mapOf("sources" to SOURCES, "verified_by" to null),
                        check("organization_managed_by_type"),
                    ),
                    arguments("a consulate managed by the back office", asBackoffice(CONSULATE), check("organization_managed_by_type")),
                    arguments("content without content_key", COMMUNE + ("content_key" to null), check("organization_content_fields")),
                    arguments(
                        "content without content_revision",
                        COMMUNE + ("content_revision" to null),
                        check("organization_content_fields"),
                    ),
                    arguments("content without sources", COMMUNE + ("sources" to null), check("organization_content_fields")),
                    arguments(
                        "back office with content_key",
                        MOSQUE + ("content_key" to "mosquee-fictif"),
                        check("organization_content_fields"),
                    ),
                    arguments("back office with details", MOSQUE + ("details" to "{}"), check("organization_content_fields")),
                    arguments(
                        "content with verified_by",
                        COMMUNE + ("verified_by" to "0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f"),
                        check("organization_content_fields"),
                    ),
                    arguments("empty sources", COMMUNE + ("sources" to "[]"), check("organization_sources_check")),
                    arguments(
                        "sources that are not an array",
                        COMMUNE + ("sources" to """{"label": "Fictif"}"""),
                        check("organization_sources_check"),
                    ),
                ) + refusedValues()

            /** The rows refused for one value of a column. */
            private fun refusedValues(): List<Arguments> =
                listOf(
                    arguments("a consulate without country", CONSULATE + ("country" to null), check("organization_country_of_consulate")),
                    arguments("a mosque with a country", MOSQUE + ("country" to "MA"), check("organization_country_of_consulate")),
                    arguments(
                        "a washing room at a funeral home",
                        FUNERAL_HOME + ("washing_room" to "true"),
                        check("organization_washing_room_of_mosque"),
                    ),
                    arguments("services of a mosque", MOSQUE + ("services" to "{WASHING}"), check("organization_funeral_home_fields")),
                    arguments(
                        "repatriation countries without the repatriation service",
                        FUNERAL_HOME + ("services" to "{WASHING,TRANSPORT}"),
                        check("organization_repatriation_service"),
                    ),
                    arguments(
                        "an unknown service",
                        FUNERAL_HOME + ("services" to "{WASHING,REPATRIATION,FLOWERS}"),
                        check("organization_services_check"),
                    ),
                    arguments("an upper-case language", MOSQUE + ("languages" to "{FR}"), check("organization_languages_check")),
                    arguments(
                        "a language that is not an ISO 639 code",
                        MOSQUE + ("languages" to "{french}"),
                        check("organization_languages_check"),
                    ),
                    arguments("a lower-case country", CONSULATE + ("country" to "ma"), check("organization_country_check")),
                    arguments(
                        "a lower-case repatriation country",
                        FUNERAL_HOME + ("repatriation_countries" to "{ma}"),
                        check("organization_repatriation_countries_check"),
                    ),
                    arguments("an http website", MOSQUE + ("website" to "http://www.example.org"), check("organization_website_check")),
                    arguments("an e-mail without @", MOSQUE + ("email" to "contact.example.org"), check("organization_email_check")),
                    arguments(
                        "a commune entry without commune",
                        COMMUNE + ("commune_nis" to null),
                        check("organization_commune_of_commune"),
                    ),
                    arguments(
                        "an unknown commune",
                        MOSQUE + ("commune_nis" to "99999"),
                        Refusal(SqlStates.FOREIGN_KEY, "organization_commune_nis_fkey"),
                    ),
                    arguments("no location", MOSQUE + ("location" to null), Refusal(SqlStates.NOT_NULL, "location")),
                    arguments("a blank name", MOSQUE + ("name" to "   "), check("organization_name_check")),
                    arguments(
                        "a name of 201 characters",
                        MOSQUE + ("name" to "Fictif " + "x".repeat(194)),
                        check("organization_name_check"),
                    ),
                    // A content entry: a back-office one would also break organization_managed_by_type.
                    arguments("an unknown type", COMMUNE + ("type" to "CHURCH"), check("organization_type_check")),
                    arguments("an unknown region", MOSQUE + ("region" to "BRUXELLES"), check("organization_region_check")),
                    arguments("phones that are not an array", MOSQUE + ("phones" to "{}"), check("organization_phones_check")),
                    arguments(
                        "a content key that is not a key",
                        COMMUNE + ("content_key" to "Commune_Fictif"),
                        check("organization_content_key_check"),
                    ),
                    arguments("revision 0", COMMUNE + ("content_revision" to "0"), check("organization_content_revision_check")),
                ) + refusedArrays()

            /** V7: no NULL nor empty element, one element per value, one dimension. */
            private fun refusedArrays(): List<Arguments> =
                listOf(
                    arguments("a NULL language", MOSQUE + ("languages" to "{ar,NULL}"), check("organization_languages_check")),
                    arguments("an empty language", MOSQUE + ("languages" to "{ar,\"\"}"), check("organization_languages_check")),
                    arguments(
                        "two languages in one element",
                        MOSQUE + ("languages" to "{\"ar,fr\"}"),
                        check("organization_languages_check"),
                    ),
                    arguments(
                        "languages in two dimensions",
                        MOSQUE + ("languages" to "{{ar},{fr}}"),
                        check("organization_languages_check"),
                    ),
                    arguments(
                        "a NULL repatriation country",
                        FUNERAL_HOME + ("repatriation_countries" to "{MA,NULL}"),
                        check("organization_repatriation_countries_check"),
                    ),
                    arguments(
                        "an empty repatriation country",
                        FUNERAL_HOME + ("repatriation_countries" to "{\"\"}"),
                        check("organization_repatriation_countries_check"),
                    ),
                    arguments(
                        "two repatriation countries in one element",
                        FUNERAL_HOME + ("repatriation_countries" to "{\"MA,TR\"}"),
                        check("organization_repatriation_countries_check"),
                    ),
                    arguments(
                        "a NULL service",
                        FUNERAL_HOME + ("services" to "{WASHING,TRANSPORT,REPATRIATION,NULL}"),
                        check("organization_services_check"),
                    ),
                    arguments(
                        "services in two dimensions",
                        FUNERAL_HOME + ("services" to "{{WASHING},{TRANSPORT},{REPATRIATION}}"),
                        check("organization_arrays_one_dimension"),
                    ),
                    arguments(
                        "regions served in two dimensions",
                        FUNERAL_HOME + ("service_regions" to "{{FLANDERS},{BRUSSELS}}"),
                        check("organization_arrays_one_dimension"),
                    ),
                )
        }
    }
