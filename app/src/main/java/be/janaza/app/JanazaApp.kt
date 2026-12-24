package be.janaza.app

import android.app.Application
import be.janaza.app.domain.repository.CrashReporter
import be.janaza.app.domain.repository.SettingsRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject

@HiltAndroidApp
class JanazaApp : Application() {
    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var crashReporter: CrashReporter

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        settings.settings
            .map { it.crashReports }
            .distinctUntilChanged()
            .onEach(crashReporter::setEnabled)
            .launchIn(scope)
    }
}
