package be.mazipro.janaza.report

import be.mazipro.janaza.announcement.AnnouncementSummaryRecord
import be.mazipro.janaza.announcement.view.AnnouncementSummary
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.isSent
import be.mazipro.janaza.api.textOrNull
import be.mazipro.janaza.api.unknownPropertyErrors
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

// The reports as the team reads and decides them (F3, N9, S1; M2-21 spec, section 7). The comment is read by the team only,
// never copied anywhere else (a notification, an e-mail, a log); the name of the deceased is never in these views: the
// team opens the announcement for it.

/** What a report is about. */
enum class ReportTargetKind { ORGANIZATION, CEMETERY, ANNOUNCEMENT }

/** The queues of the team: the reports on an announcement, or on a directory entry (an organization or a cemetery). */
enum class ReportQueue { ANNOUNCEMENT, DIRECTORY }

/** The statuses a decision sets. */
private val DECISIONS = listOf(ReportStatus.ACCEPTED, ReportStatus.REJECTED)

/**
 * Body of POST /api/v1/admin/reports/{id}/decision. The status is read as any JSON value and checked by [formatErrors], so
 * that a value of the wrong JSON type is reported like an unknown one; unknown properties are rejected.
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
data class ReportDecisionRequest(
    @Schema(
        description = "The decision of the team",
        implementation = String::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
        allowableValues = ["ACCEPTED", "REJECTED"],
    )
    val status: JsonNode? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** ACCEPTED or REJECTED; null for anything else ([formatErrors] reports it). */
    fun decision(): ReportStatus? = status.textOrNull()?.let { name -> DECISIONS.firstOrNull { it.name == name } }

    /** The errors of the body: unknown properties, and a status missing or other than ACCEPTED or REJECTED. */
    fun formatErrors(): List<ParameterError> =
        unknownPropertyErrors(unknownProperties.keys) +
            listOfNotNull(
                when {
                    !status.isSent() -> ParameterError("status", "is required")
                    decision() == null -> ParameterError("status", "must be one of ${DECISIONS.joinToString()}")
                    else -> null
                },
            )

    override fun toString(): String = "ReportDecisionRequest(status=${decision()})"
}

/** A report as the team's queue reads it (V6), with what it says of its announcement, if any. */
data class ReportRow(
    val id: UUID,
    val type: ReportType,
    val status: ReportStatus,
    val comment: String?,
    val organizationId: UUID?,
    val cemeteryKey: String?,
    val announcement: AnnouncementSummaryRecord?,
    val createdAt: Instant,
    val reviewedAt: Instant?,
    val expiresAt: Instant,
    val purgedAt: Instant?,
) {
    /** The queue of this report: announcement reports come first (privacy review of the sprint 3 specs, P12). */
    val queue: ReportQueue get() = if (announcement == null) ReportQueue.DIRECTORY else ReportQueue.ANNOUNCEMENT

    override fun toString(): String =
        "ReportRow(id=$id, type=$type, status=$status, comment=${if (comment == null) "null" else "<redacted>"})"
}

@Schema(description = "What a report is about: one directory entry or one announcement")
data class ReportTargetView(
    val kind: ReportTargetKind,
    @Schema(description = "With ORGANIZATION only")
    val organizationId: UUID?,
    @Schema(description = "With CEMETERY only", example = "cimetiere-fictif-exemple")
    val cemeteryKey: String?,
    @Schema(description = "With ANNOUNCEMENT only: never the name; open the announcement for it")
    val announcement: AnnouncementSummary?,
)

@Schema(description = "A report as the team reads it (F3): the comment for the team only, never copied anywhere else")
data class AdminReportView(
    val id: UUID,
    val type: ReportType,
    @Schema(description = "PENDING until the team decides; a purged comment does not mean decided")
    val status: ReportStatus,
    @Schema(
        description =
            "The sender's free text, read by the team only; null when none was sent or once erased: at the decision on an " +
                "announcement (S1), by the button \"erase the comment\", or by the hourly job",
        example = "Le numéro du service ne répond plus",
    )
    val comment: String?,
    val target: ReportTargetView,
    val createdAt: Instant,
    @Schema(description = "When the team decided; null while PENDING")
    val reviewedAt: Instant?,
    @Schema(description = "When the comment is purged at the latest")
    val expiresAt: Instant,
    @Schema(description = "When the comment was erased; null before")
    val purgedAt: Instant?,
) {
    override fun toString(): String =
        "AdminReportView(id=$id, type=$type, status=$status, comment=${if (comment == null) "null" else "<redacted>"})"
}

/** Response of GET /api/v1/admin/reports. */
data class AdminReportPage(
    val data: List<AdminReportView>,
    val pagination: CursorPagination,
)
