package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.view.AnnouncementCemetery
import be.mazipro.janaza.announcement.view.AnnouncementMosque
import be.mazipro.janaza.announcement.view.AnnouncementPageView
import be.mazipro.janaza.announcement.view.BurialView
import be.mazipro.janaza.announcement.view.NotificationMosque
import be.mazipro.janaza.announcement.view.NotificationPreview
import be.mazipro.janaza.announcement.view.PageMosque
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
 * of the publisher and the preview of the test mode; M2-19: the preview of the withdrawal page; M2-21 adds the public
 * feed, the page and the view of the team.
 *
 * Every view returns the name only while `now < name_expires_at`, whatever the hourly job has done, and always returns
 * both deadlines, which no client computes again. [now] comes from the injected clock: pure functions.
 */
object AnnouncementViews {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    /** The name to show at [now]: [deceasedDisplay] before [nameExpiresAt], else none (ADR 0003, points 4 and 6). */
    fun visibleName(
        deceasedDisplay: String?,
        nameExpiresAt: Instant,
        now: Instant,
    ): String? = deceasedDisplay?.takeIf { now.isBefore(nameExpiresAt) }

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
                    correctedAt = null,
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
