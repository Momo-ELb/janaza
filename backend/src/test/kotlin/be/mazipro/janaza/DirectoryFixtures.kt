package be.mazipro.janaza

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.LocalDate
import java.util.UUID

// Rows of the directory written in SQL by the tests (M2-13 spec, section 9), with obviously fictitious names. Every
// value is a bound parameter; the arrays and the JSON are bound as JSON text and converted by PostgreSQL.

/** The verification date of the fixtures: 5 days before TEST_NOW. */
val FIXTURE_VERIFIED_AT: LocalDate = LocalDate.of(2026, 10, 28)

/** A phone number reachable 24/7, as the content schema writes it. */
const val ALWAYS_OPEN_PHONE = """[{"number": "+3220000009", "label": "EMERGENCY", "always_open": true}]"""

private const val SOURCES = """[{"label": "Page Fictif", "url": "https://www.example.org/fictif"}]"""

/**
 * Inserts an organization; a MOSQUE or a FUNERAL_HOME comes from the back office, the other types from content/ (with a
 * content key derived from the name unless given, a revision and sources). Returns its id.
 */
@Suppress("LongParameterList") // One parameter per column a test may set; all have a default.
fun JdbcTemplate.insertOrganization(
    name: String,
    type: String = "MOSQUE",
    region: String = "BRUSSELS",
    commune: String? = "21001",
    lat: Double = 50.84,
    lon: Double = 4.35,
    contentKey: String? = null,
    phones: String = "[]",
    onCall: Boolean = false,
    services: List<String> = emptyList(),
    repatriationCountries: List<String> = emptyList(),
    serviceRegions: List<String> = emptyList(),
    country: String? = null,
    details: String? = null,
    verifiedAt: LocalDate = FIXTURE_VERIFIED_AT,
    withdrawn: Boolean = false,
): UUID {
    val content = type !in setOf("MOSQUE", "FUNERAL_HOME")
    return JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO organization (type, managed_by, content_key, content_revision, name, address, commune_nis, region,
                                      location, phones, on_call, services, repatriation_countries, service_regions, country,
                                      details, sources, verified_at, withdrawn_at)
            VALUES (:type, :managedBy, :contentKey, :revision, :name, 'Rue Fictive 1, 1000 Bruxelles', :commune, :region,
                    CAST(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326) AS geography), CAST(:phones AS jsonb), :onCall,
                    ARRAY(SELECT jsonb_array_elements_text(CAST(:services AS jsonb))),
                    ARRAY(SELECT jsonb_array_elements_text(CAST(:repatriationCountries AS jsonb))),
                    ARRAY(SELECT jsonb_array_elements_text(CAST(:serviceRegions AS jsonb))), :country,
                    CAST(:details AS jsonb), CAST(:sources AS jsonb), :verifiedAt,
                    CASE WHEN :withdrawn THEN now() END)
            RETURNING id
            """,
        ).param("type", type)
        .param("managedBy", if (content) "CONTENT" else "BACKOFFICE")
        .param("contentKey", if (content) contentKey ?: keyOf(name) else null)
        .param("revision", if (content) 1 else null)
        .param("name", name)
        .param("commune", commune)
        .param("region", region)
        .param("lat", lat)
        .param("lon", lon)
        .param("phones", phones)
        .param("onCall", onCall)
        .param("services", jsonArray(services))
        .param("repatriationCountries", jsonArray(repatriationCountries))
        .param("serviceRegions", jsonArray(serviceRegions))
        .param("country", country)
        .param("details", details)
        .param("sources", if (content) SOURCES else null)
        .param("verifiedAt", verifiedAt)
        .param("withdrawn", withdrawn)
        .query(UUID::class.java)
        .single()
}

/** Inserts a cemetery managed by the authority [managerKey], which must exist. */
@Suppress("LongParameterList") // One parameter per column a test may set; all have a default.
fun JdbcTemplate.insertCemetery(
    key: String,
    name: String,
    managerKey: String,
    status: String = "EXISTING",
    plotType: String = "MULTIFAITH",
    commune: String = "21001",
    lat: Double? = 50.818,
    lon: Double? = 4.284,
    residents: String = "UNKNOWN",
    residentCommunes: List<String> = emptyList(),
    shroud: String = "UNKNOWN",
    places: Int? = null,
    placesVerifiedAt: LocalDate = FIXTURE_VERIFIED_AT,
    verifiedAt: LocalDate = FIXTURE_VERIFIED_AT,
    withdrawn: Boolean = false,
) {
    JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO cemetery (key, revision, name, commune_nis, manager_key, status, plot_type, location, residents,
                                  resident_communes, concession, concession_bodies, concession_years, shroud, orientation,
                                  places_available, places_sources, places_verified_at, phones, sources, verified_at,
                                  imported_at, withdrawn_at)
            VALUES (:key, 1, :name, :commune, :manager, :status, :plotType,
                    CASE WHEN CAST(:lat AS double precision) IS NULL THEN NULL
                         ELSE CAST(ST_SetSRID(ST_MakePoint(CAST(:lon AS double precision), CAST(:lat AS double precision)), 4326)
                              AS geography) END,
                    :residents, ARRAY(SELECT jsonb_array_elements_text(CAST(:residentCommunes AS jsonb))), 'REQUIRED', 3,
                    '{30,50}', :shroud, 'UNKNOWN', CAST(:places AS integer),
                    CASE WHEN CAST(:places AS integer) IS NULL THEN NULL ELSE CAST(:sources AS jsonb) END,
                    CASE WHEN CAST(:places AS integer) IS NULL THEN NULL ELSE CAST(:placesVerifiedAt AS date) END,
                    CAST(:phones AS jsonb), CAST(:sources AS jsonb), :verifiedAt, now(), CASE WHEN :withdrawn THEN now() END)
            """,
        ).param("key", key)
        .param("name", name)
        .param("commune", commune)
        .param("manager", managerKey)
        .param("status", status)
        .param("plotType", plotType)
        .param("lat", lat)
        .param("lon", lon)
        .param("residents", residents)
        .param("residentCommunes", jsonArray(residentCommunes))
        .param("shroud", shroud)
        .param("places", places)
        .param("placesVerifiedAt", placesVerifiedAt)
        .param("phones", """[{"number": "+3220000005", "label": "CEMETERY"}]""")
        .param("sources", SOURCES)
        .param("verifiedAt", verifiedAt)
        .param("withdrawn", withdrawn)
        .update()
}

/** Removes everything the import wrote (the reports on it go in cascade): the shared database is as Flyway left it. */
fun JdbcTemplate.removeImportedContent() {
    execute("DELETE FROM checklist")
    execute("DELETE FROM cemetery")
    execute("DELETE FROM organization")
    execute("DELETE FROM content_import")
}

private fun keyOf(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

private fun jsonArray(values: List<String>): String = values.joinToString(",", "[", "]") { "\"$it\"" }
