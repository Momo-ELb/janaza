package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementMosqueRecord
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.view.WithdrawalMosque
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AnnouncementField
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.publisher.PublisherOrganization
import be.mazipro.janaza.publisher.PublisherOrganizationType
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The body of a correction (M2-18 spec, sections 2 and 3; C5; ADR 0003, points 4 and 5): absent, null or a value, every
 * error at once and none quoting a value; then the rules on the announcement as it is. Pure functions, fictitious names.
 */
class AnnouncementPatchTest {
    @Test
    fun `M2-18 an empty body changes nothing`() {
        val patch = parse("{}")

        assertEquals(emptyList(), patch.errors)
        listOf(patch.prayerDate, patch.prayer, patch.estimatedTime, patch.mosqueId, patch.burial, patch.ceremonyLanguage)
            .plus(listOf(patch.gender, patch.deceasedName))
            .forEach { assertFalse(it.isPresent) }
        val correction = check(patch)
        assertEquals(emptyList(), correction.errors)
        assertTrue(correction.changes.columns.isEmpty())
        assertEquals("AnnouncementPatch(present=[], deceasedName=<redacted>, errors=0)", patch.toString())
    }

    @Test
    fun `M2-18 reads every field, null erasing estimatedTime and ceremonyLanguage only`() {
        val mosque = UUID.randomUUID()
        val patch =
            parse(
                """
                {"prayerDate": "2026-11-04", "prayer": "ASR", "estimatedTime": null, "mosqueId": "$mosque",
                 "burial": {"kind": "REPATRIATION", "country": "MA", "cemeteryKey": null}, "ceremonyLanguage": null,
                 "gender": "FEMALE", "deceasedName": " Fictif  Autre "}
                """,
            )

        assertEquals(emptyList(), patch.errors)
        assertEquals(PatchField(true, LocalDate.of(2026, 11, 4)), patch.prayerDate)
        assertEquals(PatchField(true, Prayer.ASR), patch.prayer)
        assertEquals(PatchField(true, null), patch.estimatedTime)
        assertEquals(PatchField(true, mosque), patch.mosqueId)
        assertEquals("MA", patch.burial.value?.countryText())
        assertNull(patch.burial.value?.cemeteryKeyText())
        assertEquals(PatchField(true, null), patch.ceremonyLanguage)
        assertEquals(PatchField(true, Gender.FEMALE), patch.gender)
        assertEquals(PatchField(true, "Fictif Autre"), patch.deceasedName)
        assertNull(patch.cemeteryKey())
        assertEquals(
            "AnnouncementPatch(present=[prayerDate, prayer, estimatedTime, mosqueId, burial, ceremonyLanguage, gender, " +
                "deceasedName], deceasedName=<redacted>, errors=0)",
            patch.toString(),
        )
        assertFalse("Autre" in patch.toString())
    }

    @Test
    fun `P2 a field never prints its value`() {
        assertEquals("present", PatchField(true, "Fictif Secret").toString())
        assertEquals("absent", ABSENT.toString())
    }

    @Test
    fun `M2-18 refuses null on every field but estimatedTime and ceremonyLanguage`() {
        val patch =
            parse(
                """
                {"prayerDate": null, "prayer": null, "estimatedTime": null, "mosqueId": null, "burial": null,
                 "ceremonyLanguage": null, "gender": null, "deceasedName": null}
                """,
            )

        val refused = listOf("prayerDate", "prayer", "mosqueId", "burial", "gender", "deceasedName")
        assertEquals(refused.map { ParameterError(it, "must not be null") }, patch.errors)
        assertFalse(patch.prayer.isPresent)
        assertTrue(patch.estimatedTime.isPresent)
    }

    @Test
    fun `M2-18 reports every error of the body at once, unknown properties first, without any value`() {
        val patch =
            parse(
                """
                {"consentName": true, "consentTextVersion": "2026-10-28", "organizationId": "x", "Fictif Secret clé": 1,
                 "prayerDate": 20261104, "prayer": "Fictif Secret", "estimatedTime": "25:00", "mosqueId": "1-1-1-1-1",
                 "burial": "Fictif Secret", "ceremonyLanguage": "Fictif", "gender": "OTHER", "deceasedName": "Fictif Secret 1950"}
                """,
            )

        assertEquals(
            listOf(
                ParameterError("consentName", "unknown property"),
                ParameterError("consentTextVersion", "unknown property"),
                ParameterError("organizationId", "unknown property"),
                ParameterError("body", "unknown property"),
                ParameterError("prayerDate", "must be a date, YYYY-MM-DD"),
                ParameterError("prayer", "must be one of FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA"),
                ParameterError("estimatedTime", "must be HH:MM"),
                ParameterError("mosqueId", "invalid value"),
                ParameterError("burial", "invalid value"),
                ParameterError("ceremonyLanguage", "must be an ISO 639-1 code in lower case"),
                ParameterError("gender", "must be one of MALE, FEMALE"),
                ParameterError("deceasedName", DeceasedNames.FORMAT_MESSAGE),
            ),
            patch.errors,
        )
        assertFalse(patch.errors.toString().contains("Secret"))
        assertEquals(12, check(patch).errors.size)
    }

