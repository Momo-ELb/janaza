package be.mazipro.janaza.report

import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping(ReportWebConfiguration.REPORTS_PATH)
@Tag(name = "Reports")
class ReportController(
    private val service: ReportService,
) {
    /** Error report in two taps on a directory entry (B6), or on an announcement (C6, N9). */
    @Operation(
        summary = "Report an error on a directory entry or an announcement",
        description =
            "Anonymous: no account, and neither the IP address, the user agent nor a device id is stored; an " +
                "Authorization header is ignored. The body is limited to ${ReportWebConfiguration.MAX_BODY_BYTES} bytes " +
                "and unknown properties are rejected. An announcement is named by the id of its short link. On an " +
                "announcement whose name is shown, NAME_WITHOUT_CONSENT masks the name at once; the answer does not say so. " +
                "Rate limits: per IP address at the reverse proxy, then ${ReportRateLimiter.GLOBAL_LIMIT} requests per " +
                "minute in each of three buckets, invalid ones included: a valid NAME_WITHOUT_CONSENT on an announcement " +
                "whose name is shown; the other reports that name a published announcement, each one at most " +
                "${ReportRateLimiter.TARGET_LIMIT} times an hour; and all the others. Then " +
                "${ReportRateLimiter.TARGET_LIMIT} reports per hour on the same entry, but a NAME_WITHOUT_CONSENT that " +
                "masks a name. Beyond them the " +
                "API answers 429 with a Retry-After header and the e-mail address of the team (teamContact). The report " +
                "waits for moderation in the back office and never changes a directory entry by itself.",
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "No target or several, unknown or withdrawn entry, an announcement unknown, expired, withdrawn or unpublished " +
                "or a malformed short id (the same answer), missing or unknown type or type of another kind of target, " +
                "comment too long, not valid text or sent with NAME_WITHOUT_CONSENT, unknown property (on `body` when its " +
                "name does not look like a property name), or malformed JSON (on `body`). Every error at once; never quotes " +
                "a value received.",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "413",
        description = "Body larger than ${ReportWebConfiguration.MAX_BODY_BYTES} bytes",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "415",
        description = "Body in another format than application/json",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "429",
        description =
            "Too many reports, in the bucket of the request or on this entry: retry after the number of seconds in " +
                "Retry-After, or write to the team (teamContact)",
        headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = ReportLimitProblem::class))],
    )
    @ApiResponse(responseCode = "201", description = "Report recorded, pending moderation")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @RequestBody request: ReportRequest,
    ): Report = service.create(request)
}

@Schema(description = "The team, whom a family can write to when its report is refused (S4)")
data class TeamContactView(
    @Schema(example = "equipe@janaza.invalid")
    val email: String,
)

/** The 429 of the report route (S4): an RFC 9457 problem with the teamContact extension. Documentation only. */
@Schema(name = "ReportLimitProblem", description = "RFC 9457 problem details, with the e-mail address of the team")
data class ReportLimitProblem(
    @Schema(description = "Problem type", example = "/problems/too-many-requests")
    val type: String,
    @Schema(example = "Too many requests")
    val title: String,
    @Schema(description = "HTTP status code", example = "429")
    val status: Int,
    @Schema(description = "Human-readable explanation", example = "Too many reports received, retry later")
    val detail: String,
    @Schema(description = "Path of the request", example = "/api/v1/reports")
    val instance: String,
    val teamContact: TeamContactView,
)
