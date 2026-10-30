package be.mazipro.janaza.shared.data.cache

import be.mazipro.janaza.shared.db.JanazaDatabase

/** Version of a cached public dataset (N4). */
data class CachedVersion(
    val dataset: String,
    val version: String,
    val fetchedAtEpochMs: Long,
)

/** M3-01 placeholder on SQLDelight: remembers which version of each dataset is cached on the phone. */
class CacheMetadataStore(
    private val database: JanazaDatabase,
) {
    fun record(version: CachedVersion) {
        database.cacheMetadataQueries.upsert(version.dataset, version.version, version.fetchedAtEpochMs)
    }

    fun find(dataset: String): CachedVersion? =
        database.cacheMetadataQueries
            .selectByDataset(dataset) { name, version, fetchedAt -> CachedVersion(name, version, fetchedAt) }
            .executeAsOneOrNull()
}
