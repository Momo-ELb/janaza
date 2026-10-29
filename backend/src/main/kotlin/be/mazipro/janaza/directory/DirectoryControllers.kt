package be.mazipro.janaza.directory

import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.CACHE_CONTROL_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.ETAG_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.IF_NONE_MATCH_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.NOT_MODIFIED_DESCRIPTION
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.api.revalidated
import be.mazipro.janaza.checklist.ChecklistController.Companion.LANG_DESCRIPTION
import be.mazipro.janaza.content.Language
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springdoc.core.annotations.ParameterObject
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// The directory, public and read only (ADR 0006, point 7): mosques and funeral homes come from the back office (M2-27,
// under /api/v1/admin/), the other entries from content/ (M2-12). Every answer carries an ETag to revalidate a kept copy.

private const val LIST_DESCRIPTION =
    "Sorted by distance around lat/lon, else by name, then by id. A withdrawn entry is never listed. A filter leaves out " +
        "only what is known not to fit: an UNKNOWN condition never hides an entry. Cursor pagination; the app walks " +
        "every page without filter to keep the directory offline (N4), and revalidates the first one with If-None-Match."

@RestController
@RequestMapping("/api/v1/organizations")
@Tag(name = "Directory")
class OrganizationController(
    private val service: OrganizationService,
) {
    @Operation(
        summary = "Search organizations",
        description = "Mosques, funeral homes, communes, intercommunales and consulates (B2 to B4, A5). $LIST_DESCRIPTION",
    )
    @Parameter(
        name = "If-None-Match",
        `in` = ParameterIn.HEADER,
        description = IF_NONE_MATCH_DESCRIPTION,
        schema = Schema(type = "string"),
    )
    @ApiResponse(
        responseCode = "200",
        description = "Organizations, closest or by name first",
        headers = [
            Header(name = "ETag", description = ETAG_DESCRIPTION, schema = Schema(type = "string")),
            Header(name = "Cache-Control", description = CACHE_CONTROL_DESCRIPTION, schema = Schema(type = "string")),
        ],
    )
    @ApiResponse(responseCode = "304", description = NOT_MODIFIED_DESCRIPTION, content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Invalid or inconsistent parameters, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping
    fun search(
        @ParameterObject params: OrganizationSearchParams,
    ): ResponseEntity<OrganizationPage> = revalidated(service.search(params))

    @Operation(summary = "Get an organization", description = "The same entry as in the list, without distance.")
    @Parameter(
        name = "If-None-Match",
        `in` = ParameterIn.HEADER,
        description = IF_NONE_MATCH_DESCRIPTION,
        schema = Schema(type = "string"),
    )
    @ApiResponse(
        responseCode = "200",
        description = "The organization",
        headers = [
            Header(name = "ETag", description = ETAG_DESCRIPTION, schema = Schema(type = "string")),
            Header(name = "Cache-Control", description = CACHE_CONTROL_DESCRIPTION, schema = Schema(type = "string")),
        ],
    )
    @ApiResponse(responseCode = "304", description = NOT_MODIFIED_DESCRIPTION, content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID, lang missing or unknown",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No active organization with this id",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping("/{id}")
    fun detail(
        @Parameter(description = "Organization id") @PathVariable id: UUID,
        @Parameter(description = LANG_DESCRIPTION) @RequestParam lang: Language,
    ): ResponseEntity<OrganizationView> = revalidated(service.detail(id, lang))
}

@RestController
@RequestMapping("/api/v1/cemeteries")
@Tag(name = "Directory")
class CemeteryController(
    private val service: CemeteryService,
) {
    @Operation(
        summary = "Search cemeteries",
        description =
            "Cemeteries with a Muslim or multi-faith plot (B1, B5), existing ones by default: a planned plot is listed " +
                "only when status asks for it. $LIST_DESCRIPTION",
    )
    @Parameter(
        name = "If-None-Match",
        `in` = ParameterIn.HEADER,
        description = IF_NONE_MATCH_DESCRIPTION,
        schema = Schema(type = "string"),
    )
    @ApiResponse(
        responseCode = "200",
        description = "Cemeteries, closest or by name first",
        headers = [
            Header(name = "ETag", description = ETAG_DESCRIPTION, schema = Schema(type = "string")),
            Header(name = "Cache-Control", description = CACHE_CONTROL_DESCRIPTION, schema = Schema(type = "string")),
        ],
    )
    @ApiResponse(responseCode = "304", description = NOT_MODIFIED_DESCRIPTION, content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Invalid or inconsistent parameters, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping
    fun search(
        @ParameterObject params: CemeterySearchParams,
    ): ResponseEntity<CemeteryPage> = revalidated(service.search(params))

    @Operation(summary = "Get a cemetery", description = "The same entry as in the list, without distance; a planned plot too.")
    @Parameter(
        name = "If-None-Match",
        `in` = ParameterIn.HEADER,
        description = IF_NONE_MATCH_DESCRIPTION,
        schema = Schema(type = "string"),
    )
    @ApiResponse(
        responseCode = "200",
        description = "The cemetery",
        headers = [
            Header(name = "ETag", description = ETAG_DESCRIPTION, schema = Schema(type = "string")),
            Header(name = "Cache-Control", description = CACHE_CONTROL_DESCRIPTION, schema = Schema(type = "string")),
        ],
    )
    @ApiResponse(responseCode = "304", description = NOT_MODIFIED_DESCRIPTION, content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Malformed key, lang missing or unknown",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No active cemetery with this key",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping("/{key}")
    fun detail(
        @Parameter(description = "Cemetery key: lower-case letters, digits and single dashes, 60 characters at most")
        @PathVariable
        @Pattern(regexp = CemeterySearchParams.KEY_PATTERN)
        @Size(max = CemeterySearchParams.MAX_KEY_LENGTH)
        key: String,
        @Parameter(description = LANG_DESCRIPTION) @RequestParam lang: Language,
    ): ResponseEntity<CemeteryView> = revalidated(service.detail(key, lang))
}
