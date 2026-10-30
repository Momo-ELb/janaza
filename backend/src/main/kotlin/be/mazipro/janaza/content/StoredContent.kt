package be.mazipro.janaza.content

import java.time.Instant
import java.util.UUID

// Content as the import stored it (M2-12, M2-13): what the API loads before applying the rules of content.rules.

/** A row of the checklist table, with its validated file read back into the model. */
data class ChecklistRecord(
    val region: Region,
    val destination: Destination,
    val status: ChecklistStatus,
    val revision: Int,
    val content: Checklist,
    val withdrawnAt: Instant?,
)

/**
 * The keys of the directory entries that a call target can name (S9): the id of each active organization imported
 * from content/ by its content key, and the keys of the active cemeteries.
 */
data class ActiveContentKeys(
    val organizationIds: Map<String, UUID>,
    val cemeteryKeys: Set<String>,
)
