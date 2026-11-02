package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementMosqueRecord
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.Burial
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.WithdrawnBy
import be.mazipro.janaza.announcement.view.AnnouncementCemetery
import be.mazipro.janaza.announcement.view.AnnouncementMosque
import be.mazipro.janaza.announcement.view.BurialView
import be.mazipro.janaza.announcement.view.NotificationMosque
import be.mazipro.janaza.announcement.view.NotificationPreview
import be.mazipro.janaza.announcement.view.PageMosque
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.publisher.PublisherOrganization
import be.mazipro.janaza.publisher.PublisherOrganizationType
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * The single builder of the responses that carry an announcement (ADR 0003, point 4; M2-17 spec, section 7): the name
 * until name_expires_at only, at the second, whatever the job did; both deadlines always. Fictitious names only.
 */
class AnnouncementViewsTest {
    @Test
    fun `N5 shows the name until name_expires_at, never at it nor after, and never for an anonymous announcement`() {
        assertEquals(NAME, AnnouncementViews.visibleName(NAME, NAME_END, NAME_END.minusSeconds(1)))
        assertNull(AnnouncementViews.visibleName(NAME, NAME_END, NAME_END))
        assertNull(AnnouncementViews.visibleName(NAME, NAME_END, NAME_END.plusSeconds(1)))
        assertNull(AnnouncementViews.visibleName(null, NAME_END, NAME_END.minusSeconds(1)))
    }

    @Test
    fun `M2-17 builds the view of the publisher with both deadlines, the name before its end only`() {
        val view = AnnouncementViews.forPublisher(RECORD, NAME_END.minusSeconds(1))

        assertEquals(RECORD.id, view.id)
        assertEquals("AbCdEfGhIj", view.shortId)
        assertEquals(AnnouncementStatus.PUBLISHED, view.status)
        assertEquals(ORGANIZATION, view.organization)
        assertEquals(AnnouncementMosque(MOSQUE.id, MOSQUE.name, MOSQUE.address), view.mosque)
        assertEquals(PRAYER_DATE, view.prayerDate)
        assertEquals(Prayer.DHUHR, view.prayer)
        assertEquals("09:05", view.estimatedTime)
        assertEquals(Gender.FEMALE, view.gender)
        assertEquals(BurialView(BurialKind.CEMETERY, AnnouncementCemetery(CEMETERY.key, CEMETERY.name), null), view.burial)
        assertEquals("ar", view.ceremonyLanguage)
        assertEquals(true, view.consentName)
        assertEquals(NAME, view.deceasedName)
        assertEquals(NAME_END, view.nameVisibleUntil)
        assertEquals(END, view.expiresAt)
        assertEquals(CREATED, view.createdAt)
        assertEquals(CREATED, view.publishedAt)
        assertNull(view.correctedAt)
        assertNull(view.reviewedAt)
        assertNull(view.withdrawnAt)
        assertNull(view.withdrawnBy)
        assertNull(AnnouncementViews.forPublisher(RECORD, NAME_END).deceasedName)
    }

    @Test
    fun `R21 a purged announcement keeps its date, prayer, mosque, burial kind and status, without name nor detail`() {
        val purged =
            RECORD.copy(
                status = AnnouncementStatus.WITHDRAWN,
                estimatedTime = null,
                gender = null,
                cemetery = null,
                ceremonyLanguage = null,
                deceasedDisplay = null,
                withdrawnAt = CREATED,
                withdrawnBy = WithdrawnBy.RELATIVE,
                purgedAt = CREATED,
            )

        val view = AnnouncementViews.forPublisher(purged, CREATED)

        assertEquals(BurialView(BurialKind.CEMETERY, null, null), view.burial)
        assertNull(view.estimatedTime)
        assertNull(view.gender)
        assertNull(view.deceasedName)
        assertEquals(WithdrawnBy.RELATIVE, view.withdrawnBy)
    }

    @Test
    fun `C6 P2 the answer to a publication holds the links, and its toString neither the links nor the name`() {
        val published =
            AnnouncementViews.published(
                RECORD,
                CREATED,
                "http://localhost:4321/AbCdEfGhIj",
                "http://localhost:4321/retrait/$TOKEN",
            )

        assertEquals(AnnouncementViews.forPublisher(RECORD, CREATED), published.announcement)
        assertEquals("http://localhost:4321/retrait/$TOKEN", published.withdrawalUrl)
        listOf(published.toString(), published.announcement.toString(), RECORD.toString()).forEach { printed ->
            listOf(NAME, TOKEN, "AbCdEfGhIj").forEach { assertFalse(it in printed, printed) }
        }
    }

