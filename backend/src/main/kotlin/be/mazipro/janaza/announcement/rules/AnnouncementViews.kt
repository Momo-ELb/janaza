package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.AnnouncementSummaryRecord
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.PublicAnnouncementRow
import be.mazipro.janaza.announcement.view.AdminAnnouncementView
import be.mazipro.janaza.announcement.view.AnnouncementCemetery
import be.mazipro.janaza.announcement.view.AnnouncementMosque
import be.mazipro.janaza.announcement.view.AnnouncementPageView
import be.mazipro.janaza.announcement.view.AnnouncementSummary
import be.mazipro.janaza.announcement.view.BurialView
import be.mazipro.janaza.announcement.view.NotificationMosque
import be.mazipro.janaza.announcement.view.NotificationPreview
import be.mazipro.janaza.announcement.view.PageMosque
import be.mazipro.janaza.announcement.view.PublicAnnouncementItem
import be.mazipro.janaza.announcement.view.PublicMosque
import be.mazipro.janaza.announcement.view.PublishedAnnouncement
import be.mazipro.janaza.announcement.view.PublisherAnnouncementView
import be.mazipro.janaza.announcement.view.TestAnnouncement
import be.mazipro.janaza.announcement.view.WithdrawalMosque
import be.mazipro.janaza.announcement.view.WithdrawalPreview
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The only builder of the responses that carry an announcement (ADR 0003, point 4; M2-17 spec, section 7). M2-17: the view
 * of the publisher and the preview of the test mode; M2-19: the preview of the withdrawal page; M2-21: the public feed,
 * the page, the view of the team and the summary of the reports and notifications.
 *
 * Every view returns the name only while `now < name_expires_at`, whatever the hourly job has done, and always returns
 * both deadlines, which no client computes again. [now] comes from the injected clock: pure functions.
 *
 * No response without an account carries the UUID of an announcement nor its time of creation: Google receives that UUID
 * in every push (ADR 0004, point 4; privacy review of the sprint 3 specs, P1). The tasks to come keep it so:
 * - M2-32: the receipt (POST /api/v1/me/deliveries/{announcementId}/receipt) answers 404 when the account has no delivery
 *   row for the announcement (ADR 0003, point 4), so that a known UUID, the one Google sees, never opens the name;
 * - M2-29: neither the page /{shortId}, the .ics file (its UID included) nor the text of a share carries that UUID; the
 *   UID of the .ics is drawn at random on each download, neither the UUID nor the short id.
 */
@Suppress("TooManyFunctions") // The single builder of the responses: one function per view.
object AnnouncementViews {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    /** The name to show at [now]: [deceasedDisplay] before [nameExpiresAt], else none (ADR 0003, points 4 and 6). */
    fun visibleName(
        deceasedDisplay: String?,
        nameExpiresAt: Instant,
        now: Instant,
    ): String? = deceasedDisplay?.takeIf { now.isBefore(nameExpiresAt) }

    /** True when an announcement of [status] is published and live at [now] (ADR 0003, point 5). */
    fun isLive(
        status: AnnouncementStatus,
        expiresAt: Instant,
        now: Instant,
    ): Boolean = status == AnnouncementStatus.PUBLISHED && now.isBefore(expiresAt)

    /**
     * An item of the public feed (C3; M2-21 spec, section 2), or null unless [row] is published and live at [now]: the
     * query filters too, this is the second barrier. Built from another class than the other views: it has no field for a
     * name, a short id, a publisher, an id of the announcement nor a time of creation (P1).
     */
    fun publicItem(
        row: PublicAnnouncementRow,
        now: Instant,
    ): PublicAnnouncementItem? {
        // A live announcement always has a gender (announcement_live_fields): the check only satisfies the type.
        val gender = row.gender
        if (!isLive(row.status, row.expiresAt, now) || gender == null) return null
        val mosque = row.mosque
        return PublicAnnouncementItem(
            gender = gender,
            mosque = PublicMosque(mosque.id, mosque.name, mosque.address, mosque.commune, mosque.location),
            prayerDate = row.prayerDate,
            prayer = row.prayer,
            estimatedTime = time(row.estimatedTime),
            expiresAt = row.expiresAt,
            distanceM = row.distanceMeters,
        )
    }

    /** What the public page /{shortId} shows of an announcement (ADR 0005, point 3; M2-21 spec, section 4). */
    sealed interface Page {
        /** Published and live: the page, with the name until name_expires_at. */
        data class Published(
            val view: AnnouncementPageView,
        ) : Page

        /** Withdrawn before its end: the page says so (410), without anything else. */
        data object Withdrawn : Page

        /** A draft, an announcement expired or past its end: the same answer as an unknown short id (404). */
        data object NotFound : Page
    }

    /** The page of [record] at [now]: published and live, withdrawn before its end, or not found. */
    fun page(
        record: AnnouncementRecord,
        now: Instant,
    ): Page {
        val gender = record.gender
        return when {
            isLive(record.status, record.expiresAt, now) && gender != null -> Page.Published(pageView(record, gender, now))
            record.status == AnnouncementStatus.WITHDRAWN && now.isBefore(record.expiresAt) -> Page.Withdrawn
            else -> Page.NotFound
        }
    }

