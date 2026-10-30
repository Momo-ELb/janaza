package be.mazipro.janaza.shared.ui.step

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import be.mazipro.janaza.shared.domain.journey.Moment
import be.mazipro.janaza.shared.resources.Res
import be.mazipro.janaza.shared.resources.moment_after
import be.mazipro.janaza.shared.resources.moment_now
import be.mazipro.janaza.shared.resources.moment_within_24h
import be.mazipro.janaza.shared.resources.moment_within_72h
import be.mazipro.janaza.shared.resources.step_call_now
import be.mazipro.janaza.shared.resources.step_call_now_description
import be.mazipro.janaza.shared.resources.step_documents_label
import be.mazipro.janaza.shared.resources.step_where_label
import be.mazipro.janaza.shared.resources.step_who_label
import be.mazipro.janaza.shared.ui.i18n.Bidi
import be.mazipro.janaza.shared.ui.i18n.uiText
import be.mazipro.janaza.shared.ui.theme.JanazaDimens
import org.jetbrains.compose.resources.StringResource

/** One step of the checklist, as shown on its card (A2, A5). Texts are already in the reader's language. */
data class StepCardUi(
    val moment: Moment,
    val title: String,
    val who: String,
    val where: String,
    val documents: List<String>,
    val contactName: String,
    val contactHours: String,
    /** Number to dial, in international format. Always displayed left to right (ADR 0008, point 6). */
    val phoneNumber: String,
)

/** Test tags of the step card (Compose UI tests). */
object StepTags {
    const val CALL_BUTTON = "step-call-button"
    const val PHONE_NUMBER = "step-phone-number"
}

/**
 * Card of one checklist step: when, what, whom to call with a "call now" button of 56 dp at least that fills the
 * width (A5, N2), then who does it, where, and which documents. Start/end only: the card mirrors in RTL (N3).
 */
@Composable
fun StepCard(
    step: StepCardUi,
    onCall: (phoneNumber: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(JanazaDimens.BorderWidth, colors.outline),
    ) {
        Column(
            modifier = Modifier.padding(JanazaDimens.SpaceM),
            verticalArrangement = Arrangement.spacedBy(JanazaDimens.SpaceM),
        ) {
            MomentChip(momentLabel(step.moment))
            Text(
                text = step.title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            // Who to call comes first (persona Samira: "qui appeler maintenant"), the details after.
            Column(verticalArrangement = Arrangement.spacedBy(JanazaDimens.SpaceXs)) {
                Text(text = step.contactName, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = step.contactHours,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            CallButton(contactName = step.contactName, phoneNumber = step.phoneNumber, onCall = onCall)
            HorizontalDivider(color = colors.outline)
            DetailRow(icon = Icons.Filled.Person, label = uiText(Res.string.step_who_label)) {
                DetailValue(step.who)
            }
            DetailRow(icon = Icons.Filled.LocationOn, label = uiText(Res.string.step_where_label)) {
                DetailValue(step.where)
            }
            DetailRow(icon = Icons.AutoMirrored.Filled.List, label = uiText(Res.string.step_documents_label)) {
                step.documents.forEach { document -> BulletItem(document) }
            }
        }
    }
}

@Composable
private fun MomentChip(label: StringResource) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = uiText(label),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = JanazaDimens.SpaceS, vertical = JanazaDimens.SpaceXs),
        )
    }
}

@Composable
private fun DetailRow(
    icon: ImageVector,
    label: String,
    content: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(JanazaDimens.IconSize),
        )
        Spacer(Modifier.size(JanazaDimens.SpaceM))
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(JanazaDimens.SpaceXs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

@Composable
private fun DetailValue(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun BulletItem(text: String) {
    Row {
        Text(text = "•", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.size(JanazaDimens.SpaceS))
        Text(text = text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun CallButton(
    contactName: String,
    phoneNumber: String,
    onCall: (String) -> Unit,
) {
    val description = uiText(Res.string.step_call_now_description, contactName, Bidi.ltr(phoneNumber))
    Button(
        onClick = { onCall(phoneNumber) },
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = JanazaDimens.CallButtonMinHeight)
                .testTag(StepTags.CALL_BUTTON)
                // TalkBack reads who is called and the number, isolated left to right.
                .semantics { contentDescription = description },
    ) {
        Icon(imageVector = Icons.Filled.Phone, contentDescription = null)
        Spacer(Modifier.size(JanazaDimens.SpaceS))
        // weight(fill = false): the label wraps at 200 % instead of pushing the phone icon out.
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f, fill = false)) {
            Text(text = uiText(Res.string.step_call_now), style = MaterialTheme.typography.labelLarge)
            PhoneNumberText(phoneNumber = phoneNumber, modifier = Modifier.testTag(StepTags.PHONE_NUMBER))
        }
    }
}

/** A phone number reads left to right in every language and layout direction (ADR 0008, point 6). */
@Composable
fun PhoneNumberText(
    phoneNumber: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = phoneNumber,
        style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
        modifier = modifier,
    )
}

private fun momentLabel(moment: Moment): StringResource =
    when (moment) {
        Moment.NOW -> Res.string.moment_now
        Moment.WITHIN_24H -> Res.string.moment_within_24h
        Moment.WITHIN_72H -> Res.string.moment_within_72h
        Moment.AFTER -> Res.string.moment_after
    }
