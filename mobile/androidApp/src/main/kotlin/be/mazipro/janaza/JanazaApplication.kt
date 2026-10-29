package be.mazipro.janaza

import android.app.Application
import be.mazipro.janaza.shared.data.net.ApiConfig
import be.mazipro.janaza.shared.di.sharedModules
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

/** Starts Koin. No Firebase, no analytics, no crash reporter here (M3-01; Firebase arrives in M3-09, ADR 0007). */
class JanazaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@JanazaApplication)
            modules(sharedModules(ApiConfig(API_BASE_URL)))
        }
    }

    private companion object {
        /** Placeholder: ".invalid" never resolves (RFC 2606), and the app has no INTERNET permission yet. */
        const val API_BASE_URL = "https://api.janaza.invalid/api/v1/"
    }
}
