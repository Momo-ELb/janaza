package be.janaza.app.data.crash

import android.content.Context
import be.janaza.app.domain.repository.CrashReporter
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Crashlytics, coupé par défaut dans le manifeste et allumé seulement si la personne l'accepte.
 * Sans `google-services.json`, Firebase ne démarre pas et l'app n'affiche pas ce réglage.
 */
@Singleton
class FirebaseCrashReporter
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : CrashReporter {
        override val available: Boolean
            get() = FirebaseApp.getApps(context).isNotEmpty()

        override fun setEnabled(enabled: Boolean) {
            if (available) FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(enabled)
        }
    }
