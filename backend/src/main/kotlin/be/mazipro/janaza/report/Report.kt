package be.mazipro.janaza.report

import be.mazipro.janaza.api.ParameterError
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
 * Body of POST /api/v1/reports. Unknown properties are rejected, not dropped silently, and never stored. The type is read
 * as any JSON value and checked with the other fields, so that a missing type, an unknown one or one of another JSON type
 * (a number, an object...) does not hide the other errors (D4 of the sprint 2 e2e run; M2-14
 * amendment of 2026-10-29, point 6).
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
data class ReportRequest(
    @Schema(description = "Reported organization of the directory. Exactly one of organizationId, cemeteryKey and announcementShortId.")
    val organizationId: UUID? = null,
    @Schema(description = "Reported cemetery, by its key. Exactly one of organizationId, cemeteryKey and announcementShortId.")
    val cemeteryKey: String? = null,
    @Schema(
        description =
            "Reported announcement, by the id of its short link (ADR 0005), never by its UUID. Exactly one of " +
                "organizationId, cemeteryKey and announcementShortId. Not accepted yet: announcements come with a later " +
                "version of the API, and any id answers as an unknown announcement until then.",
        pattern = "^[0-9A-Za-z]{10}$",
    )
    val announcementShortId: String? = null,
    // Any JSON value binds here, without coercion: Jackson refusing a number would answer that error alone (D4).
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
        maxLength = 500,
    )
    val comment: String? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** The targets the request names. */
    fun targetCount(): Int = listOfNotNull(organizationId, cemeteryKey, announcementShortId).size

    /** The type, or null when it is missing or unknown ([formatErrors] reports it). */
    fun knownType(): ReportType? =
        type?.takeIf { it.isString }?.asString()?.let { name ->
            ReportType.entries.firstOrNull { it.name == name }
        }

    /** The comment as stored: trimmed, null when blank. */
    fun normalizedComment(): String? = comment?.trim()?.ifEmpty { null }

    /** Errors that do not need the database: unknown properties, the number of targets, the type, the comment. */
    fun formatErrors(): List<ParameterError> =
        unknownProperties.keys
            .map {
                if (PROPERTY_NAME.matches(
                        it,
                    )
                ) {
                    ParameterError(it, "unknown property")
                } else {
                    UNKNOWN_PROPERTY
                }
            }.distinct() +
            listOfNotNull(targetError(), typeError()) + commentErrors()

    // The comment may hold a name, and the short id opens the page of an announcement (ADR 0003, point 1; ADR 0005): never
    // in a log, even at DEBUG.
    override fun toString(): String =
        "ReportRequest(organizationId=$organizationId, cemeteryKey=$cemeteryKey, " +
            "announcementShortId=${redacted(announcementShortId)}, type=${typeForLog()}, comment=${redacted(comment)})"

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
        if (knownType() == ReportType.NAME_WITHOUT_CONSENT && comment != null) listOf(COMMENT_NOT_ACCEPTED) else textErrors()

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

        /**
         * A property name worth quoting back (M2-14 amendment of 2026-10-29, point 4): any other name could carry a value
         * written as a key, a name included, and is reported on `body`.
         */
        private val PROPERTY_NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,31}$")
        private val UNKNOWN_PROPERTY = ParameterError("body", "unknown property")
        private val COMMENT_NOT_ACCEPTED = ParameterError("comment", "must be absent for NAME_WITHOUT_CONSENT")

        private fun redacted(value: String?): String = if (value == null) "null" else "<redacted>"
    }
}

/** A recorded report, as returned to the sender: never the comment. */
data class Report(
    val id: UUID,
    val status: ReportStatus,
    val createdAt: Instant,
)
