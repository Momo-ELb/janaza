package be.janaza.app.ui.contacts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.repository.ContentRepository
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.usecase.ContactQuery
import be.janaza.app.domain.usecase.SearchContacts
import be.janaza.app.ui.common.whileVisible
import be.janaza.app.ui.navigation.ContactsRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class ContactsUiState(
    val loaded: Boolean = false,
    val text: String = "",
    val category: ContactCategory? = null,
    val contacts: List<Contact> = emptyList(),
)

@HiltViewModel
class ContactsViewModel
    @Inject
    constructor(
        private val savedState: SavedStateHandle,
        content: ContentRepository,
        journeys: JourneyRepository,
        searchContacts: SearchContacts,
    ) : ViewModel() {
        private val text = savedState.getStateFlow(TEXT, "")

        // Mêmes clés que la route : une étape peut ouvrir la liste déjà filtrée.
        private val category = savedState.getStateFlow<String?>(ContactsRoute::category.name, null)
        private val country = savedState.getStateFlow<String?>(ContactsRoute::country.name, null)

        val state: StateFlow<ContactsUiState> =
            combine(
                flow { emit(content.contacts()) },
                journeys.journey,
                text,
                category,
                country,
            ) { directory, journey, currentText, categoryName, currentCountry ->
                val query =
                    ContactQuery(
                        text = currentText,
                        category = ContactCategory.entries.firstOrNull { it.name == categoryName },
                        country = currentCountry,
                        region = journey.situation?.region,
                    )
                ContactsUiState(
                    loaded = true,
                    text = currentText,
                    category = query.category,
                    contacts = searchContacts(directory, query),
                )
            }.stateIn(viewModelScope, whileVisible, ContactsUiState())

        fun search(value: String) {
            savedState[TEXT] = value
        }

        /** Choisir un autre type enlève aussi le filtre par pays posé par une étape. */
        fun show(value: ContactCategory?) {
            savedState[ContactsRoute::category.name] = value?.name
            savedState[ContactsRoute::country.name] = null
        }

        private companion object {
            const val TEXT = "text"
        }
    }
