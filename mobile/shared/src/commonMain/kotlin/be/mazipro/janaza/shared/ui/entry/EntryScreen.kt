package be.mazipro.janaza.shared.ui.entry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.mazipro.janaza.shared.domain.journey.Destination
import be.mazipro.janaza.shared.domain.journey.JourneyAnswers
import be.mazipro.janaza.shared.domain.journey.PlaceOfDeath
import be.mazipro.janaza.shared.domain.journey.Region
import be.mazipro.janaza.shared.resources.Res
import be.mazipro.janaza.shared.resources.destination_burial_belgium
import be.mazipro.janaza.shared.resources.destination_other
import be.mazipro.janaza.shared.resources.destination_repatriation_morocco
import be.mazipro.janaza.shared.resources.destination_repatriation_turkey
import be.mazipro.janaza.shared.resources.destination_undecided
import be.mazipro.janaza.shared.resources.entry_continue
import be.mazipro.janaza.shared.resources.entry_continue_hint
import be.mazipro.janaza.shared.resources.entry_destination_hint
import be.mazipro.janaza.shared.resources.entry_intro
import be.mazipro.janaza.shared.resources.entry_place_label
import be.mazipro.janaza.shared.resources.entry_question_destination
import be.mazipro.janaza.shared.resources.entry_question_place
import be.mazipro.janaza.shared.resources.entry_region_label
import be.mazipro.janaza.shared.resources.entry_title
import be.mazipro.janaza.shared.resources.place_home
import be.mazipro.janaza.shared.resources.place_hospital
import be.mazipro.janaza.shared.resources.region_brussels
import be.mazipro.janaza.shared.resources.region_flanders
import be.mazipro.janaza.shared.resources.region_wallonia
import be.mazipro.janaza.shared.ui.i18n.uiText
import be.mazipro.janaza.shared.ui.theme.JanazaDimens
import org.jetbrains.compose.resources.StringResource
import org.koin.compose.viewmodel.koinViewModel

/** Test tag of the button that leads to the steps (Compose UI tests). */
const val ENTRY_CONTINUE_TAG = "entry-continue"

/** Entry screen bound to its [EntryViewModel] (from Koin). */
@Composable
fun EntryRoute(
    onContinue: (JourneyAnswers) -> Unit,
    viewModel: EntryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    EntryScreen(state = state, onIntent = viewModel::onIntent, onContinue = onContinue)
}

/**
 * A1: two questions, then the steps. The answers are large rows that fill the width; the button that leads on stays
 * at the bottom, in reach of the thumb (one-hand use, N2). Start/end only: the layout mirrors in RTL (N3).
 */
@Composable
fun EntryScreen(
    state: EntryState,
    onIntent: (EntryIntent) -> Unit,
    onContinue: (JourneyAnswers) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { ContinueBar(answers = state.answers, onContinue = onContinue) },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = JanazaDimens.ScreenGutter, vertical = JanazaDimens.SpaceL),
            verticalArrangement = Arrangement.spacedBy(JanazaDimens.SpaceM),
        ) {
            Text(
                text = uiText(Res.string.entry_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = uiText(Res.string.entry_intro),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )

            QuestionTitle(uiText(Res.string.entry_question_place))
            GroupLabel(uiText(Res.string.entry_region_label))
            OptionGroup(
                options = Region.entries,
                selected = state.region,
                label = ::regionLabel,
                onSelect = { onIntent(EntryIntent.ChooseRegion(it)) },
            )
            GroupLabel(uiText(Res.string.entry_place_label))
            OptionGroup(
                options = PlaceOfDeath.entries,
                selected = state.placeOfDeath,
                label = ::placeLabel,
                onSelect = { onIntent(EntryIntent.ChoosePlace(it)) },
            )

            QuestionTitle(uiText(Res.string.entry_question_destination))
            OptionGroup(
                options = Destination.entries,
                selected = state.destination,
                label = ::destinationLabel,
                onSelect = { onIntent(EntryIntent.ChooseDestination(it)) },
            )
            Text(
                text = uiText(Res.string.entry_destination_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

@Composable
private fun QuestionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
        modifier =
            Modifier
                .padding(top = JanazaDimens.SpaceM)
                .semantics { heading() },
    )
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

/** Single-choice group: radio semantics for TalkBack, the whole row is the touch target. */
@Composable
private fun <T> OptionGroup(
    options: List<T>,
    selected: T?,
    label: (T) -> StringResource,
    onSelect: (T) -> Unit,
) {
    Column(
        modifier = Modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(JanazaDimens.SpaceS),
    ) {
        options.forEach { option ->
            OptionRow(
                text = uiText(label(option)),
                selected = option == selected,
                onClick = { onSelect(option) },
            )
        }
    }
}

@Composable
private fun OptionRow(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer else colors.surface,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border =
            if (selected) {
                BorderStroke(JanazaDimens.SelectedBorderWidth, colors.primary)
            } else {
                BorderStroke(JanazaDimens.BorderWidth, colors.outline)
            },
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = JanazaDimens.OptionMinHeight)
                .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = JanazaDimens.SpaceS, vertical = JanazaDimens.SpaceS),
        ) {
            // onClick = null: the row handles the click and carries the semantics.
            RadioButton(selected = selected, onClick = null, modifier = Modifier.size(JanazaDimens.MinTouchTarget))
            Spacer(Modifier.size(JanazaDimens.SpaceS))
            Text(text = text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun ContinueBar(
    answers: JourneyAnswers?,
    onContinue: (JourneyAnswers) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = JanazaDimens.ScreenGutter, vertical = JanazaDimens.SpaceM),
            verticalArrangement = Arrangement.spacedBy(JanazaDimens.SpaceS),
        ) {
            if (answers == null) {
                Text(
                    text = uiText(Res.string.entry_continue_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Button(
                onClick = { answers?.let(onContinue) },
                enabled = answers != null,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = JanazaDimens.CallButtonMinHeight)
                        .testTag(ENTRY_CONTINUE_TAG),
            ) {
                // weight(fill = false): a long label (200 %, longer languages) wraps instead of pushing the arrow out.
                Text(
                    text = uiText(Res.string.entry_continue),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.size(JanazaDimens.SpaceS))
                // AutoMirrored: points to the end of the line, to the left in RTL (N3).
                Icon(imageVector = Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        }
    }
}

private fun regionLabel(region: Region): StringResource =
    when (region) {
        Region.BRUSSELS -> Res.string.region_brussels
        Region.FLANDERS -> Res.string.region_flanders
        Region.WALLONIA -> Res.string.region_wallonia
    }

private fun placeLabel(place: PlaceOfDeath): StringResource =
    when (place) {
        PlaceOfDeath.HOSPITAL -> Res.string.place_hospital
        PlaceOfDeath.HOME -> Res.string.place_home
    }

private fun destinationLabel(destination: Destination): StringResource =
    when (destination) {
        Destination.BURIAL_BELGIUM -> Res.string.destination_burial_belgium
        Destination.REPATRIATION_MOROCCO -> Res.string.destination_repatriation_morocco
        Destination.REPATRIATION_TURKEY -> Res.string.destination_repatriation_turkey
        Destination.OTHER -> Res.string.destination_other
        Destination.UNDECIDED -> Res.string.destination_undecided
    }