    @Test
    fun `E1 ADR 0004 the preview of the test mode, as if published now, the page with the name, a notification without it`() {
        val now = Instant.parse("2026-11-02T08:00:00Z")
        val preview = AnnouncementViews.testPreview(DRAFT, now)

        assertEquals(now, preview.testAnnouncementAt)
        val page = preview.page
        assertEquals(NAME, page.deceasedName)
        assertEquals(Gender.FEMALE, page.gender)
        assertEquals(PageMosque(MOSQUE.id, MOSQUE.name, MOSQUE.address, Location(50.85, 4.35)), page.mosque)
        assertEquals(PRAYER_DATE, page.prayerDate)
        assertEquals(Prayer.DHUHR, page.prayer)
        assertNull(page.estimatedTime)
        assertEquals(BurialView(BurialKind.REPATRIATION, null, "MA"), page.burial)
        assertNull(page.ceremonyLanguage)
        assertEquals(NAME_END, page.nameVisibleUntil)
        assertEquals(END, page.expiresAt)
        assertNull(page.correctedAt)
        assertEquals(NotificationPreview(NotificationMosque(MOSQUE.id, MOSQUE.name), Prayer.DHUHR, PRAYER_DATE), preview.notification)
        listOf(preview.toString(), page.toString(), preview.notification.toString(), DRAFT.toString()).forEach {
            assertFalse(NAME in it, it)
        }
    }

    private companion object {
        const val NAME = "Fictif Vue"
        const val TOKEN = "UUUUUUUUUUUUUUUUUUUUUU"
        val PRAYER_DATE: LocalDate = LocalDate.of(2026, 12, 3)
        val CREATED: Instant = Instant.parse("2026-12-01T10:30:00Z")
        val NAME_END: Instant = Instant.parse("2026-12-04T23:00:00Z")
        val END: Instant = Instant.parse("2026-12-09T23:00:00Z")
        val ORGANIZATION = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.MOSQUE, "Fictif Mosquée")
        val MOSQUE = MosqueReference(UUID.randomUUID(), "Fictif Mosquée", "Rue Fictive 1, 1000 Bruxelles", Location(50.85, 4.35))
        val CEMETERY = CemeteryReference("cimetiere-fictif-exemple", "Fictif Cimetière")

        val RECORD =
            AnnouncementRecord(
                id = UUID.randomUUID(),
                shortId = "AbCdEfGhIj",
                status = AnnouncementStatus.PUBLISHED,
                organization = ORGANIZATION,
                publisherId = UUID.randomUUID(),
                mosque = AnnouncementMosqueRecord(MOSQUE.id, MOSQUE.name, MOSQUE.address, MOSQUE.location),
                prayerDate = PRAYER_DATE,
                prayer = Prayer.DHUHR,
                estimatedTime = LocalTime.of(9, 5),
                gender = Gender.FEMALE,
                burialKind = BurialKind.CEMETERY,
                cemetery = CEMETERY,
                repatriationCountry = null,
                ceremonyLanguage = "ar",
                consentName = true,
                consentTextVersion = ConsentText.CURRENT_VERSION,
                deceasedDisplay = NAME,
                createdAt = CREATED,
                publishedAt = CREATED,
                correctedAt = null,
                reviewedAt = null,
                withdrawnAt = null,
                withdrawnBy = null,
                nameExpiresAt = NAME_END,
                expiresAt = END,
                purgedAt = null,
            )

        val DRAFT =
            AnnouncementDraft(
                organizationId = ORGANIZATION.id,
                publisherId = UUID.randomUUID(),
                mosque = MOSQUE,
                prayerDate = PRAYER_DATE,
                prayer = Prayer.DHUHR,
                estimatedTime = null,
                gender = Gender.FEMALE,
                burial = Burial(BurialKind.REPATRIATION, country = "MA"),
                ceremonyLanguage = null,
                consentName = true,
                consentTextVersion = ConsentText.CURRENT_VERSION,
                deceasedName = NAME,
            )
    }
}
