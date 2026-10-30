package be.mazipro.janaza.content.importer

import be.mazipro.janaza.AdvisoryLocks
import be.mazipro.janaza.content.ContentKind
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Region
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

/** The last state of a content file that is imported and not withdrawn: what the next import compares with. */
data class ActiveFile(
    val path: String,
    val kind: ContentKind,
    val contentKey: String,
    val sha256: String,
    /** The format its line was imported with; null for a line imported before V7. */
    val format: ImportFormat? = null,
)

/**
 * What an import maps files with (ADR 0006 and M2-12 spec, amendments of 2026-10-29): the version of the mapping from files
 * to rows, and the fingerprint of the schemas. A file imported with another format is imported again, unchanged or not.
 */
data class ImportFormat(
    val version: Int,
    val schemasSha256: String,
)

/**
 * The tables the import writes (V3 to V5): organizations imported from content/ (`managed_by = CONTENT`), cemeteries,
 * checklists and content_import. Every value is a bound parameter; the JSON of the files is bound as text and cast.
 * Times are the transaction's (`now()`), the same for every row of one import. One function per statement of the import
 * (lock, reads, upserts, withdrawals, the three kinds of lines), hence their number.
 */
@Suppress("TooManyFunctions")
@Repository
class ContentImportRepository(
    private val jdbc: JdbcClient,
) {
    /** Waits for an import in progress on another connection, then holds the lock until the transaction ends. */
    fun lock() {
        jdbc
            .sql("SELECT pg_advisory_xact_lock(:key)::text")
            .param("key", AdvisoryLocks.CONTENT_IMPORT)
            .query(String::class.java)
            .single()
    }

    /** The files whose last state is IMPORTED, by path. A WITHDRAWN or REJECTED file is not active. */
    fun activeFiles(): Map<String, ActiveFile> =
        jdbc
            .sql(
                """
                SELECT path, kind, content_key, result, sha256, format_version, schemas_sha256 FROM (
                    SELECT DISTINCT ON (path) path, kind, content_key, result, sha256, format_version, schemas_sha256
                    FROM content_import
                    WHERE result IN ('IMPORTED', 'WITHDRAWN')
                    ORDER BY path, imported_at DESC, id DESC
                ) last
                WHERE result = 'IMPORTED'
                """,
            ).query { rs, _ ->
                val version = rs.getObject("format_version") as Int?
                val schemas = rs.getString("schemas_sha256")
                ActiveFile(
                    rs.getString("path"),
                    ContentKind.valueOf(rs.getString("kind")),
                    rs.getString("content_key"),
                    rs.getString("sha256"),
                    if (version == null || schemas == null) null else ImportFormat(version, schemas),
                )
            }.list()
            .associateBy { it.path }

    /** The last IMPORTED revision of each path, withdrawn files included: a revision never goes back. */
    fun lastRevisions(): Map<String, Int> =
        jdbc
            .sql("SELECT path, max(revision) AS revision FROM content_import WHERE result = 'IMPORTED' GROUP BY path")
            .query { rs, _ -> rs.getString("path") to rs.getInt("revision") }
            .list()
            .toMap()

    /** Inserts or updates the organization of [row]'s content key. An organization of the back office is never touched. */
    fun upsertOrganization(row: Map<String, Any?>) {
        jdbc
            .sql(
                """
                INSERT INTO organization (type, managed_by, content_key, content_revision, name, name_nl, address, commune_nis,
                                          region, location, phones, email, website, on_call, country, details, sources,
                                          verified_at, withdrawn_at, updated_at)
                VALUES (:type, 'CONTENT', :key, :revision, :name, :nameNl, :address, :commune, :region,
                        CAST(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326) AS geography), CAST(:phones AS jsonb), :email,
                        :website, :onCall, :country, CAST(:details AS jsonb), CAST(:sources AS jsonb), :verifiedAt, NULL, now())
                ON CONFLICT (content_key) DO UPDATE SET
                    type = EXCLUDED.type, content_revision = EXCLUDED.content_revision, name = EXCLUDED.name,
                    name_nl = EXCLUDED.name_nl, address = EXCLUDED.address, commune_nis = EXCLUDED.commune_nis,
                    region = EXCLUDED.region, location = EXCLUDED.location, phones = EXCLUDED.phones, email = EXCLUDED.email,
                    website = EXCLUDED.website, on_call = EXCLUDED.on_call, country = EXCLUDED.country,
                    details = EXCLUDED.details, sources = EXCLUDED.sources, verified_at = EXCLUDED.verified_at,
                    withdrawn_at = NULL, updated_at = now()
                WHERE organization.managed_by = 'CONTENT'
                """,
            ).params(row)
            .update()
    }

    /** Inserts or updates the cemetery of [row]'s key. A planned cemetery may have no position. */
    fun upsertCemetery(row: Map<String, Any?>) {
        jdbc
            .sql(
                """
                INSERT INTO cemetery (key, revision, name, name_nl, commune_nis, manager_key, status, plot_type, address, location,
                                      residents, resident_communes, concession, concession_bodies, concession_years, shroud,
                                      orientation, places_available, places_sources, places_verified_at, phones, email,
                                      website, note, sources, verified_at, imported_at, withdrawn_at)
                VALUES (:key, :revision, :name, :nameNl, :commune, :manager, :status, :plotType, :address,
                        CASE WHEN CAST(:lat AS double precision) IS NULL THEN NULL
                             ELSE CAST(ST_SetSRID(ST_MakePoint(CAST(:lon AS double precision), CAST(:lat AS double precision)), 4326)
                                  AS geography) END,
                        :residents, ARRAY(SELECT jsonb_array_elements_text(CAST(:residentCommunes AS jsonb))), :concession,
                        CAST(:concessionBodies AS smallint),
                        ARRAY(SELECT CAST(jsonb_array_elements_text(CAST(:concessionYears AS jsonb)) AS smallint)), :shroud,
                        :orientation, CAST(:placesAvailable AS integer), CAST(:placesSources AS jsonb),
                        CAST(:placesVerifiedAt AS date), CAST(:phones AS jsonb), :email, :website, CAST(:note AS jsonb),
                        CAST(:sources AS jsonb), :verifiedAt, now(), NULL)
                ON CONFLICT (key) DO UPDATE SET
                    revision = EXCLUDED.revision, name = EXCLUDED.name, name_nl = EXCLUDED.name_nl,
                    commune_nis = EXCLUDED.commune_nis, manager_key = EXCLUDED.manager_key, status = EXCLUDED.status,
                    plot_type = EXCLUDED.plot_type, address = EXCLUDED.address, location = EXCLUDED.location,
                    residents = EXCLUDED.residents, resident_communes = EXCLUDED.resident_communes,
                    concession = EXCLUDED.concession, concession_bodies = EXCLUDED.concession_bodies,
                    concession_years = EXCLUDED.concession_years, shroud = EXCLUDED.shroud,
                    orientation = EXCLUDED.orientation, places_available = EXCLUDED.places_available,
                    places_sources = EXCLUDED.places_sources, places_verified_at = EXCLUDED.places_verified_at,
                    phones = EXCLUDED.phones, email = EXCLUDED.email, website = EXCLUDED.website, note = EXCLUDED.note,
                    sources = EXCLUDED.sources, verified_at = EXCLUDED.verified_at, imported_at = EXCLUDED.imported_at,
                    withdrawn_at = NULL
                """,
            ).params(row)
            .update()
    }

    /** Inserts or replaces the checklist of [row]'s region and destination, with its whole validated file. */
    fun upsertChecklist(row: Map<String, Any?>) {
        jdbc
            .sql(
                """
                INSERT INTO checklist (region, destination, status, revision, content, sha256, imported_at, withdrawn_at)
                VALUES (:region, :destination, :status, :revision, CAST(:content AS jsonb), :sha256, now(), NULL)
                ON CONFLICT (region, destination) DO UPDATE SET
                    status = EXCLUDED.status, revision = EXCLUDED.revision, content = EXCLUDED.content,
                    sha256 = EXCLUDED.sha256, imported_at = EXCLUDED.imported_at, withdrawn_at = NULL
                """,
            ).params(row)
            .update()
    }

    /** Marks the organization imported under [key] withdrawn, without deleting it: reports and announcements may cite it. */
    fun withdrawOrganization(key: String) {
        jdbc
            .sql("UPDATE organization SET withdrawn_at = now(), updated_at = now() WHERE content_key = :key AND managed_by = 'CONTENT'")
            .param("key", key)
            .update()
    }

    fun withdrawCemetery(key: String) {
        jdbc
            .sql("UPDATE cemetery SET withdrawn_at = now() WHERE key = :key")
            .param("key", key)
            .update()
    }

    fun withdrawChecklist(
        region: Region,
        destination: Destination,
    ) {
        jdbc
            .sql("UPDATE checklist SET withdrawn_at = now() WHERE region = :region AND destination = :destination")
            .param("region", region.name)
            .param("destination", destination.name)
            .update()
    }

    /** One IMPORTED line of content_import: [file] at [revision], mapped with [format]. */
    fun recordImported(
        file: ActiveFile,
        revision: Int,
        format: ImportFormat,
        gitCommit: String?,
    ) {
        jdbc
            .sql(
                """
                INSERT INTO content_import (path, kind, content_key, result, sha256, revision, format_version, schemas_sha256,
                                            git_commit, imported_at)
                VALUES (:path, :kind, :key, 'IMPORTED', :sha256, :revision, :formatVersion, :schemasSha256, :gitCommit, now())
                """,
            ).param("path", file.path)
            .param("kind", file.kind.name)
            .param("key", file.contentKey)
            .param("sha256", file.sha256)
            .param("revision", revision)
            .param("formatVersion", format.version)
            .param("schemasSha256", format.schemasSha256)
            .param("gitCommit", gitCommit)
            .update()
    }

    /** One WITHDRAWN line of content_import: no fingerprint, revision nor format. */
    fun recordWithdrawn(
        file: ActiveFile,
        gitCommit: String?,
    ) {
        jdbc
            .sql(
                """
                INSERT INTO content_import (path, kind, content_key, result, git_commit, imported_at)
                VALUES (:path, :kind, :key, 'WITHDRAWN', :gitCommit, now())
                """,
            ).param("path", file.path)
            .param("kind", file.kind.name)
            .param("key", file.contentKey)
            .param("gitCommit", gitCommit)
            .update()
    }

    /** A REJECTED line for [file] and its [errors], once per path and fingerprint: a restart adds no other. */
    fun recordRejected(
        file: ActiveFile,
        errorsJson: String,
        gitCommit: String?,
    ) {
        jdbc
            .sql(
                """
                INSERT INTO content_import (path, kind, content_key, result, sha256, errors, git_commit, imported_at)
                VALUES (:path, :kind, :key, 'REJECTED', :sha256, ARRAY(SELECT jsonb_array_elements_text(CAST(:errors AS jsonb))),
                        :gitCommit, now())
                ON CONFLICT (path, sha256) WHERE result = 'REJECTED' DO NOTHING
                """,
            ).param("path", file.path)
            .param("kind", file.kind.name)
            .param("key", file.contentKey)
            .param("sha256", file.sha256)
            .param("errors", errorsJson)
            .param("gitCommit", gitCommit)
            .update()
    }
}
