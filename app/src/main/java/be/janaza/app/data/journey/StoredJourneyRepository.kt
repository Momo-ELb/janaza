package be.janaza.app.data.journey

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import be.janaza.app.di.JourneyStore
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.Journey
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.repository.JourneyRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.enums.enumEntries

@Singleton
class StoredJourneyRepository
    @Inject
    constructor(
        @param:JourneyStore private val store: DataStore<Preferences>,
    ) : JourneyRepository {
        override val journey: Flow<Journey> =
            store.data.map { Journey(situation = readSituation(it), progress = readProgress(it)) }

        override suspend fun setSituation(situation: Situation) {
            store.edit {
                it[PLACE] = situation.place.name
                it[REGION] = situation.region.name
                it[BURIAL] = situation.burial.name
            }
        }

        override suspend fun setStepDone(
            stepId: String,
            done: Boolean,
        ) = toggle(DONE_STEPS, stepId, done)

        override suspend fun setDocumentChecked(
            documentId: String,
            checked: Boolean,
        ) = toggle(CHECKED_DOCUMENTS, documentId, checked)

        override suspend fun assign(
            stepId: String,
            name: String?,
        ) {
            val key = stringPreferencesKey(ASSIGNEE_PREFIX + stepId)
            val cleanName = name?.trim().orEmpty()
            store.edit { if (cleanName.isEmpty()) it.remove(key) else it[key] = cleanName }
        }

        override suspend fun clear() {
            store.edit { it.clear() }
        }

        private suspend fun toggle(
            key: Preferences.Key<Set<String>>,
            id: String,
            present: Boolean,
        ) {
            store.edit {
                val current = it[key].orEmpty()
                it[key] = if (present) current + id else current - id
            }
        }

        private fun readSituation(preferences: Preferences): Situation? {
            val place = enumOrNull<DeathPlace>(preferences[PLACE])
            val region = enumOrNull<Region>(preferences[REGION])
            val burial = enumOrNull<BurialPlan>(preferences[BURIAL])
            return if (place != null && region != null && burial != null) Situation(place, region, burial) else null
        }

        private fun readProgress(preferences: Preferences) =
            Progress(
                doneSteps = preferences[DONE_STEPS].orEmpty(),
                checkedDocuments = preferences[CHECKED_DOCUMENTS].orEmpty(),
                assignees =
                    preferences
                        .asMap()
                        .filterKeys { it.name.startsWith(ASSIGNEE_PREFIX) }
                        .map { (key, value) -> key.name.removePrefix(ASSIGNEE_PREFIX) to value.toString() }
                        .toMap(),
            )

        private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? = enumEntries<T>().firstOrNull { it.name == name }

        private companion object {
            val PLACE = stringPreferencesKey("place")
            val REGION = stringPreferencesKey("region")
            val BURIAL = stringPreferencesKey("burial")
            val DONE_STEPS = stringSetPreferencesKey("done_steps")
            val CHECKED_DOCUMENTS = stringSetPreferencesKey("checked_documents")
            const val ASSIGNEE_PREFIX = "assignee:"
        }
    }
