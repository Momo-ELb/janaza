package be.janaza.app.testing

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import be.janaza.app.di.JourneyStore
import be.janaza.app.di.SettingsStore
import be.janaza.app.di.StorageModule
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.io.File
import java.util.UUID
import javax.inject.Singleton

/** Le vrai stockage, mais dans un fichier neuf à chaque test : aucun test ne voit les réponses du précédent. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [StorageModule::class])
object TestStorageModule {
    @Provides
    @Singleton
    @JourneyStore
    fun journeyStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = newStore(context)

    @Provides
    @Singleton
    @SettingsStore
    fun settingsStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = newStore(context)

    private fun newStore(context: Context) =
        PreferenceDataStoreFactory.create {
            File(context.cacheDir, "test-${UUID.randomUUID()}.preferences_pb")
        }
}
