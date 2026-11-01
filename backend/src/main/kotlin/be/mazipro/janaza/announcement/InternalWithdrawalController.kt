package be.mazipro.janaza.announcement

import be.mazipro.janaza.announcement.view.WithdrawalPreview
import be.mazipro.janaza.api.INTERNAL_TOKEN_AUTH
import be.mazipro.janaza.api.PROBLEM_JSON
import be.mazipro.janaza.api.Problem
import be.mazipro.janaza.security.InternalRouteConfiguration
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

private const val NOT_FOUND =
    "No internal token or a wrong one, or a token of the link that is malformed, unknown, or of an announcement withdrawn, " +
        "expired or not published: the same answer as an unknown route in every case"

/**
 * The family's withdrawal link (C6, N9; ADR 0005, points 2 and 3; M2-19 spec, section 7), read by the public pages
 * (Astro) through the internal network only, with the internal token (InternalRouteFilter). The token of the link is in
 * the body, never in the URL. The page calls the preview on its GET, so that a link preview or a scanner withdraws
 * nothing, and the withdrawal on the POST of its button.
 */
@RestController
@RequestMapping("/api/v1/internal/withdrawals")
@Tag(name = "Internal: withdrawal link")
@SecurityRequirement(name = INTERNAL_TOKEN_AUTH)
@ApiResponse(
    responseCode = "400",
    description = "Malformed JSON (on `body`)",
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "404",
    description = NOT_FOUND,
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "413",
    description = "Body larger than ${InternalRouteConfiguration.MAX_BODY_BYTES} bytes",
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
@ApiResponse(
    responseCode = "415",
    description = "Body in another format than application/json",
    content = [Content(mediaType = PROBLEM_JSON, schema = Schema(implementation = Problem::class))],
)
class InternalWithdrawalController(
    private val service: InternalWithdrawalService,
) {
    @Operation(
        summary = "Preview the announcement of a withdrawal link",
        description =
            "What the page /retrait/{token} shows before the relative confirms: the mosque, the date, the prayer and the " +
                "time. Never the name, the gender nor an id. Changes nothing and records nothing.",
    )
    @ApiResponse(responseCode = "200", description = "The preview")
    @PostMapping("/preview")
    fun preview(
        @RequestBody request: WithdrawalTokenRequest,
    ): WithdrawalPreview = service.preview(request)

    @Operation(
        summary = "Withdraw the announcement of a withdrawal link",
        description =
            "The relative's withdrawal (C6): withdrawn and purged at once, the token with it, so that a second call answers " +
                "404. The team and the publisher are told, without the name.",
    )
    @ApiResponse(responseCode = "204", description = "Withdrawn")
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun withdraw(
        @RequestBody request: WithdrawalTokenRequest,
    ) {
        service.withdraw(request)
    }
}
