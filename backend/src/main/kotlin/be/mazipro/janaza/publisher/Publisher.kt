package be.mazipro.janaza.publisher

import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.isSent
import be.mazipro.janaza.api.textOrNull
import be.mazipro.janaza.api.unknownPropertyErrors
import be.mazipro.janaza.api.uuidError
import be.mazipro.janaza.api.uuidOrNull
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

/** The organizations a publisher publishes for (V9: publisher.organization_type). */
enum class PublisherOrganizationType { MOSQUE, FUNERAL_HOME }

/** How the team verified the organization and its reference person (D2). */
enum class VerificationMethod { PHONE_CALL, DOCUMENT, IN_PERSON }

/**
 * The organization's public reference (R19; privacy review of the sprint 3 specs, P3): its enterprise number at the
 * Banque-Carrefour des Entreprises, or the numac of its statutes in the Moniteur belge.
 */
enum class VerificationKind { BCE, MONITEUR }

/**
 * Where a publisher row stands (M2-15 spec, section 5.3), computed from its columns: an invitation pending or expired,
 * linked to an account without or with the team's confirmation, revoked, past its verification, its account deleted,
 * or purged.
 */
enum class PublisherStatus { INVITED, INVITATION_EXPIRED, ACTIVE, TRUSTED, REVOKED, VERIFICATION_EXPIRED, UNLINKED, PURGED }

@Schema(description = "The mosque or the funeral home a publisher publishes for")
data class PublisherOrganization(
    val id: UUID,
    val type: PublisherOrganizationType,
    @Schema(description = "Official name of the organization", example = "Mosquée Fictif Exemple")
    val name: String,
)

/**
 * A publisher row as the database holds it, the hash of its invitation code aside: it is never read. Its reference person
 * is personal data (N7): [toString] hides it.
 */
data class PublisherRecord(
    val id: UUID,
    val organization: PublisherOrganization,
    val organizationWithdrawn: Boolean,
    val accountId: UUID?,
    val referenceName: String?,
    val referencePhone: String?,
    val verificationMethod: VerificationMethod,
    val verificationKind: VerificationKind,
    val verificationNumber: String,
    val verifiedAt: Instant,
    val verifiedBy: UUID?,
    val invitationExpiresAt: Instant?,
    val testAnnouncementAt: Instant?,
    val trustedAt: Instant?,
    val expiresAt: Instant,
    val revokedAt: Instant?,
    val purgedAt: Instant?,
    val createdAt: Instant,
) {
    /**
     * Active at [now] (M2-15 spec, section 4.2): linked to an account, neither revoked nor purged, within its verification,
     * for an organization still in the directory. It then opens the publisher portal; a real announcement also needs
     * [trustedAt] (M2-17).
     */
    fun isActive(now: Instant): Boolean =
        accountId != null && revokedAt == null && purgedAt == null && now.isBefore(expiresAt) && !organizationWithdrawn

    fun status(now: Instant): PublisherStatus {
        val invitationExpiresAt = invitationExpiresAt
        return when {
            revokedAt != null -> {
                PublisherStatus.REVOKED
            }

            purgedAt != null -> {
                PublisherStatus.PURGED
            }

            !now.isBefore(expiresAt) -> {
                PublisherStatus.VERIFICATION_EXPIRED
            }

            accountId != null -> {
                if (trustedAt != null) PublisherStatus.TRUSTED else PublisherStatus.ACTIVE
            }

            invitationExpiresAt != null -> {
                if (now.isBefore(invitationExpiresAt)) PublisherStatus.INVITED else PublisherStatus.INVITATION_EXPIRED
            }

            else -> {
                PublisherStatus.UNLINKED
            }
        }
    }

    fun adminView(now: Instant): AdminPublisherView =
        AdminPublisherView(
            id = id,
            organization = organization,
            status = status(now),
            linked = accountId != null,
            referenceName = referenceName,
            referencePhone = referencePhone,
            verificationMethod = verificationMethod,
            verificationKind = verificationKind,
            verificationNumber = verificationNumber,
            verifiedAt = verifiedAt,
            verifiedBy = verifiedBy,
            invitationExpiresAt = invitationExpiresAt,
            testAnnouncementAt = testAnnouncementAt,
            trustedAt = trustedAt,
            expiresAt = expiresAt,
            revokedAt = revokedAt,
            purgedAt = purgedAt,
            createdAt = createdAt,
        )

    override fun toString(): String = "PublisherRecord(id=$id, organization=${organization.id}, reference=<redacted>)"
}

