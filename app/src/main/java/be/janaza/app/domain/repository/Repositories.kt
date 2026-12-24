package be.janaza.app.domain.repository

import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.ContactDirectory
import be.janaza.app.domain.model.GuideContent
import be.janaza.app.domain.model.Journey
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow

/** Contenu embarqué dans l'app : le guide marche sans réseau, dès la première ouverture. */
interface ContentRepository {
    suspend fun guide(): GuideContent

    suspend fun contacts(): ContactDirectory
}

interface JourneyRepository {
    val journey: Flow<Journey>

    suspend fun setSituation(situation: Situation)

    suspend fun setStepDone(
        stepId: String,
        done: Boolean,
    )

    suspend fun setDocumentChecked(
        documentId: String,
        checked: Boolean,
    )

    /** Un nom vide retire l'attribution. */
    suspend fun assign(
        stepId: String,
        name: String?,
    )

    suspend fun clear()
}

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun setTheme(theme: ThemeMode)

    suspend fun setCrashReports(enabled: Boolean)
}

interface CrashReporter {
    /** Faux tant que l'app est compilée sans fichier de configuration Firebase. */
    val available: Boolean

    fun setEnabled(enabled: Boolean)
}
