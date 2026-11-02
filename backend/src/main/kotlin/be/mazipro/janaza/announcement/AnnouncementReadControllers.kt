package be.mazipro.janaza.announcement

import be.mazipro.janaza.announcement.view.AdminAnnouncementPage
import be.mazipro.janaza.announcement.view.AdminAnnouncementView
import be.mazipro.janaza.announcement.view.AnnouncementPageView
import be.mazipro.janaza.announcement.view.PublisherAnnouncementPage
import be.mazipro.janaza.announcement.view.PublisherAnnouncementView
import be.mazipro.janaza.api.BEARER_AUTH
import be.mazipro.janaza.api.FORBIDDEN_DESCRIPTION
import be.mazipro.janaza.api.INTERNAL_TOKEN_AUTH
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
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

private const val LIMIT_DESCRIPTION = "Page size, from 1 to $MAX_LIST_LIMIT. Default: $DEFAULT_LIST_LIMIT."
private const val CURSOR_DESCRIPTION = "Opaque cursor from the previous page (pagination.nextCursor)"
private const val UUID_ONLY = "The id is not a UUID"
private const val NO_STORE = "no-store: an answer that carries an announcement is never kept by a cache (ADR 0004, point 11)"

private const val PAGE_NOT_FOUND =
    "No internal token or a wrong one, or a short id that is malformed, unknown, of a draft, or of an announcement expired " +
        "or past its end: the same answer as an unknown route in every case"

/**
 * The public page of an announcement /{shortId} (ADR 0005, points 2 and 3; M2-21 spec, section 4), read by the public
 * pages (Astro) through the internal network only, with the internal token (InternalRouteFilter): one of the three doors of
 * the name (ADR 0003, point 4). No rate limit here: the reverse proxy limits /{shortId} by IP address (M2-37), and a global
 * bucket of the backend would let one client block every page.
 */
@RestController
@RequestMapping("/api/v1/internal/announcements")
@Tag(name = "Internal: announcement page")
@SecurityRequirement(name = INTERNAL_TOKEN_AUTH)
class InternalAnnouncementController(
    private val service: AnnouncementReadService,
) {
    @Operation(
        summary = "Read the page of an announcement",
        description =
            "What the page /{shortId} shows: the name until nameVisibleUntil only, null for an anonymous announcement or " +
                "after a masking; the button \"published without the family's consent\" is shown only with a name. Neither " +
                "the id of the announcement, its short id nor its publisher. The page computes no deadline: it shows these.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The announcement, published and live",
        headers = [Header(name = "Cache-Control", description = NO_STORE, schema = Schema(type = "string"))],
    )
    @ApiResponse(
        responseCode = "404",
        description = PAGE_NOT_FOUND,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "410",
        description = "Withdrawn before its end (/problems/gone: \"$ANNOUNCEMENT_WITHDRAWN\")",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @GetMapping("/{shortId}")
    fun page(
        @Parameter(description = "The id of the short link, 10 letters or digits", schema = Schema(type = "string"))
        @PathVariable shortId: String,
    ): AnnouncementPageView = service.page(shortId)
}

/**
 * The private log of a publisher (C5; M2-21 spec, section 5): every announcement of the organizations it is an active
 * publisher of, chosen by announcement.organization_id, never by mosque_id (P6), whatever its status, purged rows
 * included, until the hourly job deletes them 12 months after the prayer. The name until name_expires_at only; never the
 * withdrawal link, shown once at the publication.
 */
@RestController
@RequestMapping(PublisherAnnouncementController.PATH)
@Tag(name = "Publisher: announcements")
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
class PublisherAnnouncementLogController(
    private val service: AnnouncementReadService,
) {
    @Operation(
        summary = "List the private log",
        description =
            "The announcements of the organizations the account publishes for, whatever their status, purged ones included " +
                "(the date, the prayer, the mosque, the kind of burial, the status and the timestamps stay 12 months after " +
                "the prayer). By prayer date, then id, both descending. Cursor pagination.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "Invalid organization id, status, limit or cursor, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "A page of the private log")
    @GetMapping
    fun list(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "One of the organizations of the account only; another one gives an empty list")
        @RequestParam(required = false) organizationId: UUID?,
        @Parameter(description = "The announcements of this status only")
        @RequestParam(required = false) status: AnnouncementStatus?,
        @Parameter(
            description = LIMIT_DESCRIPTION,
            schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
        )
        @RequestParam(defaultValue = "50") limit: Int,
        @Parameter(description = CURSOR_DESCRIPTION)
        @RequestParam(required = false) cursor: String?,
    ): PublisherAnnouncementPage = service.privateLog(uid, organizationId, status, limit, cursor)

    @Operation(summary = "Get an announcement of the private log", description = "The same view as in the list.")
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No announcement has this id among those of the organizations the account publishes for",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement")
    @GetMapping("/{id}")
    fun get(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "Announcement id") @PathVariable id: UUID,
    ): PublisherAnnouncementView = service.privateLogEntry(uid, id)
}

