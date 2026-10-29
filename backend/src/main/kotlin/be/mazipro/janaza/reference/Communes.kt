package be.mazipro.janaza.reference

import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.CACHE_CONTROL_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.ETAG_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.IF_NONE_MATCH_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.NOT_MODIFIED_DESCRIPTION
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.api.revalidated
import be.mazipro.janaza.content.Region
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

// GET /api/v1/communes (M2-13 spec, section 4), ported from StageKamp's ReferenceController: a short reference list,
// not paginated, to choose a commune (search B5, commune of the death for the call A5).

data class Commune(
    @Schema(description = "Official REFNIS code (Statbel)", example = "21001")
    val nisCode: String,
    @Schema(example = "Anderlecht")
    val nameFr: String,
    @Schema(example = "Anderlecht")
    val nameNl: String?,
    val region: Region,
)

/** Response of GET /api/v1/communes. */
data class CommuneList(
    val data: List<Commune>,
)

@Repository
class CommuneRepository(
    private val jdbc: JdbcClient,
) {
    /** The communes of [region], or all of them, by French name. */
    fun findCommunes(region: Region?): List<Commune> {
        val params = mutableMapOf<String, Any>()
        val condition =
            region?.let {
                params["region"] = it.name
                "region = :region"
            } ?: "true"
        return jdbc
            .sql("SELECT nis_code, name_fr, name_nl, region FROM commune WHERE $condition ORDER BY name_fr, nis_code")
            .params(params)
            .query { rs, _ ->
                Commune(
                    nisCode = rs.getString("nis_code"),
                    nameFr = rs.getString("name_fr"),
                    nameNl = rs.getString("name_nl"),
                    region = Region.valueOf(rs.getString("region")),
                )
            }.list()
    }
}

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Reference data")
class CommuneController(
    private val repository: CommuneRepository,
) {
    @Operation(
        summary = "List communes",
        description =
            "Communes with their French and Dutch names, sorted by French name. Short reference list: not paginated, " +
                "unlike the other lists. Revalidate a kept copy with If-None-Match.",
    )
    @Parameter(
        name = "If-None-Match",
        `in` = ParameterIn.HEADER,
        description = IF_NONE_MATCH_DESCRIPTION,
        schema = Schema(type = "string"),
    )
    @ApiResponse(
        responseCode = "200",
        description = "Communes by French name",
        headers = [
            Header(name = "ETag", description = ETAG_DESCRIPTION, schema = Schema(type = "string")),
            Header(name = "Cache-Control", description = CACHE_CONTROL_DESCRIPTION, schema = Schema(type = "string")),
        ],
    )
    @ApiResponse(responseCode = "304", description = NOT_MODIFIED_DESCRIPTION, content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Unknown region",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping("/communes")
    fun communes(
        @Parameter(description = "Region of the communes: BRUSSELS, FLANDERS or WALLONIA.")
        @RequestParam(required = false)
        region: Region?,
    ): ResponseEntity<CommuneList> = revalidated(CommuneList(repository.findCommunes(region)))
}
