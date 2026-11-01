package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementRequest
import be.mazipro.janaza.announcement.Burial
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.BurialRequest
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.booleanOrNull
import be.mazipro.janaza.api.isSent
import be.mazipro.janaza.api.textOrNull
import be.mazipro.janaza.api.uuidError
import be.mazipro.janaza.api.uuidOrNull
import tools.jackson.databind.JsonNode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID

/** What a request is checked for (M2-17 spec, section 6): a real publication, or the test mode, which writes nothing. */
enum class FormMode { PUBLICATION, TEST }

/** An active publisher row of the account (M2-15 spec, section 4.2): its id, and the organization it publishes for. */
data class PublisherReference(
    val id: UUID,
    val organizationId: UUID,
)

/**
 * The references of a request, looked up in the database by the service: the active publisher row of the account for
 * the organization, the mosque and the cemetery the request names; null when there is none.
 */
data class References(
    val publisher: PublisherReference?,
    val mosque: MosqueReference?,
    val cemetery: CemeteryReference?,
)

/** The outcome of [AnnouncementValidation.validate]: every error at once, or the announcement ready to go. */
sealed interface Validation {
    data class Invalid(
        val errors: List<ParameterError>,
    ) : Validation

    data class Valid(
        val draft: AnnouncementDraft,
    ) : Validation
}

/**
 * The checks of an announcement (M2-17 spec, section 5.1; C1, C2, E1, N5), the same for the publication and the test mode
 * but for the name of the test mode, which must be fictitious. Every format and reference error is reported together, in
 * the order of the body, and none quotes a value received, the name included (ADR 0003, point 1).
 */
@Suppress("TooManyFunctions") // One function per field of the body, or per group of fields checked together.
object AnnouncementValidation {
    const val CEMETERY_KEY_MAX_LENGTH = 60

    private val CEMETERY_KEY = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    private val DATE = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
    private val TIME = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    private val COUNTRIES: Set<String> = Locale.getISOCountries().toSet()
    private val LANGUAGES: Set<String> = Locale.getISOLanguages().toSet()

    /** The cemetery the request names, worth looking up: a well-formed key of a CEMETERY burial; else null. */
    fun cemeteryKey(request: AnnouncementRequest): String? = cemeteryKey(request.burialRequest())

    /** The cemetery [burial] names, worth looking up: a well-formed key of a CEMETERY burial; else null (M2-17, M2-18). */
    fun cemeteryKey(burial: BurialRequest?): String? {
        val key = burial?.cemeteryKeyText()
        val wellFormed = key != null && key.length <= CEMETERY_KEY_MAX_LENGTH && CEMETERY_KEY.matches(key)
        return key.takeIf { wellFormed && burialKind(burial) == BurialKind.CEMETERY }
    }

    /** [request] checked in [mode] against [today] (Brussels) and the [references] the service found. */
    fun validate(
        request: AnnouncementRequest,
        today: LocalDate,
        mode: FormMode,
        references: References,
    ): Validation {
        val errors = request.propertyErrors().toMutableList()
        val organizationId = request.organizationId.uuidOrNull()
        val publisher =
            errors.reference(
                "organizationId",
                request.organizationId,
                references.publisher?.takeIf { it.organizationId == organizationId },
                NOT_A_PUBLISHER,
            )
        val mosqueId = request.mosqueId.uuidOrNull()
        val mosque = errors.reference("mosqueId", request.mosqueId, references.mosque?.takeIf { it.id == mosqueId }, UNKNOWN_MOSQUE)
        val prayerDate = prayerDate(request.prayerDate, today, errors)
        val prayer = errors.closed("prayer", request.prayer, Prayer.entries)
        if (prayer == Prayer.JUMUA && prayerDate != null && prayerDate.dayOfWeek != DayOfWeek.FRIDAY) {
            errors += ParameterError("prayer", "JUMUA is only on Fridays")
        }
        val estimatedTime = estimatedTime(request.estimatedTime, errors)
        val gender = errors.closed("gender", request.gender, Gender.entries)
        val burial = burial(request, references.cemetery, errors)
        val ceremonyLanguage = ceremonyLanguage(request.ceremonyLanguage, errors)
        val consentName = consentName(request.consentName, errors)
        consentErrors(consentName, request.consentTextVersion, errors)
        val deceasedName = deceasedName(request.deceasedName, consentName, mode, errors)
        @Suppress("ComplexCondition") // One condition per required field: each is null only with its error.
        return if (publisher != null && mosque != null && prayerDate != null && prayer != null && gender != null && burial != null &&
            errors.isEmpty()
        ) {
            Validation.Valid(
                AnnouncementDraft(
                    organizationId = publisher.organizationId,
                    publisherId = publisher.id,
                    mosque = mosque,
                    prayerDate = prayerDate,
                    prayer = prayer,
                    estimatedTime = estimatedTime,
                    gender = gender,
                    burial = burial,
                    ceremonyLanguage = ceremonyLanguage,
                    consentName = consentName,
                    consentTextVersion = request.consentTextVersion.textOrNull(),
                    deceasedName = deceasedName,
                ),
            )
        } else {
            Validation.Invalid(errors)
        }
    }

