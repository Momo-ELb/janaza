package be.janaza.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import be.janaza.app.data.content.AssetContentRepository
import be.janaza.app.data.crash.FirebaseCrashReporter
import be.janaza.app.data.journey.StoredJourneyRepository
import be.janaza.app.data.settings.StoredSettingsRepository
import be.janaza.app.domain.repository.ContentRepository
import be.janaza.app.domain.repository.CrashReporter
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.repository.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface RepositoryModule {
    @Binds
    fun content(repository: AssetContentRepository): ContentRepository

    @Binds
    fun journey(repository: StoredJourneyRepository): JourneyRepository

    @Binds
    fun settings(repository: StoredSettingsRepository): SettingsRepository

    @Binds
    fun crashReporter(reporter: FirebaseCrashReporter): CrashReporter
}

/** Remplacé dans les tests par des fichiers neufs à chaque test. */
@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides
    @Singleton
    @JourneyStore
    fun journeyStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = preferencesStore(context, "journey")

    @Provides
    @Singleton
    @SettingsStore
    fun settingsStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = preferencesStore(context, "settings")

    /** Un fichier abîmé repart à zéro au lieu d'empêcher l'app de s'ouvrir. */
    private fun preferencesStore(
        context: Context,
        name: String,
    ) = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { context.preferencesDataStoreFile(name) },
    )
}

@Module
@InstallIn(SingletonComponent::class)
object SystemModule {
    @Provides
    fun clock(): Clock = Clock.systemDefaultZone()

    @Provides
    @IoDispatcher
    fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO
}
