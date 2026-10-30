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
    /** Error report in two taps on a directory entry (B6). */
    @Operation(
        summary = "Report an error on a directory entry",
        description =
            "Anonymous: no account, and neither the IP address, the user agent nor a device id is stored; an " +
                "Authorization header is ignored. The body is limited to ${ReportWebConfiguration.MAX_BODY_BYTES} bytes " +
                "and unknown properties are rejected. Rate limits: per IP address at the reverse proxy, then " +
                "${ReportRateLimiter.GLOBAL_LIMIT} requests per minute in total, invalid ones included, and " +
                "${ReportRateLimiter.TARGET_LIMIT} " +
                "reports per hour on the same entry; beyond them the API answers 429 with a Retry-After header. The " +
                "report waits for moderation in the back office and never changes an entry by itself.",
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "No target or several, unknown or withdrawn entry, any announcement (until announcements come), missing or " +
                "unknown type or type of another kind of target, comment too long, not valid text or sent with " +
                "NAME_WITHOUT_CONSENT, unknown property (on `body` when its name does not look like a property name), or " +
                "malformed JSON (on `body`). Every error at once; never quotes a value received.",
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
        description = "Too many reports, in total or on this entry: retry after the number of seconds in Retry-After",
        headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "201", description = "Report recorded, pending moderation")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @RequestBody request: ReportRequest,
    ): Report = service.create(request)
}
