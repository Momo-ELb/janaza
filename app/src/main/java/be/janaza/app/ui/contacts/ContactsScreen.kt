package be.janaza.app.ui.contacts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import be.janaza.app.R
import be.janaza.app.domain.PhoneNumbers
import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.NearbyPlace
import be.janaza.app.ui.common.label
import be.janaza.app.ui.common.text
import be.janaza.app.ui.components.BackRow
import be.janaza.app.ui.components.ReadableWidth
import be.janaza.app.ui.components.SectionTitle
import be.janaza.app.ui.components.SelectChip

const val CONTACTS_LIST = "contacts_list"

class ContactsActions(
    /** Null dans l'onglet : pas de bouton de retour. */
    val onBack: (() -> Unit)?,
    val onSearch: (String) -> Unit,
    val onCategory: (ContactCategory?) -> Unit,
    val onNearby: (NearbyPlace) -> Unit,
    val onOpen: (String) -> Unit,
    val onCall: (String) -> Unit,
)

@Composable
fun ContactsScreen(
    state: ContactsUiState,
    actions: ContactsActions,
    modifier: Modifier = Modifier,
) {
    if (!state.loaded) return
    Column(modifier.fillMaxSize().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        actions.onBack?.let { BackRow(onBack = it) }
        LazyColumn(
            modifier = Modifier.widthIn(max = ReadableWidth).fillMaxSize().testTag(CONTACTS_LIST),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "search") { SearchHeader(state, actions) }
            item(key = "nearby") { Nearby(actions.onNearby, Modifier.padding(horizontal = 16.dp)) }
            item(key = "title") {
                SectionTitle(
                    text = stringResource(R.string.contacts_list_title),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                )
            }
            if (state.contacts.isEmpty()) {
                item(key = "empty") { NoResult(Modifier.padding(horizontal = 20.dp)) }
            }
            items(state.contacts, key = { it.id }) { contact ->
                ContactRow(contact, actions, Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHeader(
    state: ContactsUiState,
    actions: ContactsActions,
) {
    Column(Modifier.padding(top = if (actions.onBack == null) 24.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.nav_contacts),
            modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        OutlinedTextField(
            value = state.text,
            onValueChange = actions.onSearch,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            label = { Text(stringResource(R.string.contacts_search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                if (state.text.isNotEmpty()) {
                    IconButton(onClick = { actions.onSearch("") }) {
                        Icon(
                            painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.contacts_clear_search),
                        )
                    }
                }
            },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SelectChip(stringResource(R.string.contacts_all), state.category == null, { actions.onCategory(null) })
            ContactCategory.entries.forEach { category ->
                SelectChip(stringResource(category.label), state.category == category, { actions.onCategory(category) })
            }
        }
    }
}

/** Mosquées, pompes funèbres et communes : trop nombreuses pour une liste fiable, la carte du téléphone fait mieux. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Nearby(
    onNearby: (NearbyPlace) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.contacts_nearby), Modifier.padding(horizontal = 4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NearbyButton(stringResource(R.string.nearby_mosque)) { onNearby(NearbyPlace.MOSQUE) }
            NearbyButton(stringResource(R.string.nearby_funeral_home)) { onNearby(NearbyPlace.FUNERAL_HOME) }
            NearbyButton(stringResource(R.string.nearby_town_hall)) { onNearby(NearbyPlace.TOWN_HALL) }
        }
    }
}

@Composable
private fun NearbyButton(
    text: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier
                .clip(MaterialTheme.shapes.medium)
                .background(colors.surface)
                .border(2.dp, colors.primary, MaterialTheme.shapes.medium)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_location_on), contentDescription = null, tint = colors.primary)
        Text(text, style = MaterialTheme.typography.labelMedium, color = colors.primary)
    }
}

@Composable
private fun NoResult(modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = stringResource(R.string.contacts_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.contacts_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ContactRow(
    contact: Contact,
    actions: ContactsActions,
    modifier: Modifier = Modifier,
) {
    val name = contact.name.text()
    val phone = contact.phones.firstOrNull()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surface)
                .clickable(role = Role.Button) { actions.onOpen(contact.id) }
                .heightIn(min = 76.dp)
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            val details = listOf(contact.city, phone?.let { PhoneNumbers.format(it.number) }.orEmpty()).filter { it.isNotEmpty() }
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!contact.confirmed) {
                Text(
                    text = stringResource(R.string.contact_unconfirmed_short),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (phone != null) {
            FilledIconButton(
                onClick = { actions.onCall(phone.number) },
                modifier = Modifier.size(56.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(
                    painterResource(R.drawable.ic_call),
                    contentDescription = stringResource(R.string.contacts_call, name),
                )
            }
        } else {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}
