package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementRequest
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.content.Location
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * The checks of an announcement (C1, C2, E1, N5; M2-17 spec, section 5.1): every error at once, in the order of the body,
 * none quoting a value. Today is Monday 2026-11-02 in Brussels. Fictitious names only.
 */
class AnnouncementValidationTest {
    @Test
    fun `C2 accepts an anonymous announcement by default, with the references found`() {
        val draft = valid(BODY)

        assertEquals(ORGANIZATION, draft.organizationId)
        assertEquals(PUBLISHER, draft.publisherId)
        assertEquals(MOSQUE, draft.mosque)
        assertEquals(TODAY, draft.prayerDate)
        assertEquals(Prayer.DHUHR, draft.prayer)
        assertNull(draft.estimatedTime)
        assertEquals(Gender.FEMALE, draft.gender)
        assertEquals(BurialKind.UNKNOWN, draft.burial.kind)
        assertNull(draft.ceremonyLanguage)
        assertFalse(draft.consentName)
        assertNull(draft.consentTextVersion)
        assertNull(draft.deceasedName)
    }

    @Test
    fun `C1 accepts a consented name, normalized, with every optional field`() {
        val draft =
            valid(
                BODY +
                    mapOf(
                        "prayer" to "JUMUA",
                        "prayerDate" to "2026-11-06",
                        "estimatedTime" to "13:30",
                        "burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to CEMETERY.key),
                        "ceremonyLanguage" to "ar",
                        "consentName" to true,
                        "consentTextVersion" to ConsentText.CURRENT_VERSION,
                        "deceasedName" to "  Fictif   Exemple ",
                    ),
            )

        assertEquals(Prayer.JUMUA, draft.prayer)
        assertEquals(LocalTime.of(13, 30), draft.estimatedTime)
        assertEquals(CEMETERY, draft.burial.cemetery)
        assertEquals("ar", draft.ceremonyLanguage)
        assertEquals(true, draft.consentName)
        assertEquals("2026-10-28", draft.consentTextVersion)
        assertEquals("Fictif Exemple", draft.deceasedName)
        assertFalse("Fictif" in draft.toString(), draft.toString())
    }

