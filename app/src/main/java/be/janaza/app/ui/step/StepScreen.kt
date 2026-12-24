package be.janaza.app.ui.step

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import be.janaza.app.R
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.LocalizedText
import be.janaza.app.domain.model.PersonalStep
import be.janaza.app.domain.model.Source
import be.janaza.app.ui.common.icon
import be.janaza.app.ui.common.label
import be.janaza.app.ui.common.longDate
import be.janaza.app.ui.common.text
import be.janaza.app.ui.components.BackRow
import be.janaza.app.ui.components.BigButton
import be.janaza.app.ui.components.ButtonLook
import be.janaza.app.ui.components.DocumentRows
import be.janaza.app.ui.components.ReadableWidth
import be.janaza.app.ui.components.SectionCard
import be.janaza.app.ui.components.SectionTitle
import be.janaza.app.ui.components.SelectChip
import java.time.LocalDate

/** Un prénom suffit : l'app ne demande jamais de nom de famille. */
private const val MAX_NAME_LENGTH = 30

class StepActions(
    val onBack: () -> Unit,
    val onAction: (GuideAction) -> Unit,
    val onDone: (Boolean) -> Unit,
    val onDocument: (String, Boolean) -> Unit,
    val onAssign: (String?) -> Unit,
    val onSource: (Source) -> Unit,
)

@Composable
fun StepScreen(
    state: StepUiState,
    actions: StepActions,
    modifier: Modifier = Modifier,
) {
    val step = state.step ?: return
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BackRow(onBack = actions.onBack, label = stringResource(step.phase.label))
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .widthIn(max = ReadableWidth)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            StepIntroduction(step, actions.onAction)
            HowTo(step.howTo)
            if (step.documents.isNotEmpty()) {
                SectionCard(stringResource(R.string.step_documents), Modifier.padding(horizontal = 16.dp)) {
                    DocumentRows(step.documents, actions.onDocument)
                }
            }
            GoodToKnow(step.goodToKnow)
            WhoSection(step.assignee, state.names, actions.onAssign)
            Origin(step, state.verifiedOn, actions.onSource)
        }
        DoneBar(step.done, actions.onDone)
    }
}

@Composable
private fun StepIntroduction(
    step: PersonalStep,
    onAction: (GuideAction) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = step.title.text(),
            modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = step.summary.text(),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        step.actions.forEachIndexed { index, action ->
            BigButton(
                text = action.label(),
                onClick = { onAction(action) },
                icon = action.icon,
                look = if (index == 0) ButtonLook.FILLED else ButtonLook.SOFT,
            )
        }
    }
}

@Composable
private fun HowTo(lines: List<LocalizedText>) {
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionTitle(stringResource(R.string.step_how_to))
        lines.forEachIndexed { index, line ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .sizeIn(minWidth = 32.dp, minHeight = 32.dp)
                            // L'ordre de lecture suffit à TalkBack.
                            .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = (index + 1).toString(),
                        modifier = Modifier.padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text(
                    text = line.text(),
                    modifier = Modifier.weight(1f).padding(top = 2.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@Composable
private fun GoodToKnow(lines: List<LocalizedText>) {
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.step_good_to_know))
        lines.forEach {
            Text(
                text = it.text(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhoSection(
    assignee: String?,
    names: List<String>,
    onAssign: (String?) -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.step_who))
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SelectChip(stringResource(R.string.step_nobody), assignee == null, { onAssign(null) })
            names.forEach { name -> SelectChip(name, name == assignee, { onAssign(name) }) }
            Row(
                modifier =
                    Modifier
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(role = Role.Button) { adding = true }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_person_add),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.step_add_name),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            text = stringResource(R.string.step_who_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (adding) {
        NameDialog(
            onDismiss = { adding = false },
            onSave = {
                adding = false
                onAssign(it)
            },
        )
    }
}

@Composable
private fun NameDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val save = { if (name.isNotBlank()) onSave(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.step_who)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME_LENGTH) },
                label = { Text(stringResource(R.string.step_name_label)) },
                supportingText = { Text(stringResource(R.string.step_who_note)) },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
        },
        confirmButton = {
            TextButton(onClick = save, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** D'où vient l'information : un lien par source, ou l'aveu qu'il s'agit d'un simple conseil. */
@Composable
private fun Origin(
    step: PersonalStep,
    verifiedOn: LocalDate?,
    onSource: (Source) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        if (step.practicalAdvice) {
            Text(
                text = stringResource(R.string.step_practical_advice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (step.sources.isNotEmpty()) {
            SectionTitle(stringResource(R.string.step_sources))
            step.sources.forEach { SourceLink(it, onSource) }
        }
        if (verifiedOn != null) {
            Text(
                text = stringResource(R.string.verified_on, longDate(verifiedOn)),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SourceLink(
    source: Source,
    onSource: (Source) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onSource(source) }.heightIn(min = 48.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = source.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        )
    }
}

@Composable
private fun DoneBar(
    done: Boolean,
    onDone: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        BigButton(
            text = stringResource(if (done) R.string.step_mark_todo else R.string.step_mark_done),
            onClick = { onDone(!done) },
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = ReadableWidth).padding(16.dp),
            icon = if (done) null else R.drawable.ic_check,
            look = if (done) ButtonLook.SOFT else ButtonLook.OUTLINED,
        )
    }
}
