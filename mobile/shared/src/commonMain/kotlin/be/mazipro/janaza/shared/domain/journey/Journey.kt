package be.mazipro.janaza.shared.domain.journey

/** Region where the death occurred (A1). Burial rules are regional in Belgium. */
enum class Region { BRUSSELS, FLANDERS, WALLONIA }

/** Place of death (A1): the first steps differ between a hospital and a home. */
enum class PlaceOfDeath { HOSPITAL, HOME }

/** Destination the family is considering (A1). [UNDECIDED] opens the comparison mode (A6). */
enum class Destination { BURIAL_BELGIUM, REPATRIATION_MOROCCO, REPATRIATION_TURKEY, OTHER, UNDECIDED }

/** When a step must be done (A2), in the order shown to the family. */
enum class Moment { NOW, WITHIN_24H, WITHIN_72H, AFTER }

/**
 * The two answers of the entry screen (A1). They select a checklist (region x destination).
 *
 * Family data (N6): these answers stay on the phone. They are never sent to the server, except inside the encrypted
 * share link (ADR 0003, checklist_share).
 */
data class JourneyAnswers(
    val region: Region,
    val placeOfDeath: PlaceOfDeath,
    val destination: Destination,
)
