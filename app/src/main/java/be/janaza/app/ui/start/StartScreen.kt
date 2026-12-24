package be.janaza.app.ui.start

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.janaza.app.R
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.Region
import be.janaza.app.ui.common.AppLanguage
import be.janaza.app.ui.common.contentLanguage
import be.janaza.app.ui.common.label
import be.janaza.app.ui.common.note
import be.janaza.app.ui.components.BigButton
import be.janaza.app.ui.components.ButtonLook
import be.janaza.app.ui.components.ChoiceCard
import be.janaza.app.ui.components.ReadableWidth

private const val TRANSITION_MILLIS = 220

class StartActions(
    val onPlace: (DeathPlace) -> Unit,
    val onRegion: (Region) -> Unit,
    val onBurial: (BurialPlan) -> Unit,
    val onBack: () -> Unit,
    val onCallFirst: () -> Unit,
    val onLanguage: (AppLanguage) -> Unit,
)

/** Une question par écran : une personne sous le choc n'a qu'une chose à lire. */
@Composable
fun StartScreen(
    state: StartUiState,
    actions: StartActions,
    modifier: Modifier = Modifier,
) {
    val canGoBack = state.editing || state.question != StartQuestion.PLACE
    BackHandler(enabled = canGoBack, onBack = actions.onBack)
    val scroll = rememberScrollState()
    LaunchedEffect(state.question) { scroll.scrollTo(0) }
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        StartHeader(state.question, canGoBack, actions)
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .widthIn(max = ReadableWidth)
                    .verticalScroll(scroll),
        ) {
            AnimatedContent(
                targetState = state.question,
                transitionSpec = {
                    val direction = if (targetState > initialState) SlideDirection.Start else SlideDirection.End
                    val timing = tween<Float>(TRANSITION_MILLIS)
                    (slideIntoContainer(direction, tween(TRANSITION_MILLIS)) { it / 4 } + fadeIn(timing)) togetherWith
                        (slideOutOfContainer(direction, tween(TRANSITION_MILLIS)) { it / 4 } + fadeOut(timing))
                },
                label = "question",
            ) { question ->
                Question(question, state, actions)
            }
        }
        BigButton(
            text = stringResource(R.string.start_call_first),
            onClick = actions.onCallFirst,
            modifier = Modifier.widthIn(max = ReadableWidth).padding(16.dp),
            icon = R.drawable.ic_call,
            look = ButtonLook.SOFT,
        )
    }
}

@Composable
private fun StartHeader(
    question: StartQuestion,
    canGoBack: Boolean,
    actions: StartActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoBack) {
            IconButton(onClick = actions.onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.back),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            text = stringResource(R.string.start_progress, question.ordinal + 1, StartQuestion.entries.size),
            modifier = Modifier.weight(1f).padding(start = if (canGoBack) 0.dp else 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LanguageMenu(actions.onLanguage)
    }
}

@Composable
private fun LanguageMenu(onLanguage: (AppLanguage) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = AppLanguage.of(contentLanguage())
    val description = stringResource(R.string.change_language)
    Box {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$description, ${current.label}" },
        ) {
            Icon(painterResource(R.drawable.ic_language), contentDescription = null)
            Text(
                text = current.label,
                modifier = Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AppLanguage.entries.forEach { language ->
                DropdownMenuItem(
                    text = { Text(language.label, style = MaterialTheme.typography.titleMedium) },
                    onClick = {
                        open = false
                        onLanguage(language)
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                )
            }
        }
    }
}

private class Choice(
    @param:StringRes val title: Int,
    @param:StringRes val note: Int?,
    val selected: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun Question(
    question: StartQuestion,
    state: StartUiState,
    actions: StartActions,
) {
    val (title, note) =
        when (question) {
            StartQuestion.PLACE -> R.string.start_place_title to null
            StartQuestion.REGION -> R.string.start_region_title to R.string.start_region_note
            StartQuestion.BURIAL -> R.string.start_burial_title to R.string.start_burial_note
        }
    val choices =
        when (question) {
            StartQuestion.PLACE ->
                DeathPlace.entries.map { Choice(it.label, it.note, it == state.place) { actions.onPlace(it) } }
            StartQuestion.REGION ->
                Region.entries.map { Choice(it.label, null, it == state.region) { actions.onRegion(it) } }
            StartQuestion.BURIAL ->
                BurialPlan.entries.map { Choice(it.label, null, it == state.burial) { actions.onBurial(it) } }
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (question == StartQuestion.PLACE && !state.editing) {
            Text(
                text = stringResource(R.string.start_intro),
                modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 20.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(title),
            modifier =
                Modifier.padding(horizontal = 4.dp).semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (note != null) {
            Text(
                text = stringResource(note),
                modifier = Modifier.padding(horizontal = 4.dp).padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(
            modifier = Modifier.padding(top = 24.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            choices.forEach { choice ->
                ChoiceCard(
                    title = stringResource(choice.title),
                    selected = choice.selected,
                    onClick = choice.onClick,
                    note = choice.note?.let { stringResource(it) },
                )
            }
        }
    }
}
