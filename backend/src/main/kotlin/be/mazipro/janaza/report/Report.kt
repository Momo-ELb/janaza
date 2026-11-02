package be.mazipro.janaza.report

import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.isSent
import be.mazipro.janaza.api.textOrNull
import be.mazipro.janaza.api.unknownPropertyErrors
import be.mazipro.janaza.api.uuidOrNull
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

/**
 * What is wrong (B6, C6, ADR 0003). On a directory entry: WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER. On an announcement:
 * WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT, WRONG_INFO.
 */
enum class ReportType { WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER, WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT }

/** Moderation status, set in the back office (M2-28). */
enum class ReportStatus { PENDING, ACCEPTED, REJECTED }

/**
 * Body of POST /api/v1/reports. Unknown properties are rejected, not dropped silently, and never stored. Every field is
 * read as any JSON value and checked with the others, so that a missing type, an unknown one, or a field of another JSON
 * type (a number, an object...) does not hide the other errors (D4 of the sprint 2 e2e run; M2-14 amendment of
 * 2026-10-29, point 6; D-S3-2 of the sprint 3 e2e run). No error quotes a value.
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
data class ReportRequest(
    // Any JSON value binds to these fields, without coercion: Jackson refusing a number would answer that error alone (D4).
    @Schema(
        description = "Reported organization of the directory. Exactly one of organizationId, cemeteryKey and announcementShortId.",
        implementation = UUID::class,
    )
    val organizationId: JsonNode? = null,
    @Schema(
        description = "Reported cemetery, by its key. Exactly one of organizationId, cemeteryKey and announcementShortId.",
        implementation = String::class,
    )
    val cemeteryKey: JsonNode? = null,
    @Schema(
        description =
            "Reported announcement, published and live, by the id of its short link (ADR 0005), never by its UUID. " +
                "Exactly one of organizationId, cemeteryKey and announcementShortId. An unknown, expired, withdrawn or " +
                "unpublished announcement, or a malformed id, gets the same answer.",
        implementation = String::class,
        pattern = "^[0-9A-Za-z]{10}$",
    )
    val announcementShortId: JsonNode? = null,
    @Schema(
        description =
            "On a directory entry: WRONG_INFO, CLOSED, WRONG_CONTACT or OTHER. On an announcement: WITHDRAWAL_REQUEST, " +
                "NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT or WRONG_INFO.",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        allowableValues = [
            "WRONG_INFO", "CLOSED", "WRONG_CONTACT", "OTHER", "WITHDRAWAL_REQUEST", "NAME_WITHOUT_CONSENT", "FALSE_ANNOUNCEMENT",
        ],
    )
    val type: JsonNode? = null,
    @Schema(
        description =
            "Optional free text, at most 500 characters once trimmed; a blank comment is stored as null. Never with " +
                "NAME_WITHOUT_CONSENT. Erased at the latest 3 months after it is sent. Do not include personal data " +
                "(names, phone numbers, e-mail addresses).",
        implementation = String::class,
        maxLength = 500,
    )
    val comment: JsonNode? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** The targets the request names, whatever their values. */
    fun targetCount(): Int = listOf(organizationId, cemeteryKey, announcementShortId).count { it.isSent() }

    /** The type, or null when it is missing or unknown ([formatErrors] reports it). */
    fun knownType(): ReportType? =
        type?.takeIf { it.isString }?.asString()?.let { name ->
            ReportType.entries.firstOrNull { it.name == name }
        }

    /** The comment as stored: trimmed, null when blank or not a JSON string. */
    fun normalizedComment(): String? = comment.textOrNull()?.trim()?.ifEmpty { null }

    /**
     * Errors that do not need the database: unknown properties, the number of targets, the targets of another JSON type,
     * the type, the comment.
     */
    fun formatErrors(): List<ParameterError> =
        unknownPropertyErrors(unknownProperties.keys) + listOfNotNull(targetError()) + valueErrors() + listOfNotNull(typeError()) +
            commentErrors()

    // The comment may hold a name, and the short id opens the page of an announcement (ADR 0003, point 1; ADR 0005): never
    // in a log, even at DEBUG. A cemetery key is shown only when it is one; any other text could hold a name too.
    override fun toString(): String =
        "ReportRequest(organizationId=${organizationId.uuidOrNull() ?: redacted(organizationId)}, " +
            "cemeteryKey=${cemeteryKey.textOrNull()?.takeIf(::isCemeteryKey) ?: redacted(cemeteryKey)}, " +
            "announcementShortId=${redacted(announcementShortId)}, type=${typeForLog()}, comment=${redacted(comment)})"

    /** The targets named with a value of another JSON type, or an organization that is not a UUID in its canonical form. */
    private fun valueErrors(): List<ParameterError> =
        listOfNotNull(
            INVALID_ORGANIZATION.takeIf { organizationId.isSent() && organizationId.uuidOrNull() == null },
            INVALID_CEMETERY.takeIf { cemeteryKey.isSent() && cemeteryKey.textOrNull() == null },
            INVALID_SHORT_ID.takeIf { announcementShortId.isSent() && announcementShortId.textOrNull() == null },
        )

    private fun targetError(): ParameterError? =
        if (targetCount() == 1) {
            null
        } else {
            ParameterError("target", "exactly one of organizationId, cemeteryKey and announcementShortId is required")
        }

    /** A known type by its name; any other value, which a client may have written a name into, never. */
    private fun typeForLog(): String =
        when {
            knownType() != null -> knownType().toString()
            type == null || type.isNull -> "null"
            else -> "<redacted>"
        }

    private fun typeError(): ParameterError? =
        when {
            type == null || type.isNull -> ParameterError("type", "is required")
            !type.isString -> ParameterError("type", "invalid value")
            knownType() == null -> ParameterError("type", "must be one of ${ReportType.entries.joinToString()}")
            else -> null
        }

    // A family that reports a name published without consent writes nothing: the comment could only repeat the name
    // (ADR 0003, amendment of 2026-10-29). Refused even blank, so that the rule needs no explanation.
    private fun commentErrors(): List<ParameterError> =
        when {
            knownType() == ReportType.NAME_WITHOUT_CONSENT && comment.isSent() -> listOf(COMMENT_NOT_ACCEPTED)
            comment.isSent() && comment.textOrNull() == null -> listOf(INVALID_COMMENT)
            else -> textErrors()
        }

    /** The errors of the comment as it would be stored. */
    private fun textErrors(): List<ParameterError> {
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
        private const val MAX_KEY_LENGTH = 60
        private val KEY = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")

        private val COMMENT_NOT_ACCEPTED = ParameterError("comment", "must be absent for NAME_WITHOUT_CONSENT")
        private val INVALID_COMMENT = ParameterError("comment", "invalid value")
        private val INVALID_ORGANIZATION = ParameterError("organizationId", "invalid value")
        private val INVALID_SHORT_ID = ParameterError("announcementShortId", "invalid value")

        /** A cemetery key of the wrong JSON type or format: the same error. */
        val INVALID_CEMETERY = ParameterError("cemeteryKey", "invalid value")

        /** True when [key] has the format of a cemetery key: lower-case words joined by hyphens, 60 characters at most. */
        fun isCemeteryKey(key: String): Boolean = KEY.matches(key) && key.length <= MAX_KEY_LENGTH

        private fun redacted(value: JsonNode?): String = if (value.isSent()) "<redacted>" else "null"
    }
}

/** A recorded report, as returned to the sender: never the comment. */
data class Report(
    val id: UUID,
    val status: ReportStatus,
    val createdAt: Instant,
)
