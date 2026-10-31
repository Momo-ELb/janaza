package be.mazipro.janaza.directory

import be.mazipro.janaza.content.CemeteryStatus
import be.mazipro.janaza.content.ConcessionRule
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.content.Orientation
import be.mazipro.janaza.content.PlotType
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.ResidentsRule
import be.mazipro.janaza.content.Shroud
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

// The directory in SQL (M2-13 spec, section 6), as StageKamp's CampSearchRepository: only the active filters in the
// statement, every value a bound parameter, a PostGIS radius and keyset pagination. Withdrawn entries are never read.

/** An organization as stored: its JSON columns (phones, details, sources) as text, read by the service. */
data class OrganizationRow(
    val id: UUID,
    val contentKey: String?,
    val type: OrganizationType,
    val name: String,
    val nameNl: String?,
    val address: String,
    val commune: CommuneRef?,
    val region: Region,
    val location: Location,
    val distanceMeters: Double?,
    val languages: List<String>,
    val phones: String,
    val email: String?,
    val website: String?,
    val onCall: Boolean,
    val washingRoom: Boolean?,
    val services: List<FuneralService>,
    val repatriationCountries: List<String>,
    val serviceRegions: List<Region>,
    val country: String?,
    val details: String?,
    val sources: String?,
    val verifiedAt: LocalDate,
) {
    /** The cursor after this row: by distance from [origin] when the search has one, by name otherwise. */
    fun cursor(origin: GeoCircle?): DirectoryCursor = directoryCursor(distanceMeters, origin, name, id.toString())
}

/** A cemetery as stored, with its commune and its manager. */
data class CemeteryRow(
    val key: String,
    val name: String,
    val nameNl: String?,
    val status: CemeteryStatus,
    val plotType: PlotType,
    val commune: CommuneRef,
    val region: Region,
    val manager: ManagerView,
    val address: String?,
    val location: Location?,
    val distanceMeters: Double?,
    val residents: ResidentsRule,
    val residentCommunes: List<String>,
    val concession: ConcessionRule,
    val concessionBodies: Int?,
    val concessionYears: List<Int>,
    val shroud: Shroud,
    val orientation: Orientation,
    val placesAvailable: Int?,
    val placesSources: String?,
    val placesVerifiedAt: LocalDate?,
    val phones: String,
    val email: String?,
    val website: String?,
    val note: String?,
    val sources: String,
    val verifiedAt: LocalDate,
) {
    /** The cursor after this row: by distance from [origin] when the search has one, by name otherwise. */
    fun cursor(origin: GeoCircle?): DirectoryCursor = directoryCursor(distanceMeters, origin, name, key)
}

@Repository
class OrganizationRepository(
    private val jdbc: JdbcClient,
) {
    /** Up to `limit + 1` organizations, so that the caller knows whether another page exists. */
    fun search(query: OrganizationQuery): List<OrganizationRow> {
        val params = mutableMapOf<String, Any>("limit" to query.limit + 1)
        val distance = query.origin?.let { distanceTo(it, "o.location", params) } ?: NO_DISTANCE
        val conditions =
            buildList {
                add("o.withdrawn_at IS NULL")
                query.origin?.let { add("ST_DWithin(o.location, $ORIGIN, :radius)") }
                if (query.types.isNotEmpty()) {
                    params["types"] = query.types.map { it.name }
                    add("o.type IN (:types)")
                }
                query.region?.let {
                    params["region"] = it.name
                    // B3: a funeral home is listed in the regions it serves too.
                    add("(o.region = :region OR :region = ANY (o.service_regions))")
                }
                query.commune?.let {
                    params["commune"] = it
                    add("o.commune_nis = :commune")
                }
                query.country?.let {
                    params["country"] = it
                    // A5, B4: the consulate of the country, or a funeral home that repatriates there.
                    add("((o.type = 'CONSULATE' AND o.country = :country) OR :country = ANY (o.repatriation_countries))")
                }
                if (query.onCall) add("o.on_call")
            }
        val sql =
            """
            SELECT * FROM (
                SELECT $ORGANIZATION_COLUMNS, $distance AS distance_m
                FROM organization o LEFT JOIN commune cm ON cm.nis_code = o.commune_nis
                WHERE ${conditions.joinToString(" AND ")}
            ) m
            WHERE ${keyset(query.cursor, query.origin != null, "m.id", "CAST(:cursorId AS uuid)", params)}
            ORDER BY ${if (query.origin != null) "m.distance_m" else "m.name"}, m.id
            LIMIT :limit
            """
        return jdbc
            .sql(sql)
            .params(params)
            .query { rs, _ -> organizationRow(rs) }
            .list()
    }

    /** The active organization [id], or null. */
    fun find(id: UUID): OrganizationRow? =
        jdbc
            .sql(
                """
                SELECT $ORGANIZATION_COLUMNS, $NO_DISTANCE AS distance_m
                FROM organization o LEFT JOIN commune cm ON cm.nis_code = o.commune_nis
                WHERE o.id = :id AND o.withdrawn_at IS NULL
                """,
            ).param("id", id)
            .query { rs, _ -> organizationRow(rs) }
            .optional()
            .orElse(null)

    private fun organizationRow(rs: ResultSet) =
        OrganizationRow(
            id = rs.getObject("id", UUID::class.java),
            contentKey = rs.getString("content_key"),
            type = OrganizationType.valueOf(rs.getString("type")),
            name = rs.getString("name"),
            nameNl = rs.getString("name_nl"),
            address = rs.getString("address"),
            commune = rs.getString("commune_nis")?.let { CommuneRef(it, rs.getString("commune_name_fr"), rs.getString("commune_name_nl")) },
            region = Region.valueOf(rs.getString("region")),
            location = Location(rs.getDouble("lat"), rs.getDouble("lon")),
            distanceMeters = rs.getObject("distance_m") as Double?,
            languages = rs.strings("languages"),
            phones = rs.getString("phones"),
            email = rs.getString("email"),
            website = rs.getString("website"),
            onCall = rs.getBoolean("on_call"),
            washingRoom = rs.getObject("washing_room") as Boolean?,
            services = rs.strings("services").map(FuneralService::valueOf),
            repatriationCountries = rs.strings("repatriation_countries"),
            serviceRegions = rs.strings("service_regions").map(Region::valueOf),
            country = rs.getString("country"),
            details = rs.getString("details"),
            sources = rs.getString("sources"),
            verifiedAt = rs.getObject("verified_at", LocalDate::class.java),
        )

    private companion object {
        const val ORGANIZATION_COLUMNS =
            """
            o.id, o.content_key, o.type, o.name, o.name_nl, o.address, o.commune_nis, cm.name_fr AS commune_name_fr,
            cm.name_nl AS commune_name_nl, o.region, ST_Y(o.location::geometry) AS lat, ST_X(o.location::geometry) AS lon,
            o.languages, o.phones::text AS phones, o.email, o.website, o.on_call, o.washing_room, o.services,
            o.repatriation_countries, o.service_regions, o.country, o.details::text AS details, o.sources::text AS sources,
            o.verified_at
            """
    }
}

