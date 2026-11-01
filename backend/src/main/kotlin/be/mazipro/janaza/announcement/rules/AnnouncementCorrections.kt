package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AnnouncementField
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

/** The directory rows a correction names, looked up by the caller: the mosque and the cemetery, null when there is none. */
data class PatchReferences(
    val mosque: MosqueReference?,
    val cemetery: CemeteryReference?,
)

/**
 * The columns a correction writes, each with its new value, ready for the database: an enumeration by its name, null to
 * erase (M2-18 spec, section 3). Only the columns whose value changes. [toString] names the columns, never a value.
 */
class AnnouncementChanges(
    val columns: Map<AnnouncementField, Any?>,
) {
    /** The prayer is postponed: the audit ANNOUNCEMENT_POSTPONED and the event POSTPONEMENT. */
    val postponed: Boolean get() = AnnouncementField.PRAYER_DATE in columns

    /** The columns of the audit ANNOUNCEMENT_CORRECTED: every other column written, deceased_display included. */
    val corrected: Set<AnnouncementField> get() = columns.keys - AnnouncementField.PRAYER_DATE

    /** The time, the prayer, the places, the language or the gender changed: the event CORRECTION. */
    val correctsDetails: Boolean get() = (corrected - NAME_COLUMNS).isNotEmpty()

    /** The spelling of the name changed: the event NAME_SPELLING, never pushed (the notification has no name). */
    val spellsName: Boolean get() = AnnouncementField.DECEASED_DISPLAY in columns

    override fun toString(): String = "AnnouncementChanges(columns=${columns.keys.map { it.column }})"
}

/** The outcome of [AnnouncementCorrections.check]: the [changes] to write, or every error at once. */
class Correction(
    val changes: AnnouncementChanges,
    val errors: List<ParameterError>,
)

/** A correction of the name re-opens the review of the team (ADR 0003, point 4): both columns go together. */
private val NAME_COLUMNS = setOf(AnnouncementField.DECEASED_DISPLAY, AnnouncementField.REVIEWED_AT)

/**
 * The rules of a correction on the announcement as it is, locked (M2-18 spec, section 3; C5; ADR 0003, points 4 and 5):
 * a later prayer only, before the end of the prayer day in Brussels and within 10 days of the creation; JUMUA on a Friday;
 * an active mosque; a burial as at the publication; the spelling of a name that is still shown, never a name added. Pure
 * functions: [now] comes from the injected clock. The errors never quote a value received.
 */
object AnnouncementCorrections {
    const val POSTPONEMENT_ERROR = "can only be postponed, before the end of the prayer day and within 10 days of the creation"
    const val NAME_ADDED_ERROR = "a name cannot be added after publication"
    const val NAME_ENDED_ERROR = "no name to correct any more"

    /** [patch] checked on [record] at [now], with the [references] the caller found. */
    fun check(
        patch: AnnouncementPatch,
        record: AnnouncementRecord,
        now: Instant,
        references: PatchReferences,
    ): Correction {
        val errors = patch.errors.toMutableList()
        val changes = linkedMapOf<AnnouncementField, Any?>()
        val date = postponement(patch.prayerDate.value, record, Deadlines.today(now), errors)
        if (date != record.prayerDate) changes[AnnouncementField.PRAYER_DATE] = date
        changes.change(AnnouncementField.PRAYER, patch.prayer, record.prayer)
        if ((patch.prayer.value ?: record.prayer) == Prayer.JUMUA && date.dayOfWeek != DayOfWeek.FRIDAY) {
            errors += ParameterError("prayer", "JUMUA is only on Fridays")
        }
        changes.change(AnnouncementField.ESTIMATED_TIME, patch.estimatedTime, record.estimatedTime)
        mosque(patch, record, references.mosque, changes, errors)
        burial(patch, record, references.cemetery, changes, errors)
        changes.change(AnnouncementField.CEREMONY_LANGUAGE, patch.ceremonyLanguage, record.ceremonyLanguage)
        changes.change(AnnouncementField.GENDER, patch.gender, record.gender)
        name(patch.deceasedName.value, record, now, changes, errors)
        val ordered = errors.sortedBy { AnnouncementPatch.FIELDS.indexOf(it.parameter.substringBefore('.')) }
        return Correction(AnnouncementChanges(changes.mapValues { (_, value) -> if (value is Enum<*>) value.name else value }), ordered)
    }

