package be.janaza.app.ui.documents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.usecase.DocumentLists
import be.janaza.app.domain.usecase.ListDocuments
import be.janaza.app.domain.usecase.ObserveGuide
import be.janaza.app.ui.common.whileVisible
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DocumentsViewModel
    @Inject
    constructor(
        observeGuide: ObserveGuide,
        listDocuments: ListDocuments,
        private val journeys: JourneyRepository,
    ) : ViewModel() {
        val state: StateFlow<DocumentLists?> =
            observeGuide()
                .filterNotNull()
                .map { listDocuments(it) }
                .stateIn(viewModelScope, whileVisible, null)

        fun setChecked(
            documentId: String,
            checked: Boolean,
        ) {
            viewModelScope.launch { journeys.setDocumentChecked(documentId, checked) }
        }
    }