@Repository
class CemeteryRepository(
    private val jdbc: JdbcClient,
) {
    /** Up to `limit + 1` cemeteries, so that the caller knows whether another page exists. */
    fun search(query: CemeteryQuery): List<CemeteryRow> {
        val params = mutableMapOf<String, Any>("limit" to query.limit + 1, "statuses" to query.statuses.map { it.name })
        val distance = query.origin?.let { distanceTo(it, "c.location", params) } ?: NO_DISTANCE
        val conditions =
            buildList {
                add("c.withdrawn_at IS NULL")
                add("c.status IN (:statuses)")
                // A planned plot without a position is never in a radius: ST_DWithin of NULL is NULL.
                query.origin?.let { add("ST_DWithin(c.location, $ORIGIN, :radius)") }
                if (query.plotTypes.isNotEmpty()) {
                    params["plotTypes"] = query.plotTypes.map { it.name }
                    add("c.plot_type IN (:plotTypes)")
                }
                query.region?.let {
                    params["region"] = it.name
                    add("cm.region = :region")
                }
                query.commune?.let {
                    params["commune"] = it
                    add("c.commune_nis = :commune")
                }
                query.residentOf?.let {
                    params["residentOf"] = it
                    // Only what is known not to fit is left out: UNKNOWN and OPEN always stay (M2-13 spec, section 1).
                    add("NOT (c.residents = 'RESIDENTS_ONLY' AND NOT (:residentOf = ANY (c.resident_communes)))")
                }
                if (query.shroudAllowed) add("c.shroud <> 'NOT_ALLOWED'")
            }
        val sql =
            """
            SELECT * FROM (
                SELECT $CEMETERY_COLUMNS, $distance AS distance_m
                $CEMETERY_FROM
                WHERE ${conditions.joinToString(" AND ")}
            ) m
            WHERE ${keyset(query.cursor, query.origin != null, "m.key", ":cursorId", params)}
            ORDER BY ${if (query.origin != null) "m.distance_m" else "m.name"}, m.key
            LIMIT :limit
            """
        return jdbc
            .sql(sql)
            .params(params)
            .query { rs, _ -> cemeteryRow(rs) }
            .list()
    }

    /** The active cemetery [key], planned or existing, or null. */
    fun find(key: String): CemeteryRow? =
        jdbc
            .sql("SELECT $CEMETERY_COLUMNS, $NO_DISTANCE AS distance_m $CEMETERY_FROM WHERE c.key = :key AND c.withdrawn_at IS NULL")
            .param("key", key)
            .query { rs, _ -> cemeteryRow(rs) }
            .optional()
            .orElse(null)

    private fun cemeteryRow(rs: ResultSet) =
        CemeteryRow(
            key = rs.getString("key"),
            name = rs.getString("name"),
            nameNl = rs.getString("name_nl"),
            status = CemeteryStatus.valueOf(rs.getString("status")),
            plotType = PlotType.valueOf(rs.getString("plot_type")),
            commune = CommuneRef(rs.getString("commune_nis"), rs.getString("commune_name_fr"), rs.getString("commune_name_nl")),
            region = Region.valueOf(rs.getString("commune_region")),
            manager =
                ManagerView(
                    id = rs.getObject("manager_id", UUID::class.java),
                    key = rs.getString("manager_key"),
                    type = OrganizationType.valueOf(rs.getString("manager_type")),
                    name = rs.getString("manager_name"),
                    nameNl = rs.getString("manager_name_nl"),
                    commune =
                        rs.getString("manager_commune_nis")?.let {
                            CommuneRef(it, rs.getString("manager_commune_name_fr"), rs.getString("manager_commune_name_nl"))
                        },
                    region = Region.valueOf(rs.getString("manager_region")),
                ),
            address = rs.getString("address"),
            location = (rs.getObject("lat") as Double?)?.let { Location(it, rs.getDouble("lon")) },
            distanceMeters = rs.getObject("distance_m") as Double?,
            residents = ResidentsRule.valueOf(rs.getString("residents")),
            residentCommunes = rs.strings("resident_communes"),
            concession = ConcessionRule.valueOf(rs.getString("concession")),
            concessionBodies = (rs.getObject("concession_bodies") as Number?)?.toInt(),
            concessionYears = (rs.getArray("concession_years").array as Array<*>).map { (it as Number).toInt() },
            shroud = Shroud.valueOf(rs.getString("shroud")),
            orientation = Orientation.valueOf(rs.getString("orientation")),
            placesAvailable = (rs.getObject("places_available") as Number?)?.toInt(),
            placesSources = rs.getString("places_sources"),
            placesVerifiedAt = rs.getObject("places_verified_at", LocalDate::class.java),
            phones = rs.getString("phones"),
            email = rs.getString("email"),
            website = rs.getString("website"),
            note = rs.getString("note"),
            sources = rs.getString("sources"),
            verifiedAt = rs.getObject("verified_at", LocalDate::class.java),
        )

    private companion object {
        const val CEMETERY_COLUMNS =
            """
            c.key, c.name, c.name_nl, c.status, c.plot_type, c.commune_nis, cm.name_fr AS commune_name_fr,
            cm.name_nl AS commune_name_nl, cm.region AS commune_region, mg.id AS manager_id, mg.content_key AS manager_key,
            mg.type AS manager_type, mg.name AS manager_name, mg.name_nl AS manager_name_nl,
            mg.commune_nis AS manager_commune_nis, mgc.name_fr AS manager_commune_name_fr,
            mgc.name_nl AS manager_commune_name_nl, mg.region AS manager_region, c.address,
            ST_Y(c.location::geometry) AS lat, ST_X(c.location::geometry) AS lon, c.residents, c.resident_communes,
            c.concession, c.concession_bodies, c.concession_years, c.shroud, c.orientation, c.places_available,
            c.places_sources::text AS places_sources, c.places_verified_at, c.phones::text AS phones, c.email, c.website,
            c.note::text AS note, c.sources::text AS sources, c.verified_at
            """
        const val CEMETERY_FROM =
            """
            FROM cemetery c
            JOIN commune cm ON cm.nis_code = c.commune_nis
            JOIN organization mg ON mg.content_key = c.manager_key
            LEFT JOIN commune mgc ON mgc.nis_code = mg.commune_nis
            """
    }
}

