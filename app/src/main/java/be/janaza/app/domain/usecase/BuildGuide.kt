package be.janaza.app.domain.usecase

import be.janaza.app.domain.model.ChecklistDocument
import be.janaza.app.domain.model.ContactDirectory
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.GuideContent
import be.janaza.app.domain.model.GuideStep
import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.model.PersonalStep
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.PhaseSteps
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.model.StepAction
import javax.inject.Inject

/** Garde les étapes et les conseils qui concernent la famille, dans l'ordre, avec ce qu'elle a déjà fait. */
class BuildGuide
    @Inject
    constructor() {
        operator fun invoke(
            content: GuideContent,
            directory: ContactDirectory,
            situation: Situation,
            progress: Progress,
        ): PersonalGuide {
            val steps =
                content.steps
                    .filter { it.condition.matches(situation) }
                    .sortedBy { it.phase }
                    .map { personalStep(it, content, directory, situation, progress) }
            return PersonalGuide(
                situation = situation,
                verifiedOn = content.verifiedOn,
                phases =
                    Phase.entries
                        .map { phase -> PhaseSteps(phase, steps.filter { it.phase == phase }) }
                        .filter { it.steps.isNotEmpty() },
                next = steps.firstOrNull { !it.done },
            )
        }

        private fun personalStep(
            step: GuideStep,
            content: GuideContent,
            directory: ContactDirectory,
            situation: Situation,
            progress: Progress,
        ) = PersonalStep(
            id = step.id,
            phase = step.phase,
            title = step.title,
            summary = step.summary,
            howTo = step.howTo.filter { it.condition.matches(situation) }.map { it.text },
            goodToKnow = step.goodToKnow.filter { it.condition.matches(situation) }.map { it.text },
            documents =
                content.documents
                    .filter { it.id in step.documentIds }
                    .map { ChecklistDocument(it, it.id in progress.checkedDocuments) },
            actions = step.actions.mapNotNull { resolve(it, content, directory) },
            sources = content.sources.filter { it.id in step.sourceIds },
            practicalAdvice = step.practicalAdvice,
            done = step.id in progress.doneSteps,
            assignee = progress.assignees[step.id],
        )

        private fun resolve(
            action: StepAction,
            content: GuideContent,
            directory: ContactDirectory,
        ): GuideAction? =
            when (action) {
                is StepAction.Call ->
                    directory.find(action.contactId)?.let { contact ->
                        contact.phones.firstOrNull()?.let { GuideAction.Call(contact, it.number) }
                    }
                is StepAction.Nearby -> GuideAction.Nearby(action.place)
                is StepAction.OpenContacts -> GuideAction.OpenContacts(action.category, action.country)
                is StepAction.OpenSource ->
                    content.sources.firstOrNull { it.id == action.sourceId }?.let(GuideAction::OpenWebsite)
                StepAction.ChangeSituation -> GuideAction.ChangeSituation
            }
    }
