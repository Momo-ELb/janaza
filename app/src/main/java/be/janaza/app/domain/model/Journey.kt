package be.janaza.app.domain.model

/** Ce que la famille a coché ou confié. Reste sur le téléphone. */
data class Progress(
    val doneSteps: Set<String> = emptySet(),
    val checkedDocuments: Set<String> = emptySet(),
    val assignees: Map<String, String> = emptyMap(),
)

data class Journey(
    val situation: Situation? = null,
    val progress: Progress = Progress(),
)
