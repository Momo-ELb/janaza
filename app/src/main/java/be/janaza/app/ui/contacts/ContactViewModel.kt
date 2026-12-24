package be.janaza.app.ui.contacts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.Source
import be.janaza.app.domain.repository.ContentRepository
import be.janaza.app.ui.common.whileVisible
import be.janaza.app.ui.navigation.ContactRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

data class ContactUiState(
    val contact: Contact? = null,
    val sources: List<Source> = emptyList(),
    val verifiedOn: LocalDate? = null,
)

@HiltViewModel
class ContactViewModel
    @Inject
    constructor(
        savedState: SavedStateHandle,
        content: ContentRepository,
    ) : ViewModel() {
        private val contactId: String = checkNotNull(savedState[ContactRoute::contactId.name])

        val state: StateFlow<ContactUiState> =
            flow {
                val directory = content.contacts()
                val contact = directory.find(contactId)
                emit(
                    ContactUiState(
                        contact = contact,
                        sources = content.guide().sources.filter { it.id in contact?.sourceIds.orEmpty() },
                        verifiedOn = directory.verifiedOn,
                    ),
                )
            }.stateIn(viewModelScope, whileVisible, ContactUiState())
    }
