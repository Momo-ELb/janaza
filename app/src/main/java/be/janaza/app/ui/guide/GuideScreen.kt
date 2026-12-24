package be.janaza.app.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.janaza.app.R
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.model.PersonalStep
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.Situation
import be.janaza.app.ui.common.icon
import be.janaza.app.ui.common.label
import be.janaza.app.ui.common.longDate
import be.janaza.app.ui.common.summary
import be.janaza.app.ui.common.text
import be.janaza.app.ui.components.BigButton
import be.janaza.app.ui.components.ButtonLook
import be.janaza.app.ui.components.NoticeCard
import be.janaza.app.ui.components.ReadableWidth
import be.janaza.app.ui.components.SectionTitle
import be.janaza.app.ui.theme.LocalHeroColors

const val GUIDE_LIST = "guide_list"

private const val LARGE_TEXT = 1.5f

class GuideActions(
    val onEditSituation: () -> Unit,
    val onSettings: () -> Unit,
    val onOpenStep: (String) -> Unit,
    val onAction: (GuideAction) -> Unit,
    val onShare: () -> Unit,
)

/** L'étape en cours d'abord, avec son bouton ; puis tout le chemin, dans l'ordre. */
@Composable
fun GuideScreen(
    state: GuideUiState,
    actions: GuideActions,
    modifier: Modifier = Modifier,
) {
    val guide = state.guide ?: return
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = ReadableWidth).fillMaxSize().testTag(GUIDE_LIST),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            item(key = "header") { GuideHeader(guide.situation, actions) }
            if (state.informationIsOld) {
                item(key = "old") {
                    NoticeCard(
                        text = stringResource(R.string.guide_old, longDate(guide.verifiedOn)),
                        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
                    )
                }
            }
            item(key = "now") { NowCard(guide.next, actions, Modifier.padding(horizontal = 16.dp)) }
            guide.phases.forEach { (phase, steps) ->
                item(key = phase.name) {
                    SectionTitle(
                        text = stringResource(phase.label),
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 10.dp),
                    )
                }
                items(steps, key = { it.id }) { step ->
                    TimelineRow(
                        step = step,
                        isNext = step.id == guide.next?.id,
                        isLast = step.id == steps.last().id,
                        onClick = { actions.onOpenStep(step.id) },
                    )
                }
            }
            item(key = "end") { GuideEnd(guide, actions) }
        }
    }
}

@Composable
private fun GuideHeader(
    situation: Situation,
    actions: GuideActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text =
                    stringResource(
                        R.string.situation_place_region,
                        stringResource(situation.place.label),
                        stringResource(situation.region.label),
                    ),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource(situation.burial.summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HeaderIcon(R.drawable.ic_edit, stringResource(R.string.situation_edit), actions.onEditSituation)
        HeaderIcon(R.drawable.ic_tune, stringResource(R.string.settings), actions.onSettings)
    }
}

@Composable
private fun HeaderIcon(
    icon: Int,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(painterResource(icon), contentDescription = description, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun NowCard(
    next: PersonalStep?,
    actions: GuideActions,
    modifier: Modifier = Modifier,
) {
    val hero = LocalHeroColors.current
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.extraLarge)
                .background(hero.container)
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (next == null) {
            HeroTitle(stringResource(R.string.guide_all_done_title), hero.content)
            Text(
                text = stringResource(R.string.guide_all_done_text),
                style = MaterialTheme.typography.bodyLarge,
                color = hero.muted,
            )
        } else {
            Text(
                text = stringResource(if (next.phase == Phase.NOW) R.string.guide_now else R.string.guide_next),
                style = MaterialTheme.typography.labelSmall,
                color = hero.accent,
            )
            HeroTitle(next.title.text(), hero.content)
            // Texte très agrandi : l'explication reste dans l'étape, pour que le bouton d'appel soit visible sans défiler.
            if (LocalDensity.current.fontScale < LARGE_TEXT) {
                Text(text = next.summary.text(), style = MaterialTheme.typography.bodyLarge, color = hero.muted)
            }
            next.actions.firstOrNull()?.let { action ->
                BigButton(
                    text = action.label(),
                    onClick = { actions.onAction(action) },
                    icon = action.icon,
                    look = ButtonLook.HERO,
                )
            }
            TextButton(
                onClick = { actions.onOpenStep(next.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = hero.content),
            ) {
                Text(stringResource(R.string.guide_see_how), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun HeroTitle(
    text: String,
    color: Color,
) {
    Text(
        text = text,
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineMedium,
        color = color,
    )
}

@Composable
private fun TimelineRow(
    step: PersonalStep,
    isNext: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val state = stringResource(if (step.done) R.string.step_state_done else R.string.step_state_todo)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .semantics(mergeDescendants = true) { stateDescription = state }
                .padding(horizontal = 20.dp)
                .heightIn(min = 68.dp)
                .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Rail(step.done, isNext, isLast)
        Column(Modifier.weight(1f).padding(top = 2.dp, bottom = 16.dp)) {
            Text(
                text = step.title.text(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            stepNote(step)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.padding(top = 4.dp),
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

/** Une seule ligne sous le titre : qui s'en occupe, sinon ce qu'il faut préparer. */
@Composable
private fun stepNote(step: PersonalStep): String? =
    when {
        step.assignee != null -> stringResource(R.string.step_assigned, step.assignee)
        step.done -> stringResource(R.string.step_state_done)
        step.documentsToGather > 0 ->
            pluralStringResource(R.plurals.documents_to_gather, step.documentsToGather, step.documentsToGather)
        else -> null
    }

/** Le fil des étapes : plein quand c'est fait, couleur d'aube pour la suivante. */
@Composable
private fun Rail(
    done: Boolean,
    isNext: Boolean,
    isLast: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.width(28.dp).fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val fill =
            when {
                done -> colors.primary
                isNext -> colors.tertiary
                else -> Color.Transparent
            }
        Box(
            modifier =
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .border(3.dp, if (done || isNext) colors.primary else colors.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.onPrimary,
                )
            }
        }
        if (!isLast) {
            Box(Modifier.width(3.dp).weight(1f).background(colors.outlineVariant))
        }
    }
}

@Composable
private fun GuideEnd(
    guide: PersonalGuide,
    actions: GuideActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BigButton(
            text = stringResource(R.string.guide_share),
            onClick = actions.onShare,
            icon = R.drawable.ic_share,
            look = ButtonLook.SOFT,
        )
        Text(
            text =
                stringResource(R.string.guide_rites) + "\n" +
                    stringResource(R.string.verified_on, longDate(guide.verifiedOn)),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
