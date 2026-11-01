package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.announcement.BurialRequest
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.textMatching
import be.mazipro.janaza.api.unknownPropertyErrors
import be.mazipro.janaza.api.uuidOrNull
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

/**
 * A field of a PATCH body (M2-18 spec, section 2): absent (unchanged), or present with a [value], null meaning "erase"
 * for the fields that accept it. [toString] never shows the value, which may be a name.
 */
data class PatchField<out T>(
    val isPresent: Boolean,
    val value: T?,
) {
    override fun toString(): String = if (isPresent) "present" else "absent"
}

/** An absent field: unchanged. */
val ABSENT: PatchField<Nothing> = PatchField(false, null)

/**
 * The body of PATCH /api/v1/publisher/announcements/{id} and /api/v1/admin/announcements/{id} (M2-18 spec, sections 2 and
 * 3), read by [parse] from the JSON object: each field absent, null (estimatedTime and ceremonyLanguage only) or a value
 * of the right format; [errors] holds every error of the body at once (unknown property, wrong JSON type, refused null,
 * invalid value), none quoting a value. The rules that need the announcement are [AnnouncementCorrections]'s. The JSON
 * node never leaves [parse], and [toString] never shows the name (privacy review of the sprint 3 specs, P2).
 */
class AnnouncementPatch(
    val prayerDate: PatchField<LocalDate> = ABSENT,
    val prayer: PatchField<Prayer> = ABSENT,
    val estimatedTime: PatchField<LocalTime> = ABSENT,
    val mosqueId: PatchField<UUID> = ABSENT,
    val burial: PatchField<BurialRequest> = ABSENT,
    val ceremonyLanguage: PatchField<String> = ABSENT,
    val gender: PatchField<Gender> = ABSENT,
    val deceasedName: PatchField<String> = ABSENT,
    val errors: List<ParameterError> = emptyList(),
) {
    /** The cemetery the burial names, worth looking up: a well-formed key of a CEMETERY burial; else null. */
    fun cemeteryKey(): String? = AnnouncementValidation.cemeteryKey(burial.value)

    override fun toString(): String {
        val fields =
            mapOf(
                "prayerDate" to prayerDate,
                "prayer" to prayer,
                "estimatedTime" to estimatedTime,
                "mosqueId" to mosqueId,
                "burial" to burial,
                "ceremonyLanguage" to ceremonyLanguage,
                "gender" to gender,
                "deceasedName" to deceasedName,
            ).filterValues { it.isPresent }.keys
        return "AnnouncementPatch(present=$fields, deceasedName=<redacted>, errors=${errors.size})"
    }

    companion object {
        /** The properties of the body, in the order the errors are reported. */
        val FIELDS =
            listOf("prayerDate", "prayer", "estimatedTime", "mosqueId", "burial", "ceremonyLanguage", "gender", "deceasedName")

        /** Reads [body]: every field and every error at once. */
        fun parse(body: ObjectNode): AnnouncementPatch {
            val errors = unknownPropertyErrors(body.propertyNames().filter { it !in FIELDS }).toMutableList()
            val reader = FieldReader(body, errors)
            return AnnouncementPatch(
                prayerDate = reader.read("prayerDate", nullable = false, DATE_ERROR, ::date),
                prayer = reader.read("prayer", nullable = false, enumError(Prayer.entries)) { known(it, Prayer.entries) },
                estimatedTime = reader.read("estimatedTime", nullable = true, TIME_ERROR, ::time),
                mosqueId = reader.read("mosqueId", nullable = false, INVALID, ::uuid),
                burial = reader.read("burial", nullable = false, INVALID) { burial(it, errors) },
                ceremonyLanguage = reader.read("ceremonyLanguage", nullable = true, LANGUAGE_ERROR, ::language),
                gender = reader.read("gender", nullable = false, enumError(Gender.entries)) { known(it, Gender.entries) },
                deceasedName = reader.read("deceasedName", nullable = false, DeceasedNames.FORMAT_MESSAGE, ::name),
                errors = errors,
            )
        }
    }
}

/** Reads the fields of [body], adding their errors to [errors]. */
private class FieldReader(
    private val body: ObjectNode,
    private val errors: MutableList<ParameterError>,
) {
    /**
     * The field [name]: absent; null if [nullable], else its error; the value [convert] reads, or the [invalid] error when
     * it reads none. A field in error is absent: nothing is written.
     */
    fun <T : Any> read(
        name: String,
        nullable: Boolean,
        invalid: String,
        convert: (JsonNode) -> T?,
    ): PatchField<T> {
        val node = body.get(name) ?: return ABSENT
        val value = if (node.isNull) null else convert(node)
        val error =
            when {
                node.isNull && !nullable -> "must not be null"
                !node.isNull && value == null -> invalid
                else -> null
            }
        if (error != null) errors += ParameterError(name, error)
        return if (error == null) PatchField(true, value) else ABSENT
    }
}

private const val INVALID = "invalid value"
private const val DATE_ERROR = "must be a date, YYYY-MM-DD"
private const val TIME_ERROR = "must be HH:MM"
private const val LANGUAGE_ERROR = "must be an ISO 639-1 code in lower case"
private val TIME = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
private val LANGUAGES: Set<String> = Locale.getISOLanguages().toSet()

private fun enumError(values: List<Enum<*>>): String = "must be one of ${values.joinToString()}"

/** The text of a JSON string; null for any other JSON value. */
private fun text(node: JsonNode): String? = node.takeIf { it.isString }?.asString()

/** The constant of [values] that a JSON string names; null for any other value. */
private fun <E : Enum<E>> known(
    node: JsonNode,
    values: List<E>,
): E? = text(node)?.let { name -> values.firstOrNull { it.name == name } }

private fun date(node: JsonNode): LocalDate? = text(node)?.let(AnnouncementValidation::parseDate)

private fun time(node: JsonNode): LocalTime? = node.textMatching(TIME)?.let(LocalTime::parse)

/** A UUID in its canonical form only: UUID.fromString would read "1-1-1-1-1" too. */
private fun uuid(node: JsonNode): UUID? = node.uuidOrNull()

private fun language(node: JsonNode): String? = text(node).takeIf { it in LANGUAGES }

/** The name, normalized, when it has the format of a name (the rules of the publication, M2-17 spec, section 5.3). */
private fun name(node: JsonNode): String? {
    val text = text(node) ?: return null
    return DeceasedNames.normalize(text).takeIf(DeceasedNames::isValid)
}

/**
 * The burial as a publication reads it, or null when it is not a JSON object. Its unknown properties are reported on
 * `burial.<name>` (on `burial` when the name may hold a value); its rules, the JSON types of its keys included, are checked
 * with the cemetery found, as at the publication ([AnnouncementValidation.burial]).
 */
private fun burial(
    node: JsonNode,
    errors: MutableList<ParameterError>,
): BurialRequest? =
    BurialRequest.from(node)?.also { burial ->
        errors += burial.propertyErrors()
    }
