package be.janaza.app.ui

import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.Journey
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.model.ThemeMode
import be.janaza.app.domain.repository.ContentRepository
import be.janaza.app.domain.repository.CrashReporter
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.repository.SettingsRepository
import be.janaza.app.domain.sampleContent
import be.janaza.app.domain.sampleDirectory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class FakeContent : ContentRepository {
    override suspend fun guide() = sampleContent()

    override suspend fun contacts() = sampleDirectory()
}

class FakeJourneys(
    initial: Journey = Journey(),
) : JourneyRepository {
    override val journey = MutableStateFlow(initial)

    override suspend fun setSituation(situation: Situation) = journey.update { it.copy(situation = situation) }

    override suspend fun setStepDone(
        stepId: String,
        done: Boolean,
    ) = journey.update {
        val steps = it.progress.doneSteps
        it.copy(progress = it.progress.copy(doneSteps = if (done) steps + stepId else steps - stepId))
    }

    override suspend fun setDocumentChecked(
        documentId: String,
        checked: Boolean,
    ) = journey.update {
        val documents = it.progress.checkedDocuments
        it.copy(progress = it.progress.copy(checkedDocuments = if (checked) documents + documentId else documents - documentId))
    }

    override suspend fun assign(
        stepId: String,
        name: String?,
    ) = journey.update {
        val names = it.progress.assignees
        it.copy(progress = it.progress.copy(assignees = if (name == null) names - stepId else names + (stepId to name)))
    }

    override suspend fun clear() = journey.update { Journey() }
}

class FakeSettings : SettingsRepository {
    override val settings = MutableStateFlow(AppSettings())

    override suspend fun setTheme(theme: ThemeMode) = settings.update { it.copy(theme = theme) }

    override suspend fun setCrashReports(enabled: Boolean) = settings.update { it.copy(crashReports = enabled) }
}

class FakeCrashReporter(
    override val available: Boolean = true,
) : CrashReporter {
    var enabled: Boolean? = null

    override fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }
}
