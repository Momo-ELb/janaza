package be.mazipro.janaza.announcement

import be.mazipro.janaza.account.AccountWebConfiguration
import be.mazipro.janaza.announcement.view.PublishedAnnouncement
import be.mazipro.janaza.announcement.view.TestAnnouncement
import be.mazipro.janaza.api.BEARER_AUTH
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.api.PublisherNotConfirmedException
import be.mazipro.janaza.api.SIGN_IN_UNAVAILABLE_DESCRIPTION
import be.mazipro.janaza.api.UNAUTHENTICATED_DESCRIPTION
import be.mazipro.janaza.security.FirebaseUid
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI

private const val BAD_REQUEST =
    "Missing or invalid field, an organization the account does not publish for, unknown mosque or cemetery, prayer date " +
        "outside today and the next 10 days in Brussels, JUMUA on another day than Friday, a name without consentName or " +
        "of the wrong format, unknown property, or malformed JSON (on `body`). Every error at once; never quotes a value " +
        "received, the name included."

private const val BODY_LIMIT = "Body larger than ${AccountWebConfiguration.MAX_BODY_BYTES} bytes"

/**
 * The announcements of the publisher portal (C1, C2, E1; M2-17 spec). An active publisher row of the account is read in
 * the database on every request; a real announcement also needs the team's confirmation after the test announcement.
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
    responseCode = "413",
    description = BODY_LIMIT,
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "415",
    description = "Body in another format than application/json",
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "503",
    description = SIGN_IN_UNAVAILABLE_DESCRIPTION,
    headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
class PublisherAnnouncementController(
    private val service: PublisherAnnouncementService,
) {
    @Operation(
        summary = "Publish an announcement",
        description =
            "Published at once, anonymous by default (C2): a name only with consentName and the version of the consent box " +
                "text. The name is never in a notification and is erased the day after the prayer. For a publisher confirmed " +
                "by the team after its test announcement (E1); the team reviews every announcement afterwards. Nothing is " +
                "broadcast yet. The answer holds the family's withdrawal link, returned only here: show it once. The body is " +
                "limited to ${AccountWebConfiguration.MAX_BODY_BYTES} bytes and unknown properties are rejected.",
    )
    @ApiResponse(
        responseCode = "400",
        description = BAD_REQUEST,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "403",
        description =
            "The account has no active publisher row (/problems/forbidden), or the publisher of the organization has not been " +
                "confirmed by the team yet (/problems/publisher-not-confirmed: \"${PublisherNotConfirmedException.DETAIL}\")",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "201",
        description = "The announcement published, its public page and the family's withdrawal link",
        headers = [Header(name = "Location", description = "The URL of the announcement", schema = Schema(type = "string"))],
    )
    @PostMapping
    fun publish(
        @AuthenticationPrincipal uid: FirebaseUid,
        @RequestBody request: AnnouncementRequest,
    ): ResponseEntity<PublishedAnnouncement> {
        val published = service.publish(uid, request)
        return ResponseEntity.created(URI("$PATH/${published.announcement.id}")).body(published)
    }

    @Operation(
        summary = "Make the test announcement",
        description =
            "The test announcement made with the team during the verification (E1): the same body and checks as a " +
                "publication, for any active publisher, confirmed or not, and a name, if any, must be \"Fictif\" or start " +
                "with \"Fictif \". Nothing is published, broadcast nor stored but the time of the test. The answer previews " +
                "the public page and the notification, which never holds the name.",
    )
    @ApiResponse(
        responseCode = "400",
        description = "$BAD_REQUEST In test mode, a name that does not start with \"Fictif\" too.",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "403",
        description = "The account has no active publisher row (/problems/forbidden)",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The time of the test and the previews")
    @PostMapping("/test")
    fun test(
        @AuthenticationPrincipal uid: FirebaseUid,
        @RequestBody request: AnnouncementRequest,
    ): TestAnnouncement = service.test(uid, request)

    companion object {
        const val PATH = "/api/v1/publisher/announcements"
    }
}
