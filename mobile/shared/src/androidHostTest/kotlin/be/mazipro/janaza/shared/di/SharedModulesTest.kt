package be.mazipro.janaza.shared.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import be.mazipro.janaza.shared.data.cache.CacheMetadataStore
import be.mazipro.janaza.shared.data.cache.CachedVersion
import be.mazipro.janaza.shared.data.net.ApiConfig
import be.mazipro.janaza.shared.db.JanazaDatabase
import be.mazipro.janaza.shared.ui.entry.EntryViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** M3-01: Koin, Ktor client and SQLDelight work together (in-memory SQLite and mock engine: no file, no network). */
class SharedModulesTest {
    private val engine = MockEngine { respondOk() }
    private val testPlatform =
        module {
            single<SqlDriver> { JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { JanazaDatabase.Schema.create(it) } }
            single<HttpClientEngine> { engine }
        }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `Koin provides the HTTP client, the cache and the view models`() =
        runTest {
            val koin = startKoin { modules(sharedModules(ApiConfig(BASE_URL), testPlatform)) }.koin

            koin.get<HttpClient>().get("checklists")
            val store = koin.get<CacheMetadataStore>()
            store.record(CachedVersion(dataset = "checklists", version = "2026-11-01", fetchedAtEpochMs = 1L))

            assertEquals(
                "${BASE_URL}checklists",
                engine.requestHistory
                    .single()
                    .url
                    .toString(),
            )
            assertEquals("2026-11-01", store.find("checklists")?.version)
            assertEquals(EntryViewModel::class, koin.get<EntryViewModel>()::class)
        }

    private companion object {
        const val BASE_URL = "https://api.janaza.invalid/api/v1/"
    }
}
