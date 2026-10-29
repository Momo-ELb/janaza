package be.mazipro.janaza

/**
 * Keys of the PostgreSQL advisory locks (`pg_advisory_xact_lock`), one per kind of work that must not run twice at
 * the same time, across the instances that share the database. Each key spells its work in ASCII. The hourly expiry and
 * purge job (M2-20) adds its own key here.
 */
object AdvisoryLocks {
    /** The import of content/ at startup (M2-12): "JZcontnt". A second instance waits for the first one's import. */
    const val CONTENT_IMPORT = 0x4A5A_636F_6E74_6E74L
}
