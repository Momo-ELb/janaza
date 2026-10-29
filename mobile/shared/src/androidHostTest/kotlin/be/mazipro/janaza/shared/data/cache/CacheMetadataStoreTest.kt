package be.mazipro.janaza.shared.data.cache

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import be.mazipro.janaza.shared.db.JanazaDatabase
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CacheMetadataStoreTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { JanazaDatabase.Schema.create(it) }
    private val store = CacheMetadataStore(JanazaDatabase(driver))

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `N4 a dataset never fetched has no cached version`() {
        assertNull(store.find("directory"))
    }

    @Test
    fun `N4 the cached version of a dataset is remembered`() {
        store.record(CachedVersion("directory", "v1", 1_000L))

        assertEquals(CachedVersion("directory", "v1", 1_000L), store.find("directory"))
    }

    @Test
    fun `N4 a silent update replaces the version of that dataset only`() {
        store.record(CachedVersion("directory", "v1", 1_000L))
        store.record(CachedVersion("checklists", "v7", 1_500L))

        store.record(CachedVersion("directory", "v2", 2_000L))

        assertEquals(CachedVersion("directory", "v2", 2_000L), store.find("directory"))
        assertEquals(CachedVersion("checklists", "v7", 1_500L), store.find("checklists"))
    }
}
