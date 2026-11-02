package be.mazipro.janaza.announcement

import be.mazipro.janaza.account.AccountWebConfiguration
import be.mazipro.janaza.announcement.rules.AnnouncementCorrections
import be.mazipro.janaza.announcement.rules.AnnouncementPatch
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.view.AdminAnnouncementView
import be.mazipro.janaza.announcement.view.PublisherAnnouncementView
import be.mazipro.janaza.announcement.view.WithdrawalLink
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
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.node.ObjectNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as BodyDocumentation

private const val ANNOUNCEMENT_ID = "Announcement id"

private const val PATCH_SUMMARY = "Correct or postpone an announcement"

private const val PATCH_DESCRIPTION =
    "Only the fields sent change; null erases estimatedTime or ceremonyLanguage and is refused elsewhere. The prayer can " +
        "only be postponed, before the end of the prayer day in Brussels and at most 10 days after the creation. The " +
        "spelling of a consented name can be corrected while it is shown, never a name added: the team reviews it again. " +
        "{} changes nothing. The body is limited to ${AccountWebConfiguration.MAX_BODY_BYTES} bytes."

private const val PATCH_BAD_REQUEST =
    "The id is not a UUID, or invalid fields: unknown property, wrong JSON type, null refused, invalid value, " +
        "\"prayerDate: ${AnnouncementCorrections.POSTPONEMENT_ERROR}\", JUMUA on another day than Friday, unknown mosque or " +
        "cemetery, \"deceasedName: ${AnnouncementCorrections.NAME_ADDED_ERROR}\" or " +
        "\"deceasedName: ${AnnouncementCorrections.NAME_ENDED_ERROR}\", or malformed JSON (on `body`). Every error at once; " +
        "never quotes a value received, the name included."

private const val ANONYMISATION_SUMMARY = "Make an announcement anonymous"

private const val ANONYMISATION_DESCRIPTION =
    "Erases the consented name and the consent at once (ADR 0003, point 4), and the comments of the reports on the " +
        "announcement. A name never comes back. Idempotent: an anonymous announcement stays as it is."

private const val WITHDRAWAL_SUMMARY = "Withdraw an announcement"

private const val WITHDRAWAL_DESCRIPTION =
    "Withdrawn and purged at once (ADR 0003, point 6): only the mosque, the date, the prayer and the kind of burial stay, " +
        "in the private log. A mistake is corrected by publishing a new announcement."

private const val CONFLICT = "The announcement is withdrawn, expired or past its end (/problems/conflict)"

private const val UUID_ONLY = "The id is not a UUID"

/**
 * Corrections, anonymisation and withdrawal by the publisher (C5, C6, E3, N5; M2-18 and M2-19 spec, sections 3 to 6),
 * and the new withdrawal link. A publisher reaches the announcements of the organizations it is an active publisher of,
 * never those published for its mosque by another organization (P6).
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
    responseCode = "404",
    description = "No announcement has this id among those of the organizations the account publishes for",
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "409",
    description = CONFLICT,
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "503",
    description = SIGN_IN_UNAVAILABLE_DESCRIPTION,
    headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
class PublisherAnnouncementChangeController(
    private val service: AnnouncementChangeService,
) {
    @Operation(summary = PATCH_SUMMARY, description = PATCH_DESCRIPTION)
    @ApiResponse(
        responseCode = "400",
        description = PATCH_BAD_REQUEST,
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
    @ApiResponse(responseCode = "200", description = "The announcement, corrected")
    @PatchMapping("/{id}")
    fun correct(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
        @BodyDocumentation(content = [Content(schema = Schema(implementation = AnnouncementPatchDocument::class))])
        @RequestBody body: ObjectNode,
    ): PublisherAnnouncementView =
        service.correct(Requester.Publisher(uid), id, AnnouncementPatch.parse(body), AnnouncementViews::forPublisher)

    @Operation(summary = ANONYMISATION_SUMMARY, description = ANONYMISATION_DESCRIPTION)
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement, anonymous")
    @PostMapping("/{id}/anonymisation")
    fun anonymise(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
    ): PublisherAnnouncementView = service.anonymise(Requester.Publisher(uid), id, AnnouncementViews::forPublisher)

    @Operation(summary = WITHDRAWAL_SUMMARY, description = WITHDRAWAL_DESCRIPTION)
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement, withdrawn and purged")
    @PostMapping("/{id}/withdrawal")
    fun withdraw(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
    ): PublisherAnnouncementView = service.withdraw(Requester.Publisher(uid), id, AnnouncementViews::forPublisher)

    @Operation(
        summary = "Issue a new withdrawal link",
        description =
            "For a family that lost its link (C6): the previous link no longer works. Returned here only, never stored " +
                "(only its hash) nor logged: show it once.",
    )
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The new withdrawal link")
    @PostMapping("/{id}/withdrawal-link")
    fun regenerateWithdrawalLink(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
    ): WithdrawalLink = service.regenerateWithdrawalLink(uid, id)
}

/**
 * Corrections, anonymisation and withdrawal by the team (E3, N9; M2-18 spec, sections 3 to 5): any announcement. The
 * organization that published it is told of an anonymisation or a withdrawal (internal notifications, section 8.3).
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
    responseCode = "404",
    description = "No announcement has this id",
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "409",
    description = CONFLICT,
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "503",
    description = SIGN_IN_UNAVAILABLE_DESCRIPTION,
    headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
class AdminAnnouncementController(
    private val service: AnnouncementChangeService,
) {
    @Operation(summary = PATCH_SUMMARY, description = PATCH_DESCRIPTION)
    @ApiResponse(
        responseCode = "400",
        description = PATCH_BAD_REQUEST,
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
    @ApiResponse(responseCode = "200", description = "The announcement, corrected")
    @PatchMapping("/{id}")
    fun correct(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
        @BodyDocumentation(content = [Content(schema = Schema(implementation = AnnouncementPatchDocument::class))])
        @RequestBody body: ObjectNode,
    ): AdminAnnouncementView = service.correct(Requester.Team(uid), id, AnnouncementPatch.parse(body), AnnouncementViews::forAdmin)

    @Operation(summary = ANONYMISATION_SUMMARY, description = "$ANONYMISATION_DESCRIPTION The organization is told.")
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement, anonymous")
    @PostMapping("/{id}/anonymisation")
    fun anonymise(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
    ): AdminAnnouncementView = service.anonymise(Requester.Team(uid), id, AnnouncementViews::forAdmin)

    @Operation(summary = WITHDRAWAL_SUMMARY, description = "$WITHDRAWAL_DESCRIPTION The organization is told.")
    @ApiResponse(
        responseCode = "400",
        description = UUID_ONLY,
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The announcement, withdrawn and purged")
    @PostMapping("/{id}/withdrawal")
    fun withdraw(
        @AuthenticationPrincipal uid: FirebaseUid,
        @Parameter(description = ANNOUNCEMENT_ID) @PathVariable id: UUID,
    ): AdminAnnouncementView = service.withdraw(Requester.Team(uid), id, AnnouncementViews::forAdmin)
}
