package be.mazipro.janaza.publisher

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
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

private const val PUBLISHER_ID = "Publisher id"
private const val NOT_FOUND = "No publisher has this id"

/**
 * The publishers, as the team creates and manages them (D2, E1, N7; M2-15 spec, section 5.3). Admins only: `is_admin` is
 * read in the database on every request. Each change is audited, never with a value.
 */
@RestController
@RequestMapping("/api/v1/admin/publishers")
@Tag(name = "Admin: publishers")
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
class AdminPublisherController(
    private val service: AdminPublisherService,
) {
    @Operation(
        summary = "Create a publisher",
        description =
            "After the manual verification of the organization and of its reference person (D2). The publisher is verified " +
                "for 12 months. The answer holds an invitation code valid 72 hours, shown once: the team reads it to the " +
                "person, who types it in the portal (POST /api/v1/me/invitation). The body is limited to " +
                "${AccountWebConfiguration.MAX_BODY_BYTES} bytes and unknown properties are rejected.",
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "Missing or invalid field, unknown or withdrawn organization or one that is neither a mosque nor a funeral " +
                "home, unknown property, or malformed JSON (on `body`). Every error at once; never quotes a value received.",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "413",
        description = "Body larger than ${AccountWebConfiguration.MAX_BODY_BYTES} bytes",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "201", description = "The publisher, and its invitation code")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @AuthenticationPrincipal uid: FirebaseUid,
        @RequestBody request: CreatePublisherRequest,
    ): PublisherCreated = service.create(uid, request)

    @Operation(summary = "List the publishers", description = "The most recently created first, then by id. Cursor pagination.")
    @ApiResponse(
        responseCode = "400",
        description = "Invalid organization id, limit or cursor",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "A page of publishers")
    @GetMapping
    fun list(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "The publishers of this organization only")
        @RequestParam(required = false) organizationId: UUID?,
        @Parameter(
            description = "Page size, from 1 to ${AdminPublisherService.MAX_LIMIT}. Default: ${AdminPublisherService.DEFAULT_LIMIT}.",
            schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
        )
        @RequestParam(defaultValue = "50") limit: Int,
        @Parameter(description = "Opaque cursor from the previous page (pagination.nextCursor)")
        @RequestParam(required = false) cursor: String?,
    ): AdminPublisherPage = service.list(uid, organizationId, limit, cursor)

    @Operation(summary = "Get a publisher")
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The publisher")
    @GetMapping("/{id}")
    fun get(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = PUBLISHER_ID) @PathVariable id: UUID,
    ): AdminPublisherView = service.get(uid, id)

    @Operation(
        summary = "Issue a new invitation code",
        description =
            "For a publisher never linked to an account, whose invitation was not redeemed in time: the previous code no " +
                "longer works. The new code is valid 72 hours and shown once. A publisher whose account was deleted is not " +
                "linked again: create a new one.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description =
            "The publisher is or was linked to an account, or is revoked, past its verification or purged (/problems/conflict)",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "201", description = "The new invitation code")
    @PostMapping("/{id}/invitation")
    @ResponseStatus(HttpStatus.CREATED)
    fun renewInvitation(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = PUBLISHER_ID) @PathVariable id: UUID,
    ): InvitationCodeView = service.renewInvitation(uid, id)

    @Operation(
        summary = "Confirm a publisher",
        description =
            "After its test announcement made with the team (E1) by the linked account, after it redeemed the code: it may " +
                "then publish real announcements. Idempotent: a confirmed publisher stays as it is.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description =
            "The publisher is not active, or its test announcement has not been made by the linked account (/problems/conflict)",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The confirmed publisher")
    @PostMapping("/{id}/trust")
    fun trust(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = PUBLISHER_ID) @PathVariable id: UUID,
    ): AdminPublisherView = service.trust(uid, id)

    @Operation(
        summary = "Revoke a publisher",
        description =
            "Its account loses access to the portal at its next request, and its reference person and invitation code are " +
                "erased at once. Its published announcements stay: withdraw them one by one if need be. Idempotent.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The revoked publisher")
    @PostMapping("/{id}/revocation")
    fun revoke(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = PUBLISHER_ID) @PathVariable id: UUID,
    ): AdminPublisherView = service.revoke(uid, id)
}