/** An active publisher row of the signed-in account, as GET /api/v1/me shows it to this person only. */
@Schema(description = "An organization the signed-in account publishes for: an active publisher row")
data class AccountPublisher(
    val id: UUID,
    val organization: PublisherOrganization,
    @Schema(
        description = "The reference person verified by the team (N7). Shown to this person only, never publicly.",
        example = FICTITIOUS_NAME,
    )
    val referenceName: String,
    @Schema(description = "Phone of the reference person, E.164. Shown to this person only, never publicly.", example = FICTITIOUS_PHONE)
    val referencePhone: String,
    @Schema(description = "When the test announcement was made with the team (E1); null before")
    val testAnnouncementAt: Instant?,
    @Schema(description = "When the team confirmed the publisher (E1): real announcements need it; null before")
    val trustedAt: Instant?,
    @Schema(description = "End of the verification, 12 months after it: the team verifies the publisher again before")
    val expiresAt: Instant,
) {
    override fun toString(): String = "AccountPublisher(id=$id, organization=${organization.id}, reference=<redacted>)"
}

@Schema(
    description =
        "A publisher row as the team sees it. Neither the hash of the invitation code nor the id of the linked account is " +
            "ever shown.",
)
data class AdminPublisherView(
    val id: UUID,
    val organization: PublisherOrganization,
    @Schema(description = "Computed from the other properties")
    val status: PublisherStatus,
    @Schema(description = "Linked to an account, by the invitation code")
    val linked: Boolean,
    @Schema(
        description = "The reference person verified by the team (N7); null once purged. Never shown publicly.",
        example = FICTITIOUS_NAME,
    )
    val referenceName: String?,
    @Schema(description = "Phone of the reference person, E.164; null once purged. Never shown publicly.", example = FICTITIOUS_PHONE)
    val referencePhone: String?,
    val verificationMethod: VerificationMethod,
    @Schema(description = VERIFICATION_KIND_DESCRIPTION)
    val verificationKind: VerificationKind,
    @Schema(description = VERIFICATION_NUMBER_DESCRIPTION, example = "0000000000")
    val verificationNumber: String,
    val verifiedAt: Instant,
    @Schema(description = "The admin account that verified the publisher; null once that account is deleted")
    val verifiedBy: UUID?,
    @Schema(description = "End of the pending invitation code; null when none is pending")
    val invitationExpiresAt: Instant?,
    val testAnnouncementAt: Instant?,
    val trustedAt: Instant?,
    @Schema(description = "End of the verification, 12 months after it")
    val expiresAt: Instant,
    val revokedAt: Instant?,
    val purgedAt: Instant?,
    val createdAt: Instant,
) {
    override fun toString(): String = "AdminPublisherView(id=$id, status=$status, reference=<redacted>)"
}

@Schema(description = "Publishers, the most recently created first")
data class AdminPublisherPage(
    val data: List<AdminPublisherView>,
    val pagination: CursorPagination,
)

@Schema(description = "A new invitation code, shown once: only its hash is stored")
data class InvitationCodeView(
    @Schema(description = CODE_DESCRIPTION, example = FICTITIOUS_CODE)
    val invitationCode: String,
    @Schema(description = "The code is valid until then: 72 hours")
    val invitationExpiresAt: Instant,
) {
    override fun toString(): String = "InvitationCodeView(invitationCode=<redacted>, invitationExpiresAt=$invitationExpiresAt)"
}

