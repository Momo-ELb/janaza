package be.mazipro.janaza.report

import be.mazipro.janaza.account.AccountWebConfiguration
import be.mazipro.janaza.api.BEARER_AUTH
import be.mazipro.janaza.api.FORBIDDEN_DESCRIPTION
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.api.SIGN_IN_UNAVAILABLE_DESCRIPTION
import be.mazipro.janaza.api.UNAUTHENTICATED_DESCRIPTION
import be.mazipro.janaza.security.FirebaseUid
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

private const val REPORT_ID = "Report id"

/**
 * The reports, as the team reads and decides them (F3, N9, S1; M2-21 spec, section 7). Admins only: `is_admin` is read in
 * the database on every request. The comment is read here only, by the team, never copied anywhere else.
 */
@RestController
@RequestMapping("/api/v1/admin/reports")
@Tag(name = "Admin: reports")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(
    responseCode = "401",
    description = UNAUTHENTICATED_DESCRIPTION,
    headers = [Header(name = "WWW-Authenticate", description = "Bearer", schema = Schema(type = "string"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "403",
    description = FORBIDDEN_DESCRIPTION,
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "503",
    description = SIGN_IN_UNAVAILABLE_DESCRIPTION,
    headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
class ReportModerationController(
    private val service: ReportModerationService,
) {
    @Operation(
        summary = "List the reports",
        description =
            "The reports on an announcement first, which the team decides first, then the oldest first, then by id. Never " +
                "the name of the deceased: open the announcement for it. Cursor pagination.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "Invalid status, target, limit or cursor, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "A page of reports")
    @GetMapping
    fun list(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "The reports of this status only; PENDING for the queue")
        @RequestParam(required = false) status: ReportStatus?,
        @Parameter(description = "The reports on an announcement, or on a directory entry, only")
        @RequestParam(required = false) target: ReportQueue?,
        @Parameter(
            description = "Page size, from 1 to 100. Default: 50.",
            schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
        )
        @RequestParam(defaultValue = "50") limit: Int,
        @Parameter(description = "Opaque cursor from the previous page (pagination.nextCursor)")
        @RequestParam(required = false) cursor: String?,
    ): AdminReportPage = service.queue(uid, status, target, limit, cursor)

    @Operation(
        summary = "Decide a report",
        description =
            "ACCEPTED or REJECTED. On an announcement, the comment is erased at once (S1); on a directory entry, it stays " +
                "until its purge, 90 days after the report. Deciding withdraws and masks nothing: use the routes of the " +
                "announcement. The body is limited to ${AccountWebConfiguration.MAX_BODY_BYTES} bytes and unknown properties " +
                "are rejected.",
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "The id is not a UUID, a status other than ACCEPTED or REJECTED, an unknown property, or malformed JSON (on " +
                "`body`), reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = REPORT_NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "The report is already decided (/problems/conflict)",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "413",
        description = "Body larger than ${AccountWebConfiguration.MAX_BODY_BYTES} bytes",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "415",
        description = "Body in another format than application/json",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The report, decided")
    @PostMapping("/{id}/decision")
    fun decide(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = REPORT_ID) @PathVariable id: UUID,
        @RequestBody request: ReportDecisionRequest,
    ): AdminReportView = service.decide(uid, id, request)

    @Operation(
        summary = "Erase the comment of a report",
        description =
            "The button \"erase the comment\": a comment that holds a name or a phone number is erased at once, whatever " +
                "the status of the report. Idempotent.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = REPORT_NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "204", description = "The comment is erased")
    @DeleteMapping("/{id}/comment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun eraseComment(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = REPORT_ID) @PathVariable id: UUID,
    ) {
        service.eraseComment(uid, id)
    }
}
