package be.mazipro.janaza.announcement.view

import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.WithdrawnBy
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.directory.CommuneRef
import be.mazipro.janaza.publisher.PublisherOrganization
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// The announcements as the API returns them, built by announcement.rules.AnnouncementViews only (ADR 0003, point 4; M2-17
// spec, section 7). The name of the deceased is in deceasedName, until nameVisibleUntil only; every toString hides it.

internal const val DECEASED_NAME_DESCRIPTION =
    "The consented name of the deceased, until nameVisibleUntil only; null for an anonymous announcement, whose clients " +
        "write the formula of gender in their language. Never in a notification, an e-mail or a calendar."
internal const val NAME_VISIBLE_UNTIL_DESCRIPTION =
    "End of the name, midnight in Brussels at the end of the day after the prayer: no client computes it again"
internal const val EXPIRES_AT_DESCRIPTION =
    "End of the announcement, midnight in Brussels at the start of the 7th day after the prayer (C5): no client computes it again"
internal const val ESTIMATED_TIME_DESCRIPTION = "Estimated time in Brussels, HH:MM; null when the publisher gave none"

private fun redacted(value: String?): String = if (value == null) "null" else "<redacted>"

@Schema(description = "The mosque of the prayer")
data class AnnouncementMosque(
    val id: UUID,
    @Schema(example = "Mosquée Fictif Exemple")
    val name: String,
    @Schema(example = "Rue Fictive 1, 1000 Bruxelles")
    val address: String,
)

@Schema(description = "A cemetery of the directory")
data class AnnouncementCemetery(
    @Schema(example = "cimetiere-fictif-exemple")
    val key: String,
    @Schema(example = "Cimetière Fictif d'exemple")
    val name: String,
)

@Schema(description = "Where the deceased is buried")
data class BurialView(
    val kind: BurialKind,
    @Schema(description = "With CEMETERY only; null once the announcement is purged")
    val cemetery: AnnouncementCemetery?,
    @Schema(description = "With REPATRIATION only, ISO 3166-1 alpha-2; null once the announcement is purged", example = "MA")
    val country: String?,
)

@Schema(description = "An announcement as its publisher and the team see it")
data class PublisherAnnouncementView(
    val id: UUID,
    @Schema(description = "The id of the short link of the public page (ADR 0005)", example = "AbCdEfGhIj")
    val shortId: String,
    val status: AnnouncementStatus,
    @Schema(description = "The mosque or the funeral home that published it")
    val organization: PublisherOrganization,
    val mosque: AnnouncementMosque,
    @Schema(description = "Date of the prayer in Brussels")
    val prayerDate: LocalDate,
    val prayer: Prayer,
    @Schema(description = ESTIMATED_TIME_DESCRIPTION, example = "13:30")
    val estimatedTime: String?,
    @Schema(description = "Chooses the anonymous formula; null once the announcement is purged")
    val gender: Gender?,
    val burial: BurialView,
    @Schema(description = "ISO 639-1 code in lower case; null when not given or once purged", example = "ar")
    val ceremonyLanguage: String?,
    @Schema(description = "The consent box was ticked when it was published (C2)")
    val consentName: Boolean,
    @Schema(description = DECEASED_NAME_DESCRIPTION, example = "Fictif Exemple")
    val deceasedName: String?,
    @Schema(description = NAME_VISIBLE_UNTIL_DESCRIPTION)
    val nameVisibleUntil: Instant,
    @Schema(description = EXPIRES_AT_DESCRIPTION)
    val expiresAt: Instant,
    val createdAt: Instant,
    val publishedAt: Instant?,
    val correctedAt: Instant?,
    @Schema(description = "When the team reviewed it after its publication (E1); null before")
    val reviewedAt: Instant?,
    val withdrawnAt: Instant?,
    val withdrawnBy: WithdrawnBy?,
) {
    override fun toString(): String =
        "PublisherAnnouncementView(id=$id, status=$status, organization=${organization.id}, prayerDate=$prayerDate, " +
            "deceasedName=${redacted(deceasedName)})"
}

@Schema(description = "The announcement published, with its links")
data class PublishedAnnouncement(
    val announcement: PublisherAnnouncementView,
    @Schema(description = "The public page of the announcement, its short link", example = "https://janaza.invalid/AbCdEfGhIj")
    val publicUrl: String,
    @Schema(
        description =
            "The family's withdrawal link (C6), returned here only: show it once and give it to the family. Never stored by " +
                "the API (only its hash) nor logged.",
        example = "https://janaza.invalid/retrait/UUUUUUUUUUUUUUUUUUUUUU",
    )
    val withdrawalUrl: String,
) {
    override fun toString(): String = "PublishedAnnouncement(announcement=$announcement, publicUrl=<redacted>, withdrawalUrl=<redacted>)"
}