    /**
     * A required reference, a UUID: [found] when the request has one that the database knows; else its error ("is
     * required", "invalid value" for another JSON type or format, or [unknown]), and null.
     */
    private fun <T> MutableList<ParameterError>.reference(
        parameter: String,
        node: JsonNode?,
        found: T?,
        unknown: String,
    ): T? {
        val error = uuidError(parameter, node)
        when {
            error != null -> add(error)
            found == null -> add(ParameterError(parameter, unknown))
        }
        return found
    }

    /** A required field: [found] when the request has it and the database knows it; else its error, and null. */
    private fun <T> MutableList<ParameterError>.check(
        parameter: String,
        sent: Boolean,
        found: T?,
        unknown: String,
    ): T? {
        when {
            !sent -> add(ParameterError(parameter, REQUIRED))
            found == null -> add(ParameterError(parameter, unknown))
        }
        return found
    }

    /** A required field with a closed set of [values], read as any JSON value (D4 of the sprint 2 e2e run). */
    private fun <E : Enum<E>> MutableList<ParameterError>.closed(
        parameter: String,
        node: JsonNode?,
        values: List<E>,
    ): E? {
        val value = values.firstOrNull { it.name == text(node) }
        when {
            text(node) == null && (node == null || node.isNull) -> add(ParameterError(parameter, REQUIRED))
            value == null -> add(ParameterError(parameter, "must be one of ${values.joinToString()}"))
        }
        return value
    }

    /** The text of a JSON string; null for any other JSON value or for none. */
    private fun text(node: JsonNode?): String? = node?.takeIf { it.isString }?.asString()

    private fun burialKind(burial: BurialRequest): BurialKind? = BurialKind.entries.firstOrNull { it.name == text(burial.kind) }

    private fun prayerDate(
        node: JsonNode?,
        today: LocalDate,
        errors: MutableList<ParameterError>,
    ): LocalDate? {
        val date = node.textOrNull()?.let(::parseDate)
        val error =
            when {
                !node.isSent() -> REQUIRED
                date == null -> "must be a date, YYYY-MM-DD"
                !Deadlines.isWithinWindow(date, today) -> "must be within the next 10 days"
                else -> null
            }
        if (error != null) errors += ParameterError("prayerDate", error)
        return date
    }

    /** [text] as an ISO date, YYYY-MM-DD with four digits for the year and nothing else; null otherwise. */
    internal fun parseDate(text: String): LocalDate? =
        try {
            LocalDate.parse(text.takeIf { DATE.matches(it) }.orEmpty(), DateTimeFormatter.ISO_LOCAL_DATE)
        } catch (_: DateTimeParseException) {
            null
        }

    private fun estimatedTime(
        node: JsonNode?,
        errors: MutableList<ParameterError>,
    ): LocalTime? {
        val time = node.textOrNull()?.takeIf { TIME.matches(it) }?.let(LocalTime::parse)
        if (node.isSent() && time == null) errors += ParameterError("estimatedTime", "must be HH:MM")
        return time
    }

    /** The burial of a publication: a JSON object (D-S3-2), checked by the rules of [burial]. */
    private fun burial(
        request: AnnouncementRequest,
        cemetery: CemeteryReference?,
        errors: MutableList<ParameterError>,
    ): Burial? {
        val burial = request.burialRequest()
        if (request.burial.isSent() && burial == null) return null.also { errors += ParameterError("burial", "invalid value") }
        return burial(burial, cemetery, errors)
    }