    @Test
    fun `accepts a repatriation with its country, and a prayer 10 days ahead`() {
        val draft = valid(BODY + mapOf("prayerDate" to "2026-11-12", "burial" to mapOf("kind" to "REPATRIATION", "country" to "MA")))

        assertEquals(BurialKind.REPATRIATION, draft.burial.kind)
        assertEquals("MA", draft.burial.country)
        assertNull(draft.burial.cemetery)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusals")
    fun `refuses each invalid field with its error alone`(
        case: String,
        body: Map<String, Any?>,
        expected: List<ParameterError>,
    ) {
        assertEquals(expected, errors(body), case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unknownReferences")
    fun `refuses an organization the account does not publish for, an unknown mosque and an unknown cemetery`(
        case: String,
        references: References,
        expected: ParameterError,
    ) {
        val body = BODY + ("burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to CEMETERY.key))

        assertEquals(listOf(expected), errors(body, references = references), case)
    }

    @Test
    fun `M2-14 reports every independent error at once, in the order of the body, quoting no value`() {
        val marker = "Fictif Secret"
        val body =
            mapOf(
                "$marker key" to 1,
                "mosqueId" to MOSQUE.id.toString(),
                "prayerDate" to "2026-11-01",
                "prayer" to marker,
                "estimatedTime" to marker,
                "gender" to 1,
                "burial" to mapOf("kind" to "REPATRIATION", "country" to "XX", "cemeteryKey" to "x", "note" to marker),
                "ceremonyLanguage" to marker,
                "consentTextVersion" to marker,
                "deceasedName" to "Fictif Secret 1950",
            )

        val errors = errors(body)

        assertEquals(
            listOf(
                ParameterError("body", "unknown property"),
                ParameterError("burial.note", "unknown property"),
                ParameterError("organizationId", "is required"),
                ParameterError("prayerDate", "must be within the next 10 days"),
                ParameterError("prayer", "must be one of FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA"),
                ParameterError("estimatedTime", "must be HH:MM"),
                ParameterError("gender", "must be one of MALE, FEMALE"),
                ParameterError("burial.cemeteryKey", "must be absent unless kind is CEMETERY"),
                ParameterError("burial.country", "must be an ISO 3166-1 alpha-2 code"),
                ParameterError("ceremonyLanguage", "must be an ISO 639-1 code in lower case"),
                ParameterError("consentTextVersion", "must be absent without consentName"),
                ParameterError("deceasedName", "requires consentName"),
                ParameterError("deceasedName", DeceasedNames.FORMAT_MESSAGE),
            ),
            errors,
        )
        errors.forEach { assertFalse("Secret" in it.parameter || "Secret" in it.message, "$it") }
    }

    @Test
    fun `E1 the test mode accepts a fictitious name and refuses any other, whatever the environment (it reads none)`() {
        val named = BODY + mapOf("consentName" to true, "consentTextVersion" to ConsentText.CURRENT_VERSION)

        assertEquals("Fictif", valid(named + ("deceasedName" to "Fictif"), FormMode.TEST).deceasedName)
        assertEquals("Fictif Exemple", valid(named + ("deceasedName" to "Fictif Exemple"), FormMode.TEST).deceasedName)
        val notFictitious = listOf("Exemple", DeceasedNames.FICTITIOUS_MARKER).joinToString(" ")
        assertEquals(
            listOf(ParameterError("deceasedName", "must start with \"Fictif\" in test mode")),
            errors(named + ("deceasedName" to notFictitious), FormMode.TEST),
        )
        // A real publication leaves the guard of the names to the database outside production (M2-16).
        assertEquals(notFictitious, valid(named + ("deceasedName" to notFictitious)).deceasedName)
        assertEquals(null, valid(BODY, FormMode.TEST).deceasedName)
    }

    @Test
    fun `looks up a cemetery only for a well-formed key of a CEMETERY burial`() {
        assertEquals(
            CEMETERY.key,
            AnnouncementValidation.cemeteryKey(
                request(BODY + ("burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to CEMETERY.key))),
            ),
        )
        listOf(
            null,
            mapOf("kind" to "CEMETERY"),
            mapOf("kind" to "REPATRIATION", "cemeteryKey" to CEMETERY.key),
            mapOf("kind" to 1, "cemeteryKey" to CEMETERY.key),
            mapOf("kind" to "CEMETERY", "cemeteryKey" to "Cimetiere_Fictif"),
            mapOf("kind" to "CEMETERY", "cemeteryKey" to "a".repeat(AnnouncementValidation.CEMETERY_KEY_MAX_LENGTH + 1)),
        ).forEach { burial -> assertNull(AnnouncementValidation.cemeteryKey(request(BODY + ("burial" to burial))), "$burial") }
    }

    companion object {
        private val mapper = JsonMapper.builder().findAndAddModules().build()
        private val TODAY: LocalDate = LocalDate.of(2026, 11, 2)
        private val ORGANIZATION = UUID.fromString("0192f0c4-0000-7000-8000-0000000000b1")
        private val PUBLISHER = UUID.fromString("0192f0c4-0000-7000-8000-0000000000d1")
        private val MOSQUE =
            MosqueReference(
                UUID.fromString("0192f0c4-0000-7000-8000-0000000000b2"),
                "Fictif Mosquée",
                "Rue Fictive 1, 1000 Bruxelles",
                Location(50.85, 4.35),
            )
        private val CEMETERY = CemeteryReference("cimetiere-fictif-exemple", "Fictif Cimetière")
        private val REFERENCES = References(PublisherReference(PUBLISHER, ORGANIZATION), MOSQUE, CEMETERY)

        /** A valid anonymous body: Dhuhr today, a sister of the community, burial not known yet. */
        private val BODY: Map<String, Any?> =
            mapOf(
                "organizationId" to ORGANIZATION.toString(),
                "mosqueId" to MOSQUE.id.toString(),
                "prayerDate" to "2026-11-02",
                "prayer" to "DHUHR",
                "gender" to "FEMALE",
                "burial" to mapOf("kind" to "UNKNOWN"),
            )

        private fun request(body: Map<String, Any?>): AnnouncementRequest =
            mapper.readValue(mapper.writeValueAsString(body), AnnouncementRequest::class.java)

        private fun validation(
            body: Map<String, Any?>,
            mode: FormMode = FormMode.PUBLICATION,
            references: References = REFERENCES,
        ): Validation = AnnouncementValidation.validate(request(body), TODAY, mode, references)

        private fun valid(
            body: Map<String, Any?>,
            mode: FormMode = FormMode.PUBLICATION,
        ) = assertIs<Validation.Valid>(validation(body, mode)).draft

        private fun errors(
            body: Map<String, Any?>,
            mode: FormMode = FormMode.PUBLICATION,
            references: References = REFERENCES,
        ) = assertIs<Validation.Invalid>(validation(body, mode, references)).errors

        private fun error(
            parameter: String,
            message: String,
        ) = listOf(ParameterError(parameter, message))

        private val CONSENT = mapOf("consentName" to true, "consentTextVersion" to ConsentText.CURRENT_VERSION)

        @JvmStatic
        @Suppress("LongMethod") // One line per error of the M2-17 spec, section 5.1.
        fun refusals(): List<Arguments> =
            listOf(
                arguments("organizationId missing", BODY - "organizationId", error("organizationId", "is required")),
                arguments("mosqueId missing", BODY - "mosqueId", error("mosqueId", "is required")),
                arguments("prayerDate missing", BODY - "prayerDate", error("prayerDate", "is required")),
                arguments("prayerDate null", BODY + ("prayerDate" to null), error("prayerDate", "is required")),
                arguments("prayer missing", BODY - "prayer", error("prayer", "is required")),
                arguments("prayer null", BODY + ("prayer" to null), error("prayer", "is required")),
                arguments("gender missing", BODY - "gender", error("gender", "is required")),
                arguments("burial missing", BODY - "burial", error("burial", "is required")),
                arguments(
                    "C5 prayerDate yesterday",
                    BODY + ("prayerDate" to "2026-11-01"),
                    error("prayerDate", "must be within the next 10 days"),
                ),
                arguments(
                    "C5 prayerDate in 11 days",
                    BODY + ("prayerDate" to "2026-11-13"),
                    error("prayerDate", "must be within the next 10 days"),
                ),
                arguments("prayerDate not ISO", BODY + ("prayerDate" to "2/11/2026"), error("prayerDate", "must be a date, YYYY-MM-DD")),
                arguments(
                    "prayerDate with a sign",
                    BODY + ("prayerDate" to "+2026-11-02"),
                    error("prayerDate", "must be a date, YYYY-MM-DD"),
                ),
                arguments(
                    "prayerDate that does not exist",
                    BODY + ("prayerDate" to "2026-02-30"),
                    error("prayerDate", "must be a date, YYYY-MM-DD"),
                ),
                arguments(
                    "prayer in lower case",
                    BODY + ("prayer" to "dhuhr"),
                    error("prayer", "must be one of FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA"),
                ),
                arguments(
                    "prayer of another JSON type",
                    BODY + ("prayer" to 2),
                    error("prayer", "must be one of FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA"),
                ),
                arguments("JUMUA on a Monday", BODY + ("prayer" to "JUMUA"), error("prayer", "JUMUA is only on Fridays")),
                arguments(
                    "JUMUA without a date",
                    BODY + ("prayer" to "JUMUA") - "prayerDate",
                    error("prayerDate", "is required"),
                ),
                arguments("estimatedTime 24:00", BODY + ("estimatedTime" to "24:00"), error("estimatedTime", "must be HH:MM")),
                arguments("estimatedTime 9:30", BODY + ("estimatedTime" to "9:30"), error("estimatedTime", "must be HH:MM")),
                arguments("estimatedTime with seconds", BODY + ("estimatedTime" to "13:30:00"), error("estimatedTime", "must be HH:MM")),
                arguments("gender unknown", BODY + ("gender" to "OTHER"), error("gender", "must be one of MALE, FEMALE")),
                arguments("burial kind missing", BODY + ("burial" to emptyMap<String, Any>()), error("burial.kind", "is required")),
                arguments(
                    "burial kind unknown",
                    BODY + ("burial" to mapOf("kind" to "SEA")),
                    error("burial.kind", "must be one of UNKNOWN, CEMETERY, REPATRIATION"),
                ),
                arguments(
                    "CEMETERY without a key",
                    BODY + ("burial" to mapOf("kind" to "CEMETERY")),
                    error("burial.cemeteryKey", "is required"),
                ),
                arguments(
                    "CEMETERY with an unknown key",
                    BODY + ("burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to "cimetiere-fictif-inconnu")),
                    error("burial.cemeteryKey", "unknown cemetery"),
                ),
                arguments(
                    "CEMETERY with a country",
                    BODY + ("burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to CEMETERY.key, "country" to "MA")),
                    error("burial.country", "must be absent unless kind is REPATRIATION"),
                ),
                arguments(
                    "REPATRIATION without a country",
                    BODY + ("burial" to mapOf("kind" to "REPATRIATION")),
                    error("burial.country", "is required"),
                ),
                arguments(
                    "REPATRIATION to a country in lower case",
                    BODY + ("burial" to mapOf("kind" to "REPATRIATION", "country" to "ma")),
                    error("burial.country", "must be an ISO 3166-1 alpha-2 code"),
                ),
                arguments(
                    "REPATRIATION with a cemetery",
                    BODY + ("burial" to mapOf("kind" to "REPATRIATION", "country" to "MA", "cemeteryKey" to CEMETERY.key)),
                    error("burial.cemeteryKey", "must be absent unless kind is CEMETERY"),
                ),
                arguments(
                    "UNKNOWN with a country",
                    BODY + ("burial" to mapOf("kind" to "UNKNOWN", "country" to "MA")),
                    error("burial.country", "must be absent unless kind is REPATRIATION"),
                ),
                arguments(
                    "an unknown property of the burial",
                    BODY + ("burial" to mapOf("kind" to "UNKNOWN", "cemetery" to "x")),
                    error("burial.cemetery", "unknown property"),
                ),
                arguments(
                    "a property of the burial whose name may hold a value",
                    BODY + ("burial" to mapOf("kind" to "UNKNOWN", "Fictif Exemple" to "x")),
                    error("burial", "unknown property"),
                ),
                arguments("an unknown property", BODY + ("deceased" to "x"), error("deceased", "unknown property")),
                arguments(
                    "ceremonyLanguage in capitals",
                    BODY + ("ceremonyLanguage" to "AR"),
                    error("ceremonyLanguage", "must be an ISO 639-1 code in lower case"),
                ),
                arguments(
                    "ceremonyLanguage of 3 letters",
                    BODY + ("ceremonyLanguage" to "ara"),
                    error("ceremonyLanguage", "must be an ISO 639-1 code in lower case"),
                ),
                arguments(
                    "R18 consent without its version",
                    BODY + mapOf("consentName" to true, "deceasedName" to "Fictif Exemple"),
                    error("consentTextVersion", "is required with consentName"),
                ),
                arguments(
                    "R18 consent with another version",
                    BODY + CONSENT + mapOf("consentTextVersion" to "2026-01-01", "deceasedName" to "Fictif Exemple"),
                    error("consentTextVersion", "unknown version"),
                ),
                arguments(
                    "R18 a version without consent",
                    BODY + ("consentTextVersion" to ConsentText.CURRENT_VERSION),
                    error("consentTextVersion", "must be absent without consentName"),
                ),
                arguments("C2 consent without a name", BODY + CONSENT, error("deceasedName", "is required with consentName")),
                arguments(
                    "C2 a name without consent",
                    BODY + ("deceasedName" to "Fictif Exemple"),
                    error("deceasedName", "requires consentName"),
                ),
                arguments(
                    "C2 a name with consentName false",
                    BODY + mapOf("consentName" to false, "deceasedName" to "Fictif Exemple"),
                    error("deceasedName", "requires consentName"),
                ),
                arguments(
                    "N5 a year in the name",
                    BODY + CONSENT + ("deceasedName" to "Fictif Exemple 1950"),
                    error("deceasedName", DeceasedNames.FORMAT_MESSAGE),
                ),
                arguments(
                    "N5 a blank name",
                    BODY + CONSENT + ("deceasedName" to "   "),
                    error("deceasedName", DeceasedNames.FORMAT_MESSAGE),
                ),
                arguments(
                    "N5 a cause of death after a comma",
                    BODY + CONSENT + ("deceasedName" to "Fictif Exemple, cancer"),
                    error("deceasedName", DeceasedNames.FORMAT_MESSAGE),
                ),
            )

        @JvmStatic
        fun unknownReferences(): List<Arguments> =
            listOf(
                arguments(
                    "no publisher row of the account",
                    REFERENCES.copy(publisher = null),
                    ParameterError("organizationId", "not a publisher of this organization"),
                ),
                arguments(
                    "a publisher row of another organization",
                    REFERENCES.copy(publisher = PublisherReference(PUBLISHER, UUID.randomUUID())),
                    ParameterError("organizationId", "not a publisher of this organization"),
                ),
                arguments("no mosque", REFERENCES.copy(mosque = null), ParameterError("mosqueId", "unknown mosque")),
                arguments(
                    "another mosque",
                    REFERENCES.copy(mosque = MOSQUE.copy(id = UUID.randomUUID())),
                    ParameterError("mosqueId", "unknown mosque"),
                ),
                arguments("no cemetery", REFERENCES.copy(cemetery = null), ParameterError("burial.cemeteryKey", "unknown cemetery")),
                arguments(
                    "another cemetery",
                    REFERENCES.copy(cemetery = CemeteryReference("cimetiere-fictif-autre", "Fictif Autre")),
                    ParameterError("burial.cemeteryKey", "unknown cemetery"),
                ),
            )
    }
}
