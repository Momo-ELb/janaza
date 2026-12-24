package be.janaza.app.ui.contacts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.janaza.app.R
import be.janaza.app.domain.PhoneNumbers
import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.Source
import be.janaza.app.ui.common.label
import be.janaza.app.ui.common.longDate
import be.janaza.app.ui.common.text
import be.janaza.app.ui.components.BackRow
import be.janaza.app.ui.components.BigButton
import be.janaza.app.ui.components.ButtonLook
import be.janaza.app.ui.components.NoticeCard
import be.janaza.app.ui.components.ReadableWidth
import be.janaza.app.ui.components.SectionTitle
import be.janaza.app.ui.step.SourceLink

class ContactActions(
    val onBack: () -> Unit,
    val onCall: (String) -> Unit,
    val onRoute: (String) -> Unit,
    val onEmail: (String) -> Unit,
    val onWebsite: (String) -> Unit,
)

@Composable
fun ContactScreen(
    state: ContactUiState,
    actions: ContactActions,
    modifier: Modifier = Modifier,
) {
    val contact = state.contact ?: return
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BackRow(onBack = actions.onBack, label = stringResource(contact.category.label))
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .widthIn(max = ReadableWidth)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = contact.name.text(),
                modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            contact.note?.let {
                Text(
                    text = it.text(),
                    modifier = Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            if (!contact.confirmed) NoticeCard(stringResource(R.string.contact_unconfirmed))
            PhoneButtons(contact, actions.onCall)
            AddressBlock(contact, actions)
            contact.email?.let { email ->
                BigButton(
                    text = stringResource(R.string.contact_email),
                    onClick = { actions.onEmail(email) },
                    icon = R.drawable.ic_mail,
                    look = ButtonLook.SOFT,
                )
            }
            contact.website?.let { website ->
                BigButton(
                    text = stringResource(R.string.contact_website),
                    onClick = { actions.onWebsite(website) },
                    icon = R.drawable.ic_open_in_new,
                    look = ButtonLook.SOFT,
                )
            }
            ContactOrigin(state, actions.onWebsite)
        }
    }
}

@Composable
private fun PhoneButtons(
    contact: Contact,
    onCall: (String) -> Unit,
) {
    if (contact.phones.isEmpty()) {
        Text(
            text = stringResource(R.string.contact_no_phone),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    contact.phones.forEachIndexed { index, phone ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            phone.label?.let {
                Text(
                    text = it.text(),
                    modifier = Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            BigButton(
                text = stringResource(R.string.contact_call_number, PhoneNumbers.format(phone.number)),
                onClick = { onCall(phone.number) },
                icon = R.drawable.ic_call,
                look = if (index == 0) ButtonLook.FILLED else ButtonLook.OUTLINED,
            )
        }
    }
}

/** Sans adresse connue, la carte cherche le nom et la ville. */
@Composable
private fun AddressBlock(
    contact: Contact,
    actions: ContactActions,
) {
    if (contact.address == null && contact.city.isEmpty()) return
    val name = contact.name.text()
    val address = contact.address
    if (address != null) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = stringResource(R.string.contact_address),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(address, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
        }
    }
    BigButton(
        text = stringResource(R.string.contact_route),
        onClick = { actions.onRoute(address ?: "$name, ${contact.city}") },
        icon = R.drawable.ic_location_on,
        look = ButtonLook.SOFT,
    )
}

@Composable
private fun ContactOrigin(
    state: ContactUiState,
    onWebsite: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 8.dp)) {
        SectionTitle(stringResource(R.string.step_sources))
        val open: (Source) -> Unit = { onWebsite(it.url) }
        state.sources.forEach { SourceLink(it, open) }
        state.verifiedOn?.let {
            Text(
                text = stringResource(R.string.verified_on, longDate(it)),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
