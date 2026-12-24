package be.janaza.app.domain.usecase

import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.model.PersonalStep
import javax.inject.Inject

data class ShareLabels(
    val heading: String,
    val done: String,
    val todo: String,
    val footer: String,
)

/** Liste des démarches en texte simple, pour WhatsApp ou un SMS. La famille relit avant d'envoyer. */
class BuildShareText
    @Inject
    constructor() {
        operator fun invoke(
            guide: PersonalGuide,
            language: String,
            labels: ShareLabels,
        ): String {
            val (done, todo) = guide.steps.partition { it.done }
            return listOfNotNull(
                labels.heading,
                section(labels.todo, todo, "•", language),
                section(labels.done, done, "✓", language),
                labels.footer,
            ).joinToString("\n\n")
        }

        private fun section(
            title: String,
            steps: List<PersonalStep>,
            mark: String,
            language: String,
        ): String? =
            steps
                .takeIf { it.isNotEmpty() }
                ?.joinToString("\n", prefix = "$title\n") { step ->
                    val name = step.assignee?.let { " ($it)" }.orEmpty()
                    "$mark ${step.title.forLanguage(language)}$name"
                }
    }
