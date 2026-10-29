package be.mazipro.janaza.checklist

import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.CACHE_CONTROL_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.ETAG_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.IF_NONE_MATCH_DESCRIPTION
import be.mazipro.janaza.api.ContentCacheConfiguration.Companion.NOT_MODIFIED_DESCRIPTION
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.api.revalidated
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.view.ChecklistView
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** The checklists of the 72 hours, read only: they are imported from content/ and never edited through the API (ADR 0006). */
@RestController
@RequestMapping("/api/v1/checklists")
@Tag(name = "Checklists")
class ChecklistController(
    private val service: ChecklistService,
) {
    @Operation(
        summary = "Get the checklist of a region and a destination",
        description =
            "The steps of the 72 hours after a death (A1, A2), with their sources, verification dates and reviewers (N10, " +
                "N11), in the requested language: a translation is served only once reviewed, otherwise the French text, " +
                "and fallback says so. For UNDECIDED, the summaries of the other destinations of the region (A6). " +
                "Revalidate a kept copy with If-None-Match.",
    )
    @Parameter(
        name = "If-None-Match",
        `in` = ParameterIn.HEADER,
        description = IF_NONE_MATCH_DESCRIPTION,
        schema = Schema(type = "string"),
    )
    @ApiResponse(
        responseCode = "200",
        description = "The checklist",
        headers = [
            Header(name = "ETag", description = ETAG_DESCRIPTION, schema = Schema(type = "string")),
            Header(name = "Cache-Control", description = CACHE_CONTROL_DESCRIPTION, schema = Schema(type = "string")),
        ],
    )
    @ApiResponse(responseCode = "304", description = NOT_MODIFIED_DESCRIPTION, content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Unknown region or destination, lang missing or unknown",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No checklist to serve for this region and destination yet: the same answer whatever the reason",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping("/{region}/{destination}")
    fun checklist(
        @Parameter(description = "Region of the death") @PathVariable region: Region,
        @Parameter(description = "Burial in Belgium, repatriation, or not decided yet") @PathVariable destination: Destination,
        @Parameter(description = LANG_DESCRIPTION) @RequestParam lang: Language,
    ): ResponseEntity<ChecklistView> = revalidated(service.checklist(region, destination, lang))

    companion object {
        /** Documentation of the lang parameter of the content routes. */
        const val LANG_DESCRIPTION =
            "Language of the texts: FR, NL, AR or TR. Required, so that a forgotten parameter never serves French to a " +
                "family that reads Arabic without anyone noticing."
    }
}
