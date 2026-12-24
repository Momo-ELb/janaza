package be.janaza.app.domain.model

import java.time.LocalDate

/** Dans l'ordre où les étapes s'affichent. */
enum class Phase { NOW, FIRST_DAY, BEFORE_BURIAL, AFTER }

enum class DocumentKind { GATHER, RECEIVE }

/** Lieux que l'app cherche sur la carte du téléphone, sans en recommander un. */
enum class NearbyPlace { FUNERAL_HOME, MOSQUE, TOWN_HALL, CONSULATE }

data class Source(
    val id: String,
    val label: String,
    val url: String,
)

data class GuideDocument(
    val id: String,
    val kind: DocumentKind,
    val title: LocalizedText,
    val hint: LocalizedText,
)

data class ConditionalText(
    val text: LocalizedText,
    val condition: Condition = Condition(),
)

sealed interface StepAction {
    data class Call(
        val contactId: String,
    ) : StepAction

    data class Nearby(
        val place: NearbyPlace,
    ) : StepAction

    data class OpenContacts(
        val category: ContactCategory,
        val country: String?,
    ) : StepAction

    data class OpenSource(
        val sourceId: String,
    ) : StepAction

    data object ChangeSituation : StepAction
}

data class GuideStep(
    val id: String,
    val phase: Phase,
    val title: LocalizedText,
    val summary: LocalizedText,
    val howTo: List<ConditionalText>,
    val condition: Condition = Condition(),
    val documentIds: List<String> = emptyList(),
    val actions: List<StepAction> = emptyList(),
    val goodToKnow: List<ConditionalText> = emptyList(),
    val sourceIds: List<String> = emptyList(),
    /** Conseil de bon sens : aucune règle officielle derrière, et l'écran le dit. */
    val practicalAdvice: Boolean = false,
)

data class GuideContent(
    val verifiedOn: LocalDate,
    val sources: List<Source>,
    val documents: List<GuideDocument>,
    val steps: List<GuideStep>,
)