    /** The optional language of the ceremony: an ISO 639-1 code in lower case, whatever JSON type it is sent as. */
    private fun ceremonyLanguage(
        node: JsonNode?,
        errors: MutableList<ParameterError>,
    ): String? {
        val language = node.textOrNull()
        if (node.isSent() && language !in LANGUAGES) errors += ParameterError("ceremonyLanguage", "must be an ISO 639-1 code in lower case")
        return language
    }

    /** The consent box: false unless sent as true; a value of another JSON type is an error (D-S3-2). */
    private fun consentName(
        node: JsonNode?,
        errors: MutableList<ParameterError>,
    ): Boolean {
        val consent = node.booleanOrNull()
        if (node.isSent() && consent == null) errors += ParameterError("consentName", "must be true or false")
        return consent == true
    }

    /**
     * UNKNOWN alone; CEMETERY with a cemetery of the directory; REPATRIATION with a country (ISO 3166-1 alpha-2). The same
     * for a publication and a correction (M2-18 spec, section 3).
     */
    internal fun burial(
        request: BurialRequest?,
        cemetery: CemeteryReference?,
        errors: MutableList<ParameterError>,
    ): Burial? {
        if (request == null) return null.also { errors += ParameterError("burial", REQUIRED) }
        val kind = errors.closed("burial.kind", request.kind, BurialKind.entries)
        val country = request.countryText()
        val key = request.cemeteryKeyText()
        if (request.cemeteryKey.isSent() && kind != BurialKind.CEMETERY) {
            errors += ParameterError("burial.cemeteryKey", "must be absent unless kind is CEMETERY")
        }
        if (request.country.isSent() && kind != BurialKind.REPATRIATION) {
            errors += ParameterError("burial.country", "must be absent unless kind is REPATRIATION")
        }
        val found = cemetery?.takeIf { it.key == key }
        when (kind) {
            BurialKind.CEMETERY -> {
                errors.check("burial.cemeteryKey", request.cemeteryKey.isSent(), found, "unknown cemetery")
            }

            BurialKind.REPATRIATION -> {
                when {
                    !request.country.isSent() -> errors += ParameterError("burial.country", REQUIRED)
                    country !in COUNTRIES -> errors += ParameterError("burial.country", "must be an ISO 3166-1 alpha-2 code")
                }
            }

            else -> {
                Unit
            }
        }
        return kind?.let { Burial(it, found, country) }
    }

    /** The version of the consent box text: required with the consent, the current one only; refused without it. */
    private fun consentErrors(
        consentName: Boolean,
        version: JsonNode?,
        errors: MutableList<ParameterError>,
    ) {
        val error =
            when {
                consentName && !version.isSent() -> "is required with consentName"
                consentName && version.textOrNull() != ConsentText.CURRENT_VERSION -> "unknown version"
                !consentName && version.isSent() -> "must be absent without consentName"
                else -> null
            }
        if (error != null) errors += ParameterError("consentTextVersion", error)
    }

    /**
     * The name, normalized, or null: refused without the consent, never dropped silently (ADR 0003, point 4); required
     * with it; of the format of a name, a value of another JSON type included; fictitious in test mode, in every
     * environment (E1).
     */
    private fun deceasedName(
        node: JsonNode?,
        consentName: Boolean,
        mode: FormMode,
        errors: MutableList<ParameterError>,
    ): String? {
        if (!node.isSent()) {
            if (consentName) errors += ParameterError("deceasedName", "is required with consentName")
            return null
        }
        val name = DeceasedNames.normalize(node.textOrNull().orEmpty())
        if (!consentName) errors += ParameterError("deceasedName", "requires consentName")
        if (!DeceasedNames.isValid(name)) errors += ParameterError("deceasedName", DeceasedNames.FORMAT_MESSAGE)
        if (mode == FormMode.TEST && !DeceasedNames.isFictitious(name)) {
            errors += ParameterError("deceasedName", "must start with \"${DeceasedNames.FICTITIOUS_MARKER}\" in test mode")
        }
        return name
    }

    private const val REQUIRED = "is required"
    private const val NOT_A_PUBLISHER = "not a publisher of this organization"
    private const val UNKNOWN_MOSQUE = "unknown mosque"
}
