package be.janaza.app.domain.model

import java.time.LocalDate

/** Action prête à l'emploi : le contact ou le site est déjà retrouvé. */
sealed interface GuideAction {
    data class Call(
        val contact: Contact,
        val number: String,
    ) : GuideAction

    data class Nearby(
        val place: NearbyPlace,
    ) : GuideAction

    data class OpenContacts(
        val category: ContactCategory,
        val country: String?,
    ) : GuideAction

    data class OpenWebsite(
        val source: Source,
    ) : GuideAction

    data object ChangeSituation : GuideAction
}

data class ChecklistDocument(
    val document: GuideDocument,
    val checked: Boolean,
)

data class PersonalStep(
    val id: String,
    val phase: Phase,
    val title: LocalizedText,
    val summary: LocalizedText,
    val howTo: List<LocalizedText>,
    val goodToKnow: List<LocalizedText>,
    val documents: List<ChecklistDocument>,
    val actions: List<GuideAction>,
    val sources: List<Source>,
    val practicalAdvice: Boolean,
    val done: Boolean,
    val assignee: String?,
) {
    val documentsToGather: Int
        get() = documents.count { it.document.kind == DocumentKind.GATHER && !it.checked }
}

data class PhaseSteps(
    val phase: Phase,
    val steps: List<PersonalStep>,
)

data class PersonalGuide(
    val situation: Situation,
    val verifiedOn: LocalDate,
    val phases: List<PhaseSteps>,
    /** Première étape non faite, ou null quand tout est coché. */
    val next: PersonalStep?,
) {
    val steps: List<PersonalStep> get() = phases.flatMap { it.steps }

    fun step(id: String): PersonalStep? = steps.firstOrNull { it.id == id }
}
