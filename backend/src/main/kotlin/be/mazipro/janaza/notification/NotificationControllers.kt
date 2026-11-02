package be.mazipro.janaza.notification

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
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

private const val LIST_DESCRIPTION =
    "The newest first, then by id. Identifiers only: open the announcement for the rest. Cursor pagination."
private const val UNREAD = "true: the unread ones only; false: the read ones only"
private const val LIMIT = "Page size, from 1 to 100. Default: 50."
private const val CURSOR = "Opaque cursor from the previous page (pagination.nextCursor)"
private const val NOTIFICATION_ID = "Notification id"

/** The internal notifications of the team (C6, N9; M2-21 spec, section 8): withdrawals, masked names, reports. */
@RestController
@RequestMapping("/api/v1/admin/notifications")
@Tag(name = "Admin: notifications")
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
class TeamNotificationController(
    private val service: NotificationInboxService,
) {
    @Operation(summary = "List the team's notifications", description = LIST_DESCRIPTION)
    @ApiResponse(
        responseCode = "400",
        description = "Invalid unread, limit or cursor, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "A page of notifications")
    @GetMapping
    fun list(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = UNREAD) @RequestParam(required = false) unread: Boolean?,
        @Parameter(
            description = LIMIT,
            schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
        )
        @RequestParam(defaultValue = "50") limit: Int,
        @Parameter(description = CURSOR) @RequestParam(required = false) cursor: String?,
    ): TeamNotificationPage = service.team(uid, unread, limit, cursor)

    @Operation(summary = "Mark a notification of the team read", description = "Idempotent: a read notification stays as it is.")
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No notification of the team has this id",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "204", description = "Read")
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun read(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = NOTIFICATION_ID) @PathVariable id: UUID,
    ) {
        service.markTeamRead(uid, id)
    }
}

/**
 * The internal notifications of a publisher (M2-21 spec, section 8): those written for the organizations it is an active
 * publisher of, as the organization that published the announcement, never as its mosque (P6).
 */
@RestController
@RequestMapping("/api/v1/publisher/notifications")
@Tag(name = "Publisher: notifications")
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
class PublisherNotificationController(
    private val service: NotificationInboxService,
) {
    @Operation(
        summary = "List the notifications of the organizations",
        description = "Those of the organizations the account publishes for. $LIST_DESCRIPTION",
    )
    @ApiResponse(
        responseCode = "400",
        description = "Invalid unread, limit or cursor, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "A page of notifications")
    @GetMapping
    fun list(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = UNREAD) @RequestParam(required = false) unread: Boolean?,
        @Parameter(
            description = LIMIT,
            schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
        )
        @RequestParam(defaultValue = "50") limit: Int,
        @Parameter(description = CURSOR) @RequestParam(required = false) cursor: String?,
    ): NotificationPage = service.publisher(uid, unread, limit, cursor)

    @Operation(summary = "Mark a notification read", description = "Idempotent: a read notification stays as it is.")
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No notification of the organizations of the account has this id",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "204", description = "Read")
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun read(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = NOTIFICATION_ID) @PathVariable id: UUID,
    ) {
        service.markPublisherRead(uid, id)
    }
}