@Schema(description = "The publisher created, and its invitation code, shown once: only its hash is stored")
data class PublisherCreated(
    val publisher: AdminPublisherView,
    @Schema(description = CODE_DESCRIPTION, example = FICTITIOUS_CODE)
    val invitationCode: String,
    @Schema(description = "The code is valid until then: 72 hours")
    val invitationExpiresAt: Instant,
) {
    override fun toString(): String = "PublisherCreated(publisher=${publisher.id}, invitationCode=<redacted>)"
}

/**
 * Body of POST /api/v1/admin/publishers, filled in by the team after the verification (D2). Every field is read leniently,
 * as any JSON value, and checked by [formatErrors], so that every error is reported at once, one of the wrong JSON type
 * included (D-S3-2); unknown properties are rejected.
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
data class CreatePublisherRequest(
    @Schema(
        description = "A mosque or a funeral home of the directory, not withdrawn",
        implementation = UUID::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val organizationId: JsonNode? = null,
    @Schema(
        description =
            "The reference person (N7): 2 to 100 characters once trimmed, without control characters. Never shown publicly.",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        minLength = MIN_TEXT_LENGTH,
        maxLength = MAX_NAME_LENGTH,
        example = FICTITIOUS_NAME,
    )
    val referenceName: JsonNode? = null,
    @Schema(
        description = "Phone of the reference person, E.164; spaces and dots are removed first",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        example = FICTITIOUS_PHONE,
    )
    val referencePhone: JsonNode? = null,
    @Schema(
        description = "How the organization and its reference person were verified",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        allowableValues = ["PHONE_CALL", "DOCUMENT", "IN_PERSON"],
    )
    val verificationMethod: JsonNode? = null,
    @Schema(
        description = VERIFICATION_KIND_DESCRIPTION,
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        allowableValues = ["BCE", "MONITEUR"],
    )
    val verificationKind: JsonNode? = null,
    @Schema(
        description = "$VERIFICATION_NUMBER_DESCRIPTION Dots, spaces and a leading BE are removed first.",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        example = "0000000000",
    )
    val verificationNumber: JsonNode? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** The organization, when the body names one by a UUID. */
    fun organization(): UUID? = organizationId.uuidOrNull()

    fun name(): String? = referenceName.textOrNull()?.trim()

    /** The phone without its spaces and dots. */
    fun phone(): String? = referencePhone.textOrNull()?.filterNot { it == ' ' || it == '.' }

    fun method(): VerificationMethod? = VerificationMethod.entries.firstOrNull { it.name == verificationMethod.textOrNull() }

    fun kind(): VerificationKind? = VerificationKind.entries.firstOrNull { it.name == verificationKind.textOrNull() }

    /** The number without its dots and spaces, nor the country code of a BCE number written BE 0000.000.000. */
    fun number(): String? =
        verificationNumber
            .textOrNull()
            ?.filterNot { it == ' ' || it == '.' }
            ?.let { if (it.startsWith("BE", ignoreCase = true)) it.drop(2) else it }

    /** The errors that do not need the database; none quotes a value received. */
    fun formatErrors(): List<ParameterError> =
        unknownPropertyErrors(unknownProperties.keys) +
            listOfNotNull(uuidError("organizationId", organizationId)) +
            textErrors("referenceName", referenceName, name(), MAX_NAME_LENGTH) +
            phoneErrors() +
            enumErrors("verificationMethod", verificationMethod, method(), VerificationMethod.entries) +
            enumErrors("verificationKind", verificationKind, kind(), VerificationKind.entries) +
            numberErrors()

    // The reference person is personal data, and a number typed by mistake could be one too (ADR 0003, point 1).
    override fun toString(): String =
        "CreatePublisherRequest(organizationId=${organization()}, referenceName=<redacted>, referencePhone=<redacted>, " +
            "verificationMethod=${method()}, verificationKind=${kind()}, verificationNumber=<redacted>)"

    private fun phoneErrors(): List<ParameterError> {
        val phone = phone() ?: return listOf(missingOrInvalid("referencePhone", referencePhone))
        return if (E164.matches(phone)) emptyList() else listOf(ParameterError("referencePhone", "must be an E.164 number"))
    }

    private fun numberErrors(): List<ParameterError> {
        val number = number() ?: return listOf(missingOrInvalid("verificationNumber", verificationNumber))
        return if (TEN_DIGITS.matches(number)) emptyList() else listOf(INVALID_NUMBER)
    }

    private companion object {
        val E164 = Regex("^\\+[1-9][0-9]{7,14}$")
        val TEN_DIGITS = Regex("^[0-9]{10}$")
        val INVALID_NUMBER = ParameterError("verificationNumber", "must be a 10-digit BCE number or Moniteur belge numac")

        /** The error of a required text absent ("is required") or of another JSON type ("invalid value"). */
        fun missingOrInvalid(
            field: String,
            node: JsonNode?,
        ): ParameterError = ParameterError(field, if (node.isSent()) "invalid value" else "is required")

        /** The error of a required enumeration sent as [sent], [known] when it names a constant of [values]. */
        fun enumErrors(
            field: String,
            sent: JsonNode?,
            known: Enum<*>?,
            values: List<Enum<*>>,
        ): List<ParameterError> =
            when {
                !sent.isSent() -> listOf(ParameterError(field, "is required"))
                known == null -> listOf(ParameterError(field, "must be one of ${values.joinToString()}"))
                else -> emptyList()
            }

        /**
         * The errors of a required text [node], as stored ([text]): [MIN_TEXT_LENGTH] to [max] characters, no control
         * character.
         */
        fun textErrors(
            field: String,
            node: JsonNode?,
            text: String?,
            max: Int,
        ): List<ParameterError> {
            if (text == null) return listOf(missingOrInvalid(field, node))
            return buildList {
                // Counted in code points, like char_length() in the database.
                if (text.codePointCount(0, text.length) !in MIN_TEXT_LENGTH..max) {
                    add(ParameterError(field, "must be $MIN_TEXT_LENGTH to $max characters"))
                }
                // PostgreSQL text cannot store NUL, a control character has no place in a name, and an unpaired surrogate
                // would be stored as '?'.
                if (text.codePoints().anyMatch { Character.getType(it) == Character.CONTROL.toInt() }) {
                    add(ParameterError(field, "must not contain control characters"))
                }
                if (text.codePoints().anyMatch { Character.getType(it) == Character.SURROGATE.toInt() }) {
                    add(ParameterError(field, "must be valid Unicode text (unpaired surrogate)"))
                }
            }
        }
    }
}

// Limits of the name of the reference person (V9).
private const val MIN_TEXT_LENGTH = 2
private const val MAX_NAME_LENGTH = 100

// Examples of the OpenAPI document, which production publishes too: manifestly fictitious (privacy review P14). +3200...
// cannot be a Belgian number, and U is not in the alphabet of the invitation codes.
private const val FICTITIOUS_NAME = "Fictif Référent"
private const val FICTITIOUS_PHONE = "+32000000001"
internal const val FICTITIOUS_CODE = "UUUU-UUUU-UUUU"

private const val CODE_DESCRIPTION = "To read to the person, who types it in the portal. Shown once, never stored nor logged."

private const val VERIFICATION_KIND_DESCRIPTION =
    "What the verification number is: the organization's enterprise number at the Banque-Carrefour des Entreprises (BCE), " +
        "or the numac of its publication in the Moniteur belge (MONITEUR)."

private const val VERIFICATION_NUMBER_DESCRIPTION =
    "The organization's public reference, never an identity document (R19): 10 digits, the BCE number without dots or the " +
        "numac as published."