/** Response of GET /api/v1/publisher/announcements: the private log of the organizations of the account (C5). */
data class PublisherAnnouncementPage(
    val data: List<PublisherAnnouncementView>,
    val pagination: CursorPagination,
)

@Schema(description = "An announcement as the team sees it: the view of its publisher, and the publisher row that published it")
data class AdminAnnouncementView(
    val id: UUID,
    @Schema(description = "The id of the short link of the public page (ADR 0005)", example = "AbCdEfGhIj")
    val shortId: String,
    val status: AnnouncementStatus,
    @Schema(description = "The mosque or the funeral home that published it")
    val organization: PublisherOrganization,
    @Schema(description = "The publisher row that published it; null once that row is deleted, 12 months after its purge")
    val publisherId: UUID?,
    val mosque: AnnouncementMosque,
    @Schema(description = "Date of the prayer in Brussels")
    val prayerDate: LocalDate,
    val prayer: Prayer,
    @Schema(description = ESTIMATED_TIME_DESCRIPTION, example = "13:30")
    val estimatedTime: String?,
    @Schema(description = "Chooses the anonymous formula; null once the announcement is purged")
    val gender: Gender?,
    val burial: BurialView,
    @Schema(description = "ISO 639-1 code in lower case; null when not given or once purged", example = "ar")
    val ceremonyLanguage: String?,
    @Schema(description = "The consent box was ticked when it was published (C2)")
    val consentName: Boolean,
    @Schema(description = DECEASED_NAME_DESCRIPTION, example = "Fictif Exemple")
    val deceasedName: String?,
    @Schema(description = NAME_VISIBLE_UNTIL_DESCRIPTION)
    val nameVisibleUntil: Instant,
    @Schema(description = EXPIRES_AT_DESCRIPTION)
    val expiresAt: Instant,
    val createdAt: Instant,
    val publishedAt: Instant?,
    val correctedAt: Instant?,
    @Schema(
        description =
            "When the team reviewed it after its publication (E1); null before, and again after a new spelling of the name",
    )
    val reviewedAt: Instant?,
    val withdrawnAt: Instant?,
    val withdrawnBy: WithdrawnBy?,
) {
    override fun toString(): String =
        "AdminAnnouncementView(id=$id, status=$status, organization=${organization.id}, prayerDate=$prayerDate, " +
            "deceasedName=${redacted(deceasedName)})"
}

/** Response of GET /api/v1/admin/announcements. */
data class AdminAnnouncementPage(
    val data: List<AdminAnnouncementView>,
    val pagination: CursorPagination,
)

@Schema(
    description =
        "An announcement as a report or a notification names it (M2-21 spec, sections 7 and 8): never the name. Open the " +
            "announcement for the rest.",
)
data class AnnouncementSummary(
    val id: UUID,
    @Schema(description = "The id of the short link of the public page (ADR 0005)", example = "AbCdEfGhIj")
    val shortId: String,
    val mosque: NotificationMosque,
    @Schema(description = "Date of the prayer in Brussels")
    val prayerDate: LocalDate,
    val prayer: Prayer,
    val status: AnnouncementStatus,
) {
    override fun toString(): String = "AnnouncementSummary(id=$id, status=$status, prayerDate=$prayerDate)"
}

@Schema(
    description =
        "The mosque of the prayer in the public feed, an organization of the public directory: its id names the mosque, " +
            "never the announcement",
)
data class PublicMosque(
    val id: UUID,
    @Schema(example = "Mosquée Fictif Exemple")
    val name: String,
    @Schema(example = "Rue Fictive 1, 1000 Bruxelles")
    val address: String,
    @Schema(description = "The commune of the mosque; null when the directory has none")
    val commune: CommuneRef?,
    val location: Location,
)

@Schema(
    description =
        "An announcement of the public feed (C3; ADR 0003, point 4): the formula of gender, the mosque, the date, the prayer " +
            "and the estimated time, nothing else. Never the name, the short id, the publisher, an id of the announcement " +
            "nor a time of creation or publication (privacy review of the sprint 3 specs, P1).",
)
data class PublicAnnouncementItem(
    @Schema(description = "Chooses the anonymous formula, which the client writes in its language")
    val gender: Gender,
    val mosque: PublicMosque,
    @Schema(description = "Date of the prayer in Brussels: today or later")
    val prayerDate: LocalDate,
    val prayer: Prayer,
    @Schema(description = ESTIMATED_TIME_DESCRIPTION, example = "13:30")
    val estimatedTime: String?,
    @Schema(description = EXPIRES_AT_DESCRIPTION)
    val expiresAt: Instant,
    @Schema(description = "Distance in metres from lat/lon to the mosque; null outside a search by position")
    val distanceM: Double?,
)

