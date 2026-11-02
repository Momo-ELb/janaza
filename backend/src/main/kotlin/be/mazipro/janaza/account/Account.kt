package be.mazipro.janaza.account

import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.textOrNull
import be.mazipro.janaza.api.unknownPropertyErrors
import be.mazipro.janaza.publisher.AccountPublisher
import be.mazipro.janaza.publisher.FICTITIOUS_CODE
import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Language of the portal and, later, of the notifications and e-mails. */
enum class AccountLanguage { FR, NL, AR, TR }

/**
 * The account of the signed-in user and everything it holds (ADR 0003, point 2): no e-mail address and no name, which only
 * Firebase keeps. GET /api/v1/me returns it whole, which is also the export of the person's data (N9).
 */
@Schema(description = "The account of the signed-in user, with everything it holds. It stores no e-mail address and no name.")
data class Account(
    val id: UUID,
    @Schema(description = "Language of the portal and of the notifications")
    val language: AccountLanguage,
    @get:JsonProperty("isAdmin")
    @Schema(description = "A member of the team: set on the server only, never through the API")
    val isAdmin: Boolean,
    @Schema(description = "The organizations the account publishes for: its active publisher rows, by organization name")
    val publishers: List<AccountPublisher>,
    val createdAt: Instant,
    @Schema(description = "Last day (Brussels) the account made an authenticated request")
    val lastActiveOn: LocalDate,
)

/**
 * Body of POST /api/v1/me/invitation. The code is read as any JSON value, so that a missing, malformed or mistyped code gets
 * the same answer as an unknown one (M2-15 spec, section 5.2). Unknown properties are rejected.
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
data class InvitationRequest(
    @Schema(
        description =
            "The invitation code read by the team during the verification call. Upper or lower case, with or without " +
                "hyphens and spaces; I and L are read as 1, O as 0.",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        example = FICTITIOUS_CODE,
    )
    val code: JsonNode? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** The code as typed, or null when the body holds no text there. */
    fun typedCode(): String? = code.textOrNull()

    fun propertyErrors(): List<ParameterError> = unknownPropertyErrors(unknownProperties.keys)

    // An invitation code links an account to a publisher: never in a log, even at DEBUG.
    override fun toString(): String = "InvitationRequest(code=<redacted>)"
}
