package be.mazipro.janaza.content.export

import be.mazipro.janaza.content.CallKind
import be.mazipro.janaza.content.ChecklistStatus
import be.mazipro.janaza.content.Cost
import be.mazipro.janaza.content.CostKind
import be.mazipro.janaza.content.DeathPlace
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.DocumentRole
import be.mazipro.janaza.content.Moment
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.ReviewerType
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// The French words of the review pages (sprint 3 spec, part D.3): the partners read French only, the translations are
// ordered after their review. An exhaustive `when` per enumeration, so that a new value cannot be forgotten.

private val DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH)
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.FRENCH)

/** `28 octobre 2026`. */
fun frenchDate(date: LocalDate): String = DATE.format(date)

/** `31 octobre 2026 à 14:05 (heure de Bruxelles)`, for a time already in Brussels. */
fun frenchDateTime(time: ZonedDateTime): String = "${DATE.format(time)} à ${TIME.format(time)} (heure de Bruxelles)"

/** The title of a page: `Bruxelles — inhumation en Belgique`. */
fun checklistTitle(
    region: Region,
    destination: Destination,
): String {
    val place =
        when (region) {
            Region.BRUSSELS -> "Bruxelles"
            Region.FLANDERS -> "Flandre"
            Region.WALLONIA -> "Wallonie"
        }
    val where =
        when (destination) {
            Destination.BURIAL_BE -> "inhumation en Belgique"
            Destination.REPATRIATION_MA -> "rapatriement au Maroc"
            Destination.REPATRIATION_TR -> "rapatriement en Turquie"
            Destination.REPATRIATION_OTHER -> "rapatriement vers un autre pays"
            Destination.UNDECIDED -> "destination pas encore décidée"
        }
    return "$place — $where"
}

fun statusWords(status: ChecklistStatus): String =
    when (status) {
        ChecklistStatus.DRAFT -> "brouillon, pas encore relu"
        ChecklistStatus.IN_REVIEW -> "en relecture"
        ChecklistStatus.PUBLISHED -> "publiée dans l'application"
    }

fun momentWords(moment: Moment): String =
    when (moment) {
        Moment.NOW -> "Maintenant"
        Moment.WITHIN_24H -> "Dans les 24 heures"
        Moment.WITHIN_72H -> "Dans les 72 heures"
        Moment.AFTER -> "Après les 72 heures"
    }

fun deathPlaceWords(place: DeathPlace): String =
    when (place) {
        DeathPlace.HOSPITAL -> "à l'hôpital"
        DeathPlace.HOME -> "à domicile"
        DeathPlace.OTHER -> "ailleurs"
    }

fun documentRoleWords(role: DocumentRole): String =
    when (role) {
        DocumentRole.BRING -> "À apporter"
        DocumentRole.RECEIVE -> "Remis à la famille"
    }

/** Whom to call or to ask, without a directory key: the app chooses in the directory (common.schema.json, call_target). */
fun callKindWords(kind: CallKind): String =
    when (kind) {
        CallKind.FUNERAL_HOME -> "une pompe funèbre"
        CallKind.MOSQUE -> "la mosquée choisie"
        CallKind.CONSULATE -> "le consulat du pays de destination"
        CallKind.COMMUNE -> "la commune du décès"
        CallKind.INTERCOMMUNALE -> "l'intercommunale"
        CallKind.CEMETERY -> "le cimetière choisi"
    }

/** `une mosquée partenaire`; with the partner's consent to be named, its own name comes first. */
fun reviewerWords(type: ReviewerType): String =
    when (type) {
        ReviewerType.MOSQUE -> "une mosquée partenaire"
        ReviewerType.FUNERAL_HOME -> "une pompe funèbre partenaire"
        ReviewerType.OTHER -> "un partenaire"
    }

/** `Gratuit`, `150 €`, `De 50 € à 150 €` or `Non publié : à demander`; the note of the cost is shown apart. */
fun costWords(cost: Cost): String =
    when (cost.kind) {
        CostKind.FREE -> {
            "Gratuit"
        }

        CostKind.UNKNOWN -> {
            "Non publié : à demander"
        }

        CostKind.RANGE -> {
            val min = euros(cost.minEur)
            val max = euros(cost.maxEur)
            if (min == max) min else "De $min à $max"
        }
    }

/** `2 000 €`; a RANGE always has both bounds (cost.schema), `?` would show a gap rather than hide it. */
private fun euros(amount: Int?): String = amount?.let { String.format(Locale.FRENCH, "%,d\u00a0€", it) } ?: "?"