    /** An announcement as the team sees it, whatever its status: the view of its publisher and the publisher row. */
    fun forAdmin(
        record: AnnouncementRecord,
        now: Instant,
    ): AdminAnnouncementView {
        val view = forPublisher(record, now)
        return AdminAnnouncementView(
            id = view.id,
            shortId = view.shortId,
            status = view.status,
            organization = view.organization,
            publisherId = record.publisherId,
            mosque = view.mosque,
            prayerDate = view.prayerDate,
            prayer = view.prayer,
            estimatedTime = view.estimatedTime,
            gender = view.gender,
            burial = view.burial,
            ceremonyLanguage = view.ceremonyLanguage,
            consentName = view.consentName,
            deceasedName = view.deceasedName,
            nameVisibleUntil = view.nameVisibleUntil,
            expiresAt = view.expiresAt,
            createdAt = view.createdAt,
            publishedAt = view.publishedAt,
            correctedAt = view.correctedAt,
            reviewedAt = view.reviewedAt,
            withdrawnAt = view.withdrawnAt,
            withdrawnBy = view.withdrawnBy,
        )
    }

    /** What a report or a notification says of an announcement (M2-21 spec, sections 7 and 8): never the name. */
    fun summary(record: AnnouncementSummaryRecord): AnnouncementSummary =
        AnnouncementSummary(
            id = record.id,
            shortId = record.shortId,
            mosque = NotificationMosque(record.mosqueId, record.mosqueName),
            prayerDate = record.prayerDate,
            prayer = record.prayer,
            status = record.status,
        )

    private fun pageView(
        record: AnnouncementRecord,
        gender: Gender,
        now: Instant,
    ): AnnouncementPageView {
        val mosque = record.mosque
        return AnnouncementPageView(
            deceasedName = visibleName(record.deceasedDisplay, record.nameExpiresAt, now),
            gender = gender,
            mosque = PageMosque(mosque.id, mosque.name, mosque.address, mosque.location),
            prayerDate = record.prayerDate,
            prayer = record.prayer,
            estimatedTime = time(record.estimatedTime),
            burial = BurialView(record.burialKind, cemetery(record.cemetery), record.repatriationCountry),
            ceremonyLanguage = record.ceremonyLanguage,
            nameVisibleUntil = record.nameExpiresAt,
            expiresAt = record.expiresAt,
            corrected = record.correctedAt != null,
        )
    }

    /** An announcement as its publisher sees it, whatever its status (its private log, M2-21). */
    fun forPublisher(
        record: AnnouncementRecord,
        now: Instant,
    ): PublisherAnnouncementView =
        PublisherAnnouncementView(
            id = record.id,
            shortId = record.shortId,
            status = record.status,
            organization = record.organization,
            mosque = AnnouncementMosque(record.mosque.id, record.mosque.name, record.mosque.address),
            prayerDate = record.prayerDate,
            prayer = record.prayer,
            estimatedTime = time(record.estimatedTime),
            gender = record.gender,
            burial = BurialView(record.burialKind, cemetery(record.cemetery), record.repatriationCountry),
            ceremonyLanguage = record.ceremonyLanguage,
            consentName = record.consentName,
            deceasedName = visibleName(record.deceasedDisplay, record.nameExpiresAt, now),
            nameVisibleUntil = record.nameExpiresAt,
            expiresAt = record.expiresAt,
            createdAt = record.createdAt,
            publishedAt = record.publishedAt,
            correctedAt = record.correctedAt,
            reviewedAt = record.reviewedAt,
            withdrawnAt = record.withdrawnAt,
            withdrawnBy = record.withdrawnBy,
        )

    /** The answer to a publication: the announcement, its public page and the family's withdrawal link, shown once. */
    fun published(
        record: AnnouncementRecord,
        now: Instant,
        publicUrl: String,
        withdrawalUrl: String,
    ): PublishedAnnouncement = PublishedAnnouncement(forPublisher(record, now), publicUrl, withdrawalUrl)

    /**
     * The preview of the test mode (E1), as if [draft] were published at [now]: the public page (the shape of M2-21,
     * section 4) and the notification, which never holds the name (ADR 0004, point 5). The deadlines come from [Deadlines].
     */
    fun testPreview(
        draft: AnnouncementDraft,
        now: Instant,
    ): TestAnnouncement {
        val nameExpiresAt = Deadlines.nameExpiresAt(draft.prayerDate)
        val mosque = draft.mosque
        return TestAnnouncement(
            testAnnouncementAt = now,
            page =
                AnnouncementPageView(
                    deceasedName = visibleName(draft.deceasedName, nameExpiresAt, now),
                    gender = draft.gender,
                    mosque = PageMosque(mosque.id, mosque.name, mosque.address, mosque.location),
                    prayerDate = draft.prayerDate,
                    prayer = draft.prayer,
                    estimatedTime = time(draft.estimatedTime),
                    burial = BurialView(draft.burial.kind, cemetery(draft.burial.cemetery), draft.burial.country),
                    ceremonyLanguage = draft.ceremonyLanguage,
                    nameVisibleUntil = nameExpiresAt,
                    expiresAt = Deadlines.expiresAt(draft.prayerDate),
                    corrected = false,
                ),
            notification = NotificationPreview(NotificationMosque(mosque.id, mosque.name), draft.prayer, draft.prayerDate),
        )
    }

    /**
     * What the withdrawal page of a relative shows (C6; ADR 0005, point 3; M2-19 spec, section 7.2): the mosque, the date,
     * the prayer and the time. Never the name, the gender nor an id.
     */
    fun withdrawalPreview(record: AnnouncementRecord): WithdrawalPreview =
        WithdrawalPreview(
            mosque = WithdrawalMosque(record.mosque.name, record.mosque.address),
            prayerDate = record.prayerDate,
            prayer = record.prayer,
            estimatedTime = time(record.estimatedTime),
        )

    private fun time(time: LocalTime?): String? = time?.format(TIME)

    private fun cemetery(cemetery: CemeteryReference?): AnnouncementCemetery? = cemetery?.let { AnnouncementCemetery(it.key, it.name) }
}
