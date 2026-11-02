package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementMosqueRecord
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.AnnouncementSummaryRecord
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.PublicAnnouncementRow
import be.mazipro.janaza.announcement.PublicMosqueRecord
import be.mazipro.janaza.announcement.view.AnnouncementCemetery
import be.mazipro.janaza.announcement.view.AnnouncementSummary
import be.mazipro.janaza.announcement.view.BurialView
import be.mazipro.janaza.announcement.view.NotificationMosque
import be.mazipro.janaza.announcement.view.PageMosque
import be.mazipro.janaza.announcement.view.PublicAnnouncementItem
import be.mazipro.janaza.announcement.view.PublicMosque
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.directory.CommuneRef
import be.mazipro.janaza.publisher.PublisherOrganization
import be.mazipro.janaza.publisher.PublisherOrganizationType
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.reflect.full.memberProperties
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The views of M2-21 (ADR 0003, point 4; ADR 0005, point 3; M2-21 spec, section 2): the public item only for a published,
 * live announcement and without any field that identifies it (P1), the page with the name until name_expires_at to the
 * second, 410 only for a withdrawal before the end, and the team's view. Fictitious names only.
 */
class AnnouncementReadViewsTest {
    @Test
    fun `C3 an announcement is live while published and before expires_at, never at it`() {
        assertTrue(AnnouncementViews.isLive(AnnouncementStatus.PUBLISHED, END, END.minusSeconds(1)))
        assertFalse(AnnouncementViews.isLive(AnnouncementStatus.PUBLISHED, END, END))
        AnnouncementStatus.entries.filter { it != AnnouncementStatus.PUBLISHED }.forEach {
            assertFalse(AnnouncementViews.isLive(it, END, END.minusSeconds(1)), "$it")
        }
    }

    @Test
    fun `C3 P1 the public item holds the formula, the mosque, the date, the prayer and the time, nothing that names it`() {
        val item = AnnouncementViews.publicItem(ROW, END.minusSeconds(1))

        assertEquals(
            PublicAnnouncementItem(
                gender = Gender.FEMALE,
                mosque = PublicMosque(MOSQUE_ID, "Fictif Mosquée", "Rue Fictive 1, 1000 Bruxelles", COMMUNE, LOCATION),
                prayerDate = PRAYER_DATE,
                prayer = Prayer.ASR,
                estimatedTime = "15:05",
                expiresAt = END,
                distanceM = 1234.5,
            ),
            item,
        )
        // The rule holds at compilation: the class has no other field.
        assertEquals(
            setOf("gender", "mosque", "prayerDate", "prayer", "estimatedTime", "expiresAt", "distanceM"),
            PublicAnnouncementItem::class.memberProperties.map { it.name }.toSet(),
        )
        assertFalse(ROW.shortId in item.toString())
    }

    @Test
    fun `C3 C5 no public item for an announcement withdrawn, expired, a draft, past its end or without gender`() {
        assertNull(AnnouncementViews.publicItem(ROW, END))
        assertNull(AnnouncementViews.publicItem(ROW.copy(gender = null), END.minusSeconds(1)))
        listOf(AnnouncementStatus.DRAFT, AnnouncementStatus.WITHDRAWN, AnnouncementStatus.EXPIRED).forEach {
            assertNull(AnnouncementViews.publicItem(ROW.copy(status = it), END.minusSeconds(1)), "$it")
        }
    }

    @Test
    fun `ADR 0005 the page shows the name until name_expires_at to the second, null at it, then without name until the end`() {
        val before = assertIs<AnnouncementViews.Page.Published>(AnnouncementViews.page(RECORD, NAME_END.minusSeconds(1))).view

        assertEquals(NAME, before.deceasedName)
        assertEquals(Gender.FEMALE, before.gender)
        assertEquals(PageMosque(MOSQUE_ID, "Fictif Mosquée", "Rue Fictive 1, 1000 Bruxelles", LOCATION), before.mosque)
        assertEquals(PRAYER_DATE, before.prayerDate)
        assertEquals(Prayer.ASR, before.prayer)
        assertEquals("15:05", before.estimatedTime)
        assertEquals(BurialView(BurialKind.CEMETERY, AnnouncementCemetery("cimetiere-fictif-vue", "Fictif Cimetière"), null), before.burial)
        assertEquals("tr", before.ceremonyLanguage)
        assertEquals(NAME_END, before.nameVisibleUntil)
        assertEquals(END, before.expiresAt)
        assertTrue(before.corrected, "M3: whether it was corrected, never when")
        val at = assertIs<AnnouncementViews.Page.Published>(AnnouncementViews.page(RECORD, NAME_END)).view
        assertNull(at.deceasedName)
        val last = assertIs<AnnouncementViews.Page.Published>(AnnouncementViews.page(RECORD, END.minusSeconds(1))).view
        assertNull(last.deceasedName)
        val uncorrected = assertIs<AnnouncementViews.Page.Published>(AnnouncementViews.page(RECORD.copy(correctedAt = null), CREATED)).view
        assertFalse(uncorrected.corrected)
        assertFalse(NAME in before.toString())
    }

    @Test
    fun `ADR 0005 a withdrawn page is gone before the end, not found at it, and any other state is not found`() {
        val withdrawn = RECORD.copy(status = AnnouncementStatus.WITHDRAWN, gender = null, deceasedDisplay = null, purgedAt = CREATED)

        assertEquals(AnnouncementViews.Page.Withdrawn, AnnouncementViews.page(withdrawn, END.minusSeconds(1)))
        assertEquals(AnnouncementViews.Page.NotFound, AnnouncementViews.page(withdrawn, END))
        assertEquals(AnnouncementViews.Page.NotFound, AnnouncementViews.page(RECORD, END))
        assertEquals(AnnouncementViews.Page.NotFound, AnnouncementViews.page(RECORD.copy(gender = null), CREATED))
        listOf(AnnouncementStatus.DRAFT, AnnouncementStatus.EXPIRED).forEach {
            assertEquals(AnnouncementViews.Page.NotFound, AnnouncementViews.page(RECORD.copy(status = it), CREATED), "$it")
        }
    }

