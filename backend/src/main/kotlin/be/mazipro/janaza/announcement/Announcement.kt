package be.mazipro.janaza.announcement

import be.mazipro.janaza.content.Location
import be.mazipro.janaza.directory.CommuneRef
import be.mazipro.janaza.publisher.PublisherOrganization
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

// The announcement of a funeral prayer (C1-C6, E1; ADR 0003, points 2, 4 and 5), as the database holds it (V10).

/** The prayer after which the janaza is held (N12: the app computes no prayer time). JUMUA is on Fridays only. */
enum class Prayer { FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA }

/** Chooses the anonymous formula, "a brother" or "a sister of the community", that each client writes in its language. */
enum class Gender { MALE, FEMALE }

/** Where the deceased is buried: not known yet, in a cemetery of the directory, or abroad (repatriation). */
enum class BurialKind { UNKNOWN, CEMETERY, REPATRIATION }

/** ADR 0003, point 5: WITHDRAWN and EXPIRED are final. No route creates a DRAFT in V1. */
enum class AnnouncementStatus { DRAFT, PUBLISHED, WITHDRAWN, EXPIRED }

/** Who withdrew an announcement: its publisher, the team, or a relative through the withdrawal link (C6). */
enum class WithdrawnBy { PUBLISHER, TEAM, RELATIVE }

/** The mosque of a prayer: an organization of type MOSQUE of the directory, not withdrawn. */
data class MosqueReference(
    val id: UUID,
    val name: String,
    val address: String,
    val location: Location,
)

/** A cemetery of the directory that exists (not PLANNED) and is not withdrawn. */
data class CemeteryReference(
    val key: String,
    val name: String,
)

/** Where the deceased is buried, checked: a [cemetery] for CEMETERY only, a [country] (ISO 3166-1) for REPATRIATION only. */
data class Burial(
    val kind: BurialKind,
    val cemetery: CemeteryReference? = null,
    val country: String? = null,
)

/**
 * An announcement checked against every rule of the API (M2-17 spec, section 5.1), ready to be published or previewed in
 * test mode: anonymous unless [consentName] and [deceasedName], which is normalized (NFC, single spaces). [publisherId] is
 * the active publisher row of the account for [organizationId]. [toString] never shows the name (ADR 0003, point 1).
 */
data class AnnouncementDraft(
    val organizationId: UUID,
    val publisherId: UUID,
    val mosque: MosqueReference,
    val prayerDate: LocalDate,
    val prayer: Prayer,
    val estimatedTime: LocalTime?,
    val gender: Gender,
    val burial: Burial,
    val ceremonyLanguage: String?,
    val consentName: Boolean,
    val consentTextVersion: String?,
    val deceasedName: String?,
) {
    override fun toString(): String =
        "AnnouncementDraft(organizationId=$organizationId, publisherId=$publisherId, mosque=${mosque.id}, prayerDate=$prayerDate, " +
            "prayer=$prayer, gender=$gender, burial=${burial.kind}, consentName=$consentName, deceasedName=" +
            (if (deceasedName == null) "null" else "<redacted>") + ")"
}

/** The mosque of an announcement as the publisher sees it, with its position for the public page (M2-21 spec, section 4). */
data class AnnouncementMosqueRecord(
    val id: UUID,
    val name: String,
    val address: String,
    val location: Location,
)

/**
 * An announcement row with the names of its organization, its mosque and its cemetery (V10). [deceasedDisplay] is the
 * consented name, or null; [toString] never shows it, nor the short id, which opens the page (ADR 0005).
 */
data class AnnouncementRecord(
    val id: UUID,
    val shortId: String,
    val status: AnnouncementStatus,
    val organization: PublisherOrganization,
    val publisherId: UUID?,
    val mosque: AnnouncementMosqueRecord,
    val prayerDate: LocalDate,
    val prayer: Prayer,
    val estimatedTime: LocalTime?,
    val gender: Gender?,
    val burialKind: BurialKind,
    val cemetery: CemeteryReference?,
    val repatriationCountry: String?,
    val ceremonyLanguage: String?,
    val consentName: Boolean,
    val consentTextVersion: String?,
    val deceasedDisplay: String?,
    val createdAt: Instant,
    val publishedAt: Instant?,
    val correctedAt: Instant?,
    val reviewedAt: Instant?,
    val withdrawnAt: Instant?,
    val withdrawnBy: WithdrawnBy?,
    val nameExpiresAt: Instant,
    val expiresAt: Instant,
    val purgedAt: Instant?,
) {
    override fun toString(): String =
        "AnnouncementRecord(id=$id, status=$status, organization=${organization.id}, prayerDate=$prayerDate, deceasedDisplay=" +
            (if (deceasedDisplay == null) "null" else "<redacted>") + ")"
}

/** The mosque of a prayer as the public feed shows it: an organization of the public directory (M2-21 spec, section 3). */
data class PublicMosqueRecord(
    val id: UUID,
    val name: String,
    val address: String,
    val commune: CommuneRef?,
    val location: Location,
)

/**
 * A row of the public feed (C3; M2-21 spec, section 3), read without the name, the publisher, the id or any time of
 * creation or publication (privacy review of the sprint 3 specs, P1). [shortId] only breaks the ties of the keyset of the
 * feed, in place of the UUID v7 whose order is the order of creation (privacy review of M2-23, M2): it goes into the
 * encrypted cursor, never into a response nor a log. [distanceMeters] in a search by position only.
 */
data class PublicAnnouncementRow(
    val shortId: String,
    val status: AnnouncementStatus,
    val mosque: PublicMosqueRecord,
    val prayerDate: LocalDate,
    val prayer: Prayer,
    val estimatedTime: LocalTime?,
    val gender: Gender?,
    val expiresAt: Instant,
    val distanceMeters: Double?,
) {
    // The short id opens the page of the announcement (ADR 0005).
    override fun toString(): String = "PublicAnnouncementRow(status=$status, prayerDate=$prayerDate, prayer=$prayer)"
}

/**
 * What the team's report queue and the internal notifications say of an announcement (M2-21 spec, sections 7 and 8): never
 * its name. [toString] never shows the short id, which opens the page (ADR 0005).
 */
data class AnnouncementSummaryRecord(
    val id: UUID,
    val shortId: String,
    val mosqueId: UUID,
    val mosqueName: String,
    val prayerDate: LocalDate,
    val prayer: Prayer,
    val status: AnnouncementStatus,
) {
    override fun toString(): String = "AnnouncementSummaryRecord(id=$id, status=$status, prayerDate=$prayerDate)"
}