    /** True when [date] postpones the prayer of [record] at [today] (Brussels): later, its day not over, within the bound. */
    fun canPostpone(
        date: LocalDate,
        record: AnnouncementRecord,
        today: LocalDate,
    ): Boolean =
        date.isAfter(record.prayerDate) &&
            !today.isAfter(record.prayerDate) &&
            !date.isAfter(Deadlines.today(record.createdAt).plusDays(Deadlines.MAX_DAYS_AHEAD))

    /** The date of the prayer after the correction: [requested] when it postpones the prayer, else the current one. */
    private fun postponement(
        requested: LocalDate?,
        record: AnnouncementRecord,
        today: LocalDate,
        errors: MutableList<ParameterError>,
    ): LocalDate =
        when {
            requested == null || requested == record.prayerDate -> record.prayerDate
            canPostpone(requested, record, today) -> requested
            else -> record.prayerDate.also { errors += ParameterError("prayerDate", POSTPONEMENT_ERROR) }
        }

    /** Writes [column] when [field] is present with another value than [current]: null erases it. */
    private fun <T> MutableMap<AnnouncementField, Any?>.change(
        column: AnnouncementField,
        field: PatchField<T>,
        current: T?,
    ) {
        if (field.isPresent && field.value != current) this[column] = field.value
    }

    /** Another mosque must be an active mosque of the directory. */
    private fun mosque(
        patch: AnnouncementPatch,
        record: AnnouncementRecord,
        found: MosqueReference?,
        changes: MutableMap<AnnouncementField, Any?>,
        errors: MutableList<ParameterError>,
    ) {
        val id = patch.mosqueId.value
        if (id == null || id == record.mosque.id) return
        if (found?.id == id) changes[AnnouncementField.MOSQUE_ID] = id else errors += ParameterError("mosqueId", "unknown mosque")
    }

    /** The burial is checked as at the publication, then each of its columns is written if it changes. */
    private fun burial(
        patch: AnnouncementPatch,
        record: AnnouncementRecord,
        cemetery: CemeteryReference?,
        changes: MutableMap<AnnouncementField, Any?>,
        errors: MutableList<ParameterError>,
    ) {
        val request = patch.burial.value ?: return
        val before = errors.size
        val burial = AnnouncementValidation.burial(request, cemetery, errors)
        if (burial == null || errors.size > before) return
        changes.change(AnnouncementField.BURIAL_KIND, PatchField(true, burial.kind), record.burialKind)
        changes.change(AnnouncementField.BURIAL_CEMETERY_KEY, PatchField(true, burial.cemetery?.key), record.cemetery?.key)
        changes.change(AnnouncementField.REPATRIATION_COUNTRY, PatchField(true, burial.country), record.repatriationCountry)
    }

    /**
     * The spelling of a name still shown (deceased_display set and [now] before name_expires_at), normalized like at the
     * publication: never a name added (R18), nor one corrected after its end. A new spelling re-opens the review.
     */
    private fun name(
        name: String?,
        record: AnnouncementRecord,
        now: Instant,
        changes: MutableMap<AnnouncementField, Any?>,
        errors: MutableList<ParameterError>,
    ) {
        if (name == null) return
        val error =
            when {
                record.deceasedDisplay == null -> NAME_ADDED_ERROR
                !now.isBefore(record.nameExpiresAt) -> NAME_ENDED_ERROR
                else -> null
            }
        if (error != null) {
            errors += ParameterError("deceasedName", error)
        } else if (name != record.deceasedDisplay) {
            changes[AnnouncementField.DECEASED_DISPLAY] = name
            if (record.reviewedAt != null) changes[AnnouncementField.REVIEWED_AT] = null
        }
    }
}