/**
 * The moderation of the announcements by the team (E1, F3; ADR 0003, point 5; M2-21 spec, section 6): the review after
 * the publication, and the search by short id or by mosque and date, never by name (ADR 0003, pre-mortem 2). An unknown
 * parameter, `name` included, is ignored like any other.
 */
@RestController
@RequestMapping("/api/v1/admin/announcements")
@Tag(name = "Admin: announcements")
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
class AdminAnnouncementModerationController(
    private val service: AnnouncementReadService,
) {
    @Operation(
        summary = "List the announcements",
        description =
            "reviewed=false is the queue of the review after the publication (E1): the published announcements, live, not " +
                "reviewed yet. A new spelling of the name puts an announcement back in it. The filters combine. The most " +
                "recently created first, then by id. Cursor pagination.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "Invalid reviewed, status, shortId, mosqueId, prayerDate, limit or cursor, reported together",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "A page of announcements")
    @GetMapping
    @Suppress("LongParameterList") // One parameter per filter of the spec.
    fun list(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "false: the queue of the review (published, live, not reviewed); true: the reviewed ones")
        @RequestParam(required = false) reviewed: Boolean?,
        @Parameter(description = "The announcements of this status only")
        @RequestParam(required = false) status: AnnouncementStatus?,
        @Parameter(description = "The announcement of this short id (10 letters or digits)")
        @RequestParam(required = false) shortId: String?,
        @Parameter(description = "The announcements of this mosque only")
        @RequestParam(required = false) mosqueId: UUID?,
        @Parameter(description = "The announcements of this prayer date only (YYYY-MM-DD)")
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        prayerDate: LocalDate?,
        @Parameter(
            description = LIMIT_DESCRIPTION,
            schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
        )
        @RequestParam(defaultValue = "50") limit: Int,
        @Parameter(description = CURSOR_DESCRIPTION)
        @RequestParam(required = false) cursor: String?,
    ): AdminAnnouncementPage =
        service.moderation(uid, AdminAnnouncementFilter(reviewed, status, shortId, mosqueId, prayerDate), limit, cursor)

    @Operation(summary = "Get an announcement", description = "The same view as in the list, whatever its status.")
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No announcement has this id",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement")
    @GetMapping("/{id}")
    fun get(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "Announcement id") @PathVariable id: UUID,
    ): AdminAnnouncementView = service.get(uid, id)

    @Operation(
        summary = "Review an announcement",
        description =
            "The team's review after the publication (E1): the announcement leaves the queue. Already reviewed: nothing is " +
                "written. A new spelling of the name puts it back in the queue.",
    )
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No announcement has this id",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "The announcement is withdrawn, expired or past its end (/problems/conflict)",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement, reviewed")
    @PostMapping("/{id}/review")
    fun review(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = "Announcement id") @PathVariable id: UUID,
    ): AdminAnnouncementView = service.review(uid, id)
}
