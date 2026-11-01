package be.mazipro.janaza.announcement

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

/**
 * Documentation only (M2-18 spec, section 2): the body of a correction is read as a JSON object by
 * announcement.rules.AnnouncementPatch, so that a field absent, null or with a value is told apart. Only estimatedTime and
 * ceremonyLanguage accept null, which erases them; [JsonSetter] marks the others as refusing null in the document.
 */
@Schema(
    name = "AnnouncementPatch",
    description =
        "A correction or a postponement (C5): only the fields sent change; {} changes nothing. The consent and the " +
            "organization cannot change, and a name cannot be added after the publication.",
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
)
data class AnnouncementPatchDocument(
    @Schema(
        description =
            "Postponement only: a later date in Brussels, before the end of the current prayer day and at most 10 days " +
                "after the creation of the announcement",
        format = "date",
        example = "2026-12-04",
    )
    @JsonSetter(nulls = Nulls.FAIL)
    val prayerDate: String? = null,
    @Schema(
        description = "The prayer after which the janaza is held; JUMUA on a Friday only",
        allowableValues = ["FAJR", "DHUHR", "JUMUA", "ASR", "MAGHRIB", "ISHA"],
    )
    @JsonSetter(nulls = Nulls.FAIL)
    val prayer: String? = null,
    @Schema(
        description = "Estimated time in Brussels, HH:MM from 00:00 to 23:59; null erases it",
        pattern = "^([01][0-9]|2[0-3]):[0-5][0-9]$",
        example = "13:30",
    )
    val estimatedTime: String? = null,
    @Schema(description = "Another mosque of the directory for the prayer")
    @JsonSetter(nulls = Nulls.FAIL)
    val mosqueId: UUID? = null,
    @Schema(description = "Where the deceased is buried, checked as at the publication")
    @JsonSetter(nulls = Nulls.FAIL)
    val burial: BurialRequest? = null,
    @Schema(
        description = "Language of the ceremony, an ISO 639-1 code in lower case; null erases it",
        pattern = "^[a-z]{2}$",
        example = "ar",
    )
    val ceremonyLanguage: String? = null,
    @Schema(description = "Chooses the anonymous formula (a brother or a sister of the community)", allowableValues = ["MALE", "FEMALE"])
    @JsonSetter(nulls = Nulls.FAIL)
    val gender: String? = null,
    @Schema(
        description =
            "The spelling of the consented name only, while it is shown: refused on an anonymous announcement, after the " +
                "end of the name, or of the wrong format. The team reviews the new spelling.",
        minLength = 2,
        maxLength = 80,
        example = "Fictif Exemple",
    )
    @JsonSetter(nulls = Nulls.FAIL)
    val deceasedName: String? = null,
)