/** The origin of a search by position, as a geography point; the parameters :lat and :lon. */
private const val ORIGIN = "CAST(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326) AS geography)"

private const val NO_DISTANCE = "CAST(NULL AS double precision)"

/** The distance in metres from [origin] to [column], binding the parameters of the circle into [params]. */
private fun distanceTo(
    origin: GeoCircle,
    column: String,
    params: MutableMap<String, Any>,
): String {
    params["lat"] = origin.lat
    params["lon"] = origin.lon
    params["radius"] = origin.radiusMeters
    return "ST_Distance($column, $ORIGIN)"
}

private fun directoryCursor(
    distanceMeters: Double?,
    origin: GeoCircle?,
    name: String,
    id: String,
): DirectoryCursor =
    if (distanceMeters != null && origin != null) {
        DirectoryCursor.ByDistance(distanceMeters, origin.lat, origin.lon, id)
    } else {
        DirectoryCursor.ByName(name, id)
    }

/** The rows after [cursor] in the order of the search: by distance, or by name in the collation of the database. */
private fun keyset(
    cursor: DirectoryCursor?,
    byDistance: Boolean,
    idColumn: String,
    cursorId: String,
    params: MutableMap<String, Any>,
): String {
    if (cursor == null) return "true"
    params["cursorId"] = cursor.id
    params["cursorKey"] =
        when (cursor) {
            is DirectoryCursor.ByDistance -> cursor.distanceMeters
            is DirectoryCursor.ByName -> cursor.name
        }
    return "(${if (byDistance) "m.distance_m" else "m.name"}, $idColumn) > (:cursorKey, $cursorId)"
}

private fun ResultSet.strings(column: String): List<String> = (getArray(column).array as Array<*>).map { it.toString() }
