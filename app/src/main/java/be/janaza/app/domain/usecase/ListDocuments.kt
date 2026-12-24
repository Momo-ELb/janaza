package be.janaza.app.domain.usecase

import be.janaza.app.domain.model.ChecklistDocument
import be.janaza.app.domain.model.DocumentKind
import be.janaza.app.domain.model.PersonalGuide
import javax.inject.Inject

data class DocumentLists(
    val gather: List<ChecklistDocument>,
    val receive: List<ChecklistDocument>,
)

/** Tous les documents des étapes de la famille, une seule fois chacun. */
class ListDocuments
    @Inject
    constructor() {
        operator fun invoke(guide: PersonalGuide): DocumentLists {
            val documents = guide.steps.flatMap { it.documents }.distinctBy { it.document.id }
            val (gather, receive) = documents.partition { it.document.kind == DocumentKind.GATHER }
            return DocumentLists(gather, receive)
        }
    }