    @Test
    fun `E1 F3 the team's view is the publisher's, with the publisher row, and the name until its end only`() {
        val publisher = AnnouncementViews.forPublisher(RECORD, NAME_END.minusSeconds(1))
        val admin = AnnouncementViews.forAdmin(RECORD, NAME_END.minusSeconds(1))

        assertEquals(RECORD.publisherId, admin.publisherId)
        val shared = PUBLISHER_FIELDS.associateWith { name -> admin.property(name) }
        assertEquals(PUBLISHER_FIELDS.associateWith { name -> publisher.property(name) }, shared)
        assertEquals(NAME, admin.deceasedName)
        assertNull(AnnouncementViews.forAdmin(RECORD, NAME_END).deceasedName)
        assertNull(AnnouncementViews.forAdmin(RECORD.copy(publisherId = null), CREATED).publisherId)
        assertFalse(NAME in admin.toString())
        assertFalse("AbCdEfGhIj" in admin.toString())
    }

    @Test
    fun `F3 the summary of a report or a notification never names the deceased, and its toString hides the short id`() {
        val record =
            AnnouncementSummaryRecord(
                RECORD.id,
                "AbCdEfGhIj",
                MOSQUE_ID,
                "Fictif Mosquée",
                PRAYER_DATE,
                Prayer.ASR,
                AnnouncementStatus.EXPIRED,
            )

        val summary = AnnouncementViews.summary(record)

        assertEquals(
            AnnouncementSummary(
                RECORD.id,
                "AbCdEfGhIj",
                NotificationMosque(MOSQUE_ID, "Fictif Mosquée"),
                PRAYER_DATE,
                Prayer.ASR,
                AnnouncementStatus.EXPIRED,
            ),
            summary,
        )
        listOf(summary.toString(), record.toString()).forEach { assertFalse("AbCdEfGhIj" in it, it) }
    }

    private fun Any.property(name: String): Any? =
        this::class
            .memberProperties
            .single { it.name == name }
            .getter
            .call(this)

    private companion object {
        const val NAME = "Fictif Lecture"
        val PRAYER_DATE: LocalDate = LocalDate.of(2026, 12, 3)
        val CREATED: Instant = Instant.parse("2026-12-01T10:30:00Z")
        val CORRECTED: Instant = Instant.parse("2026-12-01T11:00:00Z")
        val NAME_END: Instant = Instant.parse("2026-12-04T23:00:00Z")
        val END: Instant = Instant.parse("2026-12-09T23:00:00Z")
        val MOSQUE_ID: UUID = UUID.randomUUID()
        val LOCATION = Location(50.85, 4.35)
        val COMMUNE = CommuneRef("21004", "Bruxelles", "Brussel")

        /** The fields of the publisher's view, all in the team's view too. */
        val PUBLISHER_FIELDS =
            listOf(
                "id",
                "shortId",
                "status",
                "organization",
                "mosque",
                "prayerDate",
                "prayer",
                "estimatedTime",
                "gender",
                "burial",
                "ceremonyLanguage",
                "consentName",
                "deceasedName",
                "nameVisibleUntil",
                "expiresAt",
                "createdAt",
                "publishedAt",
                "correctedAt",
                "reviewedAt",
                "withdrawnAt",
                "withdrawnBy",
            )

        val ROW =
            PublicAnnouncementRow(
                shortId = "FluxRow001",
                status = AnnouncementStatus.PUBLISHED,
                mosque = PublicMosqueRecord(MOSQUE_ID, "Fictif Mosquée", "Rue Fictive 1, 1000 Bruxelles", COMMUNE, LOCATION),
                prayerDate = PRAYER_DATE,
                prayer = Prayer.ASR,
                estimatedTime = LocalTime.of(15, 5),
                gender = Gender.FEMALE,
                expiresAt = END,
                distanceMeters = 1234.5,
            )

        val RECORD =
            AnnouncementRecord(
                id = UUID.randomUUID(),
                shortId = "AbCdEfGhIj",
                status = AnnouncementStatus.PUBLISHED,
                organization = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.FUNERAL_HOME, "Fictif Pompes funèbres"),
                publisherId = UUID.randomUUID(),
                mosque = AnnouncementMosqueRecord(MOSQUE_ID, "Fictif Mosquée", "Rue Fictive 1, 1000 Bruxelles", LOCATION),
                prayerDate = PRAYER_DATE,
                prayer = Prayer.ASR,
                estimatedTime = LocalTime.of(15, 5),
                gender = Gender.FEMALE,
                burialKind = BurialKind.CEMETERY,
                cemetery = CemeteryReference("cimetiere-fictif-vue", "Fictif Cimetière"),
                repatriationCountry = null,
                ceremonyLanguage = "tr",
                consentName = true,
                consentTextVersion = ConsentText.CURRENT_VERSION,
                deceasedDisplay = NAME,
                createdAt = CREATED,
                publishedAt = CREATED,
                correctedAt = CORRECTED,
                reviewedAt = null,
                withdrawnAt = null,
                withdrawnBy = null,
                nameExpiresAt = NAME_END,
                expiresAt = END,
                purgedAt = null,
            )
    }
}
