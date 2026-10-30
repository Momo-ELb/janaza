package be.mazipro.janaza.shared.di

import be.mazipro.janaza.shared.data.cache.CacheMetadataStore
import be.mazipro.janaza.shared.data.net.ApiConfig
import be.mazipro.janaza.shared.data.net.createHttpClient
import be.mazipro.janaza.shared.db.JanazaDatabase
import be.mazipro.janaza.shared.ui.entry.EntryViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Name of the SQLite file of the offline cache. Excluded from Android backup (ADR 0007). */
const val DATABASE_NAME = "janaza.db"

/**
 * Koin modules of the app. [platform] provides the platform pieces: a `SqlDriver` and an `HttpClientEngine`
 * ([platformModule] in the app, in-memory driver and mock engine in tests).
 */
fun sharedModules(
    apiConfig: ApiConfig,
    platform: Module = platformModule(),
): List<Module> =
    listOf(
        platform,
        module {
            single { apiConfig }
            single { createHttpClient(engine = get(), config = get()) }
            single { JanazaDatabase(driver = get()) }
            single { CacheMetadataStore(database = get()) }
            viewModelOf(::EntryViewModel)
        },
    )

/** Platform pieces: SQLite driver and HTTP engine. */
expect fun platformModule(): Module
