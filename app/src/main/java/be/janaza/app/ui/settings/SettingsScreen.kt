package be.janaza.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.janaza.app.BuildConfig
import be.janaza.app.R
import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.Source
import be.janaza.app.domain.model.ThemeMode
import be.janaza.app.ui.common.AppLanguage
import be.janaza.app.ui.common.contentLanguage
import be.janaza.app.ui.common.label
import be.janaza.app.ui.components.BackRow
import be.janaza.app.ui.components.BigButton
import be.janaza.app.ui.components.ButtonLook
import be.janaza.app.ui.components.ReadableWidth
import be.janaza.app.ui.components.SectionTitle
import be.janaza.app.ui.components.SelectChip
import be.janaza.app.ui.step.SourceLink

class SettingsActions(
    val onBack: () -> Unit,
    val onLanguage: (AppLanguage) -> Unit,
    val onTheme: (ThemeMode) -> Unit,
    val onCrashReports: (Boolean) -> Unit,
    val onNeutrality: () -> Unit,
    val onPrivacy: () -> Unit,
    val onErase: () -> Unit,
)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    crashReportsAvailable: Boolean,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    var confirmErase by rememberSaveable { mutableStateOf(false) }
    PageWithBack(stringResource(R.string.settings), actions.onBack, modifier) {
        val current = AppLanguage.of(contentLanguage())
        ChoiceGroup(stringResource(R.string.settings_language)) {
            AppLanguage.entries.forEach { SelectChip(it.label, it == current, { actions.onLanguage(it) }) }
        }
        ChoiceGroup(stringResource(R.string.settings_theme)) {
            ThemeMode.entries.forEach {
                SelectChip(stringResource(it.label), it == settings.theme, { actions.onTheme(it) })
            }
        }
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(vertical = 4.dp)) {
                if (crashReportsAvailable) CrashReportsRow(settings.crashReports, actions.onCrashReports)
                LinkRow(stringResource(R.string.settings_neutrality), actions.onNeutrality)
                LinkRow(stringResource(R.string.settings_privacy), actions.onPrivacy)
            }
        }
        BigButton(
            text = stringResource(R.string.settings_erase),
            onClick = { confirmErase = true },
            look = ButtonLook.DANGER,
        )
        Text(
            text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (confirmErase) {
        EraseDialog(
            onDismiss = { confirmErase = false },
            onConfirm = {
                confirmErase = false
                actions.onErase()
            },
        )
    }
}

@Composable
fun NeutralityScreen(
    sources: List<Source>,
    onBack: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier = Modifier,
) {
    PageWithBack(stringResource(R.string.settings_neutrality), onBack, modifier) {
        Paragraph(stringResource(R.string.neutrality_independent))
        Paragraph(stringResource(R.string.neutrality_no_advice))
        Paragraph(stringResource(R.string.neutrality_rules_change))
        Column(Modifier.padding(horizontal = 4.dp)) {
            SectionTitle(stringResource(R.string.neutrality_sources))
            sources.forEach { SourceLink(it, onSource) }
        }
    }
}

@Composable
fun PrivacyScreen(
    crashReportsAvailable: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageWithBack(stringResource(R.string.settings_privacy), onBack, modifier) {
        Paragraph(stringResource(R.string.privacy_nothing))
        Paragraph(stringResource(R.string.privacy_local))
        Paragraph(stringResource(R.string.privacy_deceased))
        Paragraph(stringResource(R.string.privacy_share))
        if (crashReportsAvailable) Paragraph(stringResource(R.string.privacy_crash))
    }
}

@Composable
private fun PageWithBack(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BackRow(onBack = onBack)
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .widthIn(max = ReadableWidth)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Text(
                text = title,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            content()
        }
    }
}

@Composable
private fun Paragraph(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 4.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceGroup(
    title: String,
    choices: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = 4.dp))
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            choices()
        }
    }
}

@Composable
private fun CrashReportsRow(
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_crash_title), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.settings_crash_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
private fun LinkRow(
    text: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 64.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun EraseDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_erase_title)) },
        text = { Text(stringResource(R.string.settings_erase_text), style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.settings_erase_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