/** Response of GET /api/v1/announcements. */
data class PublicAnnouncementPage(
    val data: List<PublicAnnouncementItem>,
    val pagination: CursorPagination,
)

@Schema(description = "The mosque of the prayer, with its position")
data class PageMosque(
    val id: UUID,
    @Schema(example = "Mosquée Fictif Exemple")
    val name: String,
    @Schema(example = "Rue Fictive 1, 1000 Bruxelles")
    val address: String,
    val location: Location,
)

@Schema(description = "The public page of an announcement (ADR 0005, point 3): neither its id, its short id nor its publisher")
data class AnnouncementPageView(
    @Schema(description = DECEASED_NAME_DESCRIPTION, example = "Fictif Exemple")
    val deceasedName: String?,
    val gender: Gender,
    val mosque: PageMosque,
    @Schema(description = "Date of the prayer in Brussels")
    val prayerDate: LocalDate,
    val prayer: Prayer,
    @Schema(description = ESTIMATED_TIME_DESCRIPTION, example = "13:30")
    val estimatedTime: String?,
    val burial: BurialView,
    @Schema(description = "ISO 639-1 code in lower case; null when not given", example = "ar")
    val ceremonyLanguage: String?,
    @Schema(description = NAME_VISIBLE_UNTIL_DESCRIPTION)
    val nameVisibleUntil: Instant,
    @Schema(description = EXPIRES_AT_DESCRIPTION)
    val expiresAt: Instant,
    @Schema(
        description =
            "True once the publisher has corrected it: the page says that the information was updated. Never the time of " +
                "the correction, which a push would date (privacy review of M2-23, M3)",
    )
    val corrected: Boolean,
) {
    override fun toString(): String = "AnnouncementPageView(prayerDate=$prayerDate, prayer=$prayer, deceasedName=${redacted(deceasedName)})"
}

@Schema(description = "The mosque, as a notification names it")
data class NotificationMosque(
    val id: UUID,
    @Schema(example = "Mosquée Fictif Exemple")
    val name: String,
)

@Schema(
    description =
        "What the app puts in the notification of an announcement (ADR 0004, point 5): never the name. The client writes the " +
            "text in its language.",
)
data class NotificationPreview(
    val mosque: NotificationMosque,
    val prayer: Prayer,
    val prayerDate: LocalDate,
)

@Schema(
    description =
        "The test announcement (E1): nothing is published, broadcast nor stored but the time of the test. The preview of the " +
            "page and of the notification, as if the announcement were published now.",
)
data class TestAnnouncement(
    @Schema(description = "The time of this test, now set on the publisher")
    val testAnnouncementAt: Instant,
    val page: AnnouncementPageView,
    val notification: NotificationPreview,
) {
    override fun toString(): String = "TestAnnouncement(testAnnouncementAt=$testAnnouncementAt, page=$page)"
}

@Schema(description = "The family's new withdrawal link (C6; ADR 0003, R7): the previous one no longer works")
data class WithdrawalLink(
    @Schema(
        description = "Returned here only: show it once and give it to the family. Never stored by the API (only its hash) nor logged.",
        example = "https://janaza.invalid/retrait/UUUUUUUUUUUUUUUUUUUUUU",
    )
    val withdrawalUrl: String,
) {
    override fun toString(): String = "WithdrawalLink(withdrawalUrl=<redacted>)"
}

@Schema(description = "The mosque of the prayer, as the withdrawal page shows it")
data class WithdrawalMosque(
    @Schema(example = "Mosquée Fictif Exemple")
    val name: String,
    @Schema(example = "Rue Fictive 1, 1000 Bruxelles")
    val address: String,
)

@Schema(
    description =
        "What the withdrawal page shows before the relative confirms (ADR 0005, point 3): neither the name, the gender nor " +
            "any id of the announcement",
)
data class WithdrawalPreview(
    val mosque: WithdrawalMosque,
    @Schema(description = "Date of the prayer in Brussels")
    val prayerDate: LocalDate,
    val prayer: Prayer,
    @Schema(description = ESTIMATED_TIME_DESCRIPTION, example = "13:30")
    val estimatedTime: String?,
)