    @Test
    fun `M2-18 D-S3-2 reads the burial as at the publication, its unknown properties and keys of another type refused`() {
        val patch = parse("""{"burial": {"kind": "CEMETERY", "cemeteryKey": 42, "country": true, "Fictif x y": 1, "extra": 2}}""")

        assertEquals(listOf(ParameterError("burial", "unknown property"), ParameterError("burial.extra", "unknown property")), patch.errors)
        assertEquals(
            listOf(
                ParameterError("burial", "unknown property"),
                ParameterError("burial.extra", "unknown property"),
                ParameterError("burial.country", "must be absent unless kind is REPATRIATION"),
                ParameterError("burial.cemeteryKey", "unknown cemetery"),
            ),
            check(patch).errors,
        )
        assertEquals("cimetiere-fictif-exemple", parse(CEMETERY_BURIAL).cemeteryKey())
    }

    @Test
    fun `D-S3-2 a time, a mosque or a language of another JSON type is refused with the other errors`() {
        val patch = parse("""{"estimatedTime": 1330, "mosqueId": 42, "ceremonyLanguage": true}""")

        assertEquals(
            listOf(
                ParameterError("estimatedTime", "must be HH:MM"),
                ParameterError("mosqueId", "invalid value"),
                ParameterError("ceremonyLanguage", "must be an ISO 639-1 code in lower case"),
            ),
            patch.errors,
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["\"\"", "42", "\"F\"", "\"Fictif\\tExemple\""])
    fun `N5 refuses a name of the wrong format or type, without quoting it`(value: String) {
        val patch = parse("""{"deceasedName": $value}""")

        assertEquals(listOf(ParameterError("deceasedName", DeceasedNames.FORMAT_MESSAGE)), patch.errors)
    }

    @Test
    fun `C5 postpones by 1 and by 10 days from the creation, not 11, never earlier, the same date changing nothing`() {
        listOf("2026-11-03", "2026-11-12").forEach { date ->
            val columns = check(parse("""{"prayerDate": "$date"}""")).changes.columns
            assertEquals(mapOf<AnnouncementField, Any?>(AnnouncementField.PRAYER_DATE to LocalDate.parse(date)), columns, date)
        }
        listOf("2026-11-13", "2026-11-01").forEach { date ->
            val correction = check(parse("""{"prayerDate": "$date"}"""))
            assertEquals(listOf(ParameterError("prayerDate", AnnouncementCorrections.POSTPONEMENT_ERROR)), correction.errors, date)
        }
        assertTrue(check(parse("""{"prayerDate": "2026-11-02"}""")).changes.columns.isEmpty())
    }

    @Test
    fun `C5 postpones only until the end of the prayer day in Brussels`() {
        val lastMinute = Instant.parse("2026-11-02T22:59:00Z")
        val nextDay = Instant.parse("2026-11-02T23:00:00Z")

        assertTrue(AnnouncementCorrections.canPostpone(LocalDate.of(2026, 11, 3), RECORD, Deadlines.today(lastMinute)))
        assertFalse(AnnouncementCorrections.canPostpone(LocalDate.of(2026, 11, 3), RECORD, Deadlines.today(nextDay)))
        assertEquals(
            listOf(ParameterError("prayerDate", AnnouncementCorrections.POSTPONEMENT_ERROR)),
            check(parse("""{"prayerDate": "2026-11-03"}"""), now = nextDay).errors,
        )
    }

    @Test
    fun `C5 JUMUA only on a Friday, whether the prayer or the date changes`() {
        val jumua = check(parse("""{"prayer": "JUMUA"}"""))
        assertEquals(listOf(ParameterError("prayer", "JUMUA is only on Fridays")), jumua.errors)

        val friday = RECORD.copy(prayer = Prayer.JUMUA, prayerDate = LocalDate.of(2026, 11, 6))
        assertEquals(emptyList(), check(parse("""{"prayer": "JUMUA"}"""), friday).errors)
        assertEquals(
            listOf(ParameterError("prayer", "JUMUA is only on Fridays")),
            check(parse("""{"prayerDate": "2026-11-07"}"""), friday).errors,
        )
        assertEquals("ASR", check(parse("""{"prayer": "ASR"}"""), friday).changes.columns[AnnouncementField.PRAYER])
    }

    @Test
    fun `M2-18 null erases the time and the language, a value replaces them, only when they change`() {
        val erased = check(parse("""{"estimatedTime": null, "ceremonyLanguage": null}"""))
        assertEquals(
            mapOf<AnnouncementField, Any?>(AnnouncementField.ESTIMATED_TIME to null, AnnouncementField.CEREMONY_LANGUAGE to null),
            erased.changes.columns,
        )
        val bare = RECORD.copy(estimatedTime = null, ceremonyLanguage = null)
        assertTrue(check(parse("""{"estimatedTime": null, "ceremonyLanguage": null}"""), bare).changes.columns.isEmpty())
        assertTrue(check(parse("""{"estimatedTime": "13:30", "ceremonyLanguage": "ar"}""")).changes.columns.isEmpty())
        assertEquals(
            mapOf<AnnouncementField, Any?>(
                AnnouncementField.ESTIMATED_TIME to LocalTime.of(14, 0),
                AnnouncementField.GENDER to "FEMALE",
            ),
            check(parse("""{"estimatedTime": "14:00", "gender": "FEMALE"}""")).changes.columns,
        )
    }

    @Test
    fun `M2-18 another mosque must be an active mosque of the directory, the same one changing nothing`() {
        val other = MosqueReference(UUID.randomUUID(), "Fictif Autre mosquée", "Rue Fictive 2", Location(50.8, 4.3))

        assertTrue(check(parse("""{"mosqueId": "${RECORD.mosque.id}"}""")).changes.columns.isEmpty())
        val moved = check(parse("""{"mosqueId": "${other.id}"}"""), references = PatchReferences(other, null))
        assertEquals(mapOf<AnnouncementField, Any?>(AnnouncementField.MOSQUE_ID to other.id), moved.changes.columns)
        assertEquals(listOf(ParameterError("mosqueId", "unknown mosque")), check(parse("""{"mosqueId": "${other.id}"}""")).errors)
    }

    @Test
    fun `M2-18 the burial is checked as at the publication, and each of its columns written when it changes`() {
        assertEquals(listOf(ParameterError("burial.kind", "is required")), check(parse("""{"burial": {}}""")).errors)
        assertEquals(listOf(ParameterError("burial.cemeteryKey", "unknown cemetery")), check(parse(CEMETERY_BURIAL)).errors)

        val cemetery = check(parse(CEMETERY_BURIAL), references = PatchReferences(null, CEMETERY))
        assertEquals(
            mapOf<AnnouncementField, Any?>(
                AnnouncementField.BURIAL_KIND to "CEMETERY",
                AnnouncementField.BURIAL_CEMETERY_KEY to CEMETERY.key,
            ),
            cemetery.changes.columns,
        )
        val buried = RECORD.copy(burialKind = BurialKind.CEMETERY, cemetery = CEMETERY)
        assertEquals(
            mapOf<AnnouncementField, Any?>(
                AnnouncementField.BURIAL_KIND to "REPATRIATION",
                AnnouncementField.BURIAL_CEMETERY_KEY to null,
                AnnouncementField.REPATRIATION_COUNTRY to "TR",
            ),
            check(parse("""{"burial": {"kind": "REPATRIATION", "country": "TR"}}"""), buried).changes.columns,
        )
        assertTrue(check(parse(CEMETERY_BURIAL), buried, references = PatchReferences(null, CEMETERY)).changes.columns.isEmpty())
    }

    @Test
    fun `ADR 0003 R18 corrects the spelling of a name still shown, never adds one, and re-opens the review`() {
        val named = NAMED

        val spelled = check(parse("""{"deceasedName": "Fictif Exemplé"}"""), named)
        assertEquals(
            mapOf<AnnouncementField, Any?>(AnnouncementField.DECEASED_DISPLAY to "Fictif Exemplé", AnnouncementField.REVIEWED_AT to null),
            spelled.changes.columns,
        )
        assertEquals(
            mapOf<AnnouncementField, Any?>(AnnouncementField.DECEASED_DISPLAY to "Fictif Exemplé"),
            check(parse("""{"deceasedName": "Fictif Exemplé"}"""), named.copy(reviewedAt = null)).changes.columns,
        )
        assertTrue(check(parse("""{"deceasedName": "Fictif  Exemple"}"""), named).changes.columns.isEmpty())
        assertEquals(
            listOf(ParameterError("deceasedName", AnnouncementCorrections.NAME_ADDED_ERROR)),
            check(parse("""{"deceasedName": "Fictif Exemple"}""")).errors,
        )
        assertEquals(
            listOf(ParameterError("deceasedName", AnnouncementCorrections.NAME_ENDED_ERROR)),
            check(parse("""{"deceasedName": "Fictif Exemplé"}"""), named, now = named.nameExpiresAt).errors,
        )
    }

    @Test
    fun `M2-18 tells the audit and the events what a correction changed, and never prints a value`() {
        val named = NAMED

        val all = check(parse("""{"prayerDate": "2026-11-03", "prayer": "ASR", "deceasedName": "Fictif Exemplé"}"""), named).changes
        assertTrue(all.postponed && all.correctsDetails && all.spellsName)
        assertEquals(
            setOf(AnnouncementField.PRAYER, AnnouncementField.DECEASED_DISPLAY, AnnouncementField.REVIEWED_AT),
            all.corrected,
        )
        assertEquals("AnnouncementChanges(columns=[prayer_date, prayer, deceased_display, reviewed_at])", all.toString())
        assertFalse("Fictif" in all.toString())

        val spelling = check(parse("""{"deceasedName": "Fictif Exemplé"}"""), named).changes
        assertFalse(spelling.postponed || spelling.correctsDetails)
        assertTrue(spelling.spellsName)
        val postponement = check(parse("""{"prayerDate": "2026-11-04"}""")).changes
        assertTrue(postponement.postponed)
        assertEquals(emptySet(), postponement.corrected)
        assertFalse(postponement.correctsDetails || postponement.spellsName)
    }

    @Test
    fun `M2-18 orders the errors of the rules with those of the body, by field`() {
        val errors = check(parse("""{"deceasedName": "Fictif Exemple", "gender": "X", "prayerDate": "2026-11-20"}""")).errors

        assertEquals(listOf("prayerDate", "gender", "deceasedName"), errors.map { it.parameter })
    }

    @Test
    fun `C6 ADR 0005 previews the withdrawal page without name, gender nor id`() {
        val preview = AnnouncementViews.withdrawalPreview(RECORD.copy(deceasedDisplay = "Fictif Exemple", consentName = true))

        assertEquals(WithdrawalMosque("Fictif Mosquée", "Rue Fictive 1, 1000 Bruxelles"), preview.mosque)
        assertEquals(RECORD.prayerDate, preview.prayerDate)
        assertEquals(Prayer.DHUHR, preview.prayer)
        assertEquals("13:30", preview.estimatedTime)
        assertFalse("Fictif Exemple" in preview.toString())
    }

    private fun parse(json: String): AnnouncementPatch = AnnouncementPatch.parse(MAPPER.readTree(json) as ObjectNode)

    private fun check(
        patch: AnnouncementPatch,
        record: AnnouncementRecord = RECORD,
        now: Instant = NOW,
        references: PatchReferences = PatchReferences(null, null),
    ): Correction = AnnouncementCorrections.check(patch, record, now, references)

    private companion object {
        val MAPPER: JsonMapper = JsonMapper.builder().build()

        /** Monday 2026-11-02, 09:00 in Brussels: the day of the creation and of the prayer. */
        val NOW: Instant = Instant.parse("2026-11-02T08:00:00Z")

        const val CEMETERY_BURIAL = """{"burial": {"kind": "CEMETERY", "cemeteryKey": "cimetiere-fictif-exemple"}}"""
        val CEMETERY = CemeteryReference("cimetiere-fictif-exemple", "Fictif Cimetière")

        val RECORD: AnnouncementRecord =
            AnnouncementRecord(
                id = UUID.randomUUID(),
                shortId = "AbCdEfGhIj",
                status = AnnouncementStatus.PUBLISHED,
                organization = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.MOSQUE, "Fictif Mosquée"),
                publisherId = UUID.randomUUID(),
                mosque =
                    AnnouncementMosqueRecord(
                        UUID.randomUUID(),
                        "Fictif Mosquée",
                        "Rue Fictive 1, 1000 Bruxelles",
                        Location(50.85, 4.35),
                    ),
                prayerDate = LocalDate.of(2026, 11, 2),
                prayer = Prayer.DHUHR,
                estimatedTime = LocalTime.of(13, 30),
                gender = Gender.MALE,
                burialKind = BurialKind.UNKNOWN,
                cemetery = null,
                repatriationCountry = null,
                ceremonyLanguage = "ar",
                consentName = false,
                consentTextVersion = null,
                deceasedDisplay = null,
                createdAt = NOW,
                publishedAt = NOW,
                correctedAt = null,
                reviewedAt = null,
                withdrawnAt = null,
                withdrawnBy = null,
                nameExpiresAt = Instant.parse("2026-11-03T23:00:00Z"),
                expiresAt = Instant.parse("2026-11-08T23:00:00Z"),
                purgedAt = null,
            )

        /** The same announcement, named, reviewed by the team. */
        val NAMED: AnnouncementRecord =
            RECORD.copy(consentName = true, deceasedDisplay = "Fictif Exemple", reviewedAt = Instant.parse("2026-11-02T07:00:00Z"))
    }
}
