package be.mazipro.janaza.report

import be.mazipro.janaza.api.ParameterError
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/**
 * What is wrong (B6, C6, ADR 0003). On a directory entry: WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER. On an announcement:
 * WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT, WRONG_INFO.
 */
enum class ReportType { WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER, WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT }

/** Moderation status, set in the back office (M2-28). */
enum class ReportStatus { PENDING, ACCEPTED, REJECTED }

/** Body of POST /api/v1/reports. Unknown properties are rejected, not dropped silently, and never stored. */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
data class ReportRequest(
    @Schema(description = "Reported organization of the directory. Exactly one of organizationId, cemeteryKey and announcementId.")
    val organizationId: UUID? = null,
    @Schema(description = "Reported cemetery, by its key. Exactly one of organizationId, cemeteryKey and announcementId.")
    val cemeteryKey: String? = null,
    @Schema(
        description =
            "Reported announcement. Exactly one of organizationId, cemeteryKey and announcementId. Not accepted yet: " +
                "announcements come with a later version of the API.",
    )
    val announcementId: UUID? = null,
    @Schema(
        description =
            "On a directory entry: WRONG_INFO, CLOSED, WRONG_CONTACT or OTHER. On an announcement: WITHDRAWAL_REQUEST, " +
                "NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT or WRONG_INFO.",
    )
    val type: ReportType,
    @Schema(
        description =
            "Optional free text, at most 500 characters once trimmed; a blank comment is stored as null. Erased at the " +
                "latest 3 months after it is sent. Do not include personal data (names, phone numbers, e-mail addresses).",
        maxLength = 500,
    )
    val comment: String? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    /** The targets the request names. */
    val targetCount: Int get() = listOfNotNull(organizationId, cemeteryKey, announcementId).size

    /** The comment as stored: trimmed, null when blank. */
    fun normalizedComment(): String? = comment?.trim()?.ifEmpty { null }

    /** Errors that do not need the database: unknown properties, the number of targets, the comment. */
    fun formatErrors(): List<ParameterError> =
        unknownProperties.keys.map { ParameterError(it, "unknown property") } + listOfNotNull(targetError()) + commentErrors()

    private fun targetError(): ParameterError? =
        if (targetCount == 1) {
            null
        } else {
            ParameterError("target", "exactly one of organizationId, cemeteryKey and announcementId is required")
        }

    private fun commentErrors(): List<ParameterError> {
        val comment = normalizedComment() ?: return emptyList()
        return buildList {
            // Counted in code points, like char_length() in the database.
            if (comment.codePointCount(0, comment.length) > MAX_COMMENT_LENGTH) {
                add(ParameterError("comment", "must be at most $MAX_COMMENT_LENGTH characters"))
            }
            // PostgreSQL text cannot store NUL, and stores an unpaired surrogate as '?': the text would change silently.
            if ('\u0000' in comment) add(ParameterError("comment", "must not contain NUL characters"))
            if (comment.codePoints().anyMatch { Character.getType(it) == Character.SURROGATE.toInt() }) {
                add(ParameterError("comment", "must be valid Unicode text (unpaired surrogate)"))
            }
        }
    }

    companion object {
        const val MAX_COMMENT_LENGTH = 500
    }
}

/** A recorded report, as returned to the sender: never the comment. */
data class Report(
    val id: UUID,
    val status: ReportStatus,
    val createdAt: Instant,
)
