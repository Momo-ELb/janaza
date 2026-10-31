package be.mazipro.janaza.account

import be.mazipro.janaza.api.BEARER_AUTH
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.api.SIGN_IN_UNAVAILABLE_DESCRIPTION
import be.mazipro.janaza.api.UNAUTHENTICATED_DESCRIPTION
import be.mazipro.janaza.publisher.InvitationRateLimiter
import be.mazipro.janaza.security.FirebaseUid
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The account of the signed-in user (ADR 0003, point 2; M2-15 spec, section 5). The routes take no account id: the account
 * is the one of the Firebase ID token, so a user never reaches another user's data.
 */
@RestController
@RequestMapping(AccountWebConfiguration.ACCOUNT_PATH)
@Tag(name = "Account")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(
    responseCode = "401",
    description = UNAUTHENTICATED_DESCRIPTION,
    headers = [Header(name = "WWW-Authenticate", description = "Bearer", schema = Schema(type = "string"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "503",
    description = SIGN_IN_UNAVAILABLE_DESCRIPTION,
    headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
class AccountController(
    private val service: AccountService,
) {
    @Operation(
        summary = "Get my account",
        description =
            "The account of the signed-in user with everything it holds, which is also the export of the person's data: " +
                "the reference person of each organization it publishes for is shown to this person only. The account is " +
                "created on the first authenticated request, in French. It stores no e-mail address and no name.",
    )
    @ApiResponse(responseCode = "200", description = "The account")
    @GetMapping
    fun get(
        @AuthenticationPrincipal uid: FirebaseUid,
    ): Account = service.get(uid)

    @Operation(
        summary = "Use an invitation code",
        description =
            "Links the account to the publisher created by the team during the verification call (D2), with the code read " +
                "to the person then. A code is used once and is valid 72 hours. Rate limits: " +
                "${InvitationRateLimiter.ACCOUNT_LIMIT} attempts per account in 15 minutes, " +
                "${InvitationRateLimiter.GLOBAL_LIMIT} per minute in total. The body is limited to " +
                "${AccountWebConfiguration.MAX_BODY_BYTES} bytes and unknown properties are rejected.",
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "A code that cannot be used, whatever the reason (missing, malformed, unknown, expired, already used, of a " +
                "revoked or expired publisher): always the same error on `code`. Also an unknown property, or malformed JSON " +
                "(on `body`). Never quotes a value received.",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "The account already publishes for this organization (/problems/conflict)",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "413",
        description = "Body larger than ${AccountWebConfiguration.MAX_BODY_BYTES} bytes",
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(
        responseCode = "429",
        description = "Too many attempts, by this account or in total: retry after the number of seconds in Retry-After",
        headers = [Header(name = "Retry-After", description = "Seconds to wait", schema = Schema(type = "integer"))],
        content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
    )
    @ApiResponse(responseCode = "200", description = "The account, with the new publisher")
    @PostMapping("/invitation")
    fun redeemInvitation(
        @AuthenticationPrincipal uid: FirebaseUid,
        @RequestBody request: InvitationRequest,
    ): Account = service.redeemInvitation(uid, request)
}
