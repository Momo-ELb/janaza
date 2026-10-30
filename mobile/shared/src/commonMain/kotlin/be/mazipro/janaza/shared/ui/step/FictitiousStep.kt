package be.mazipro.janaza.shared.ui.step

import androidx.compose.runtime.Composable
import be.mazipro.janaza.shared.domain.journey.Moment
import be.mazipro.janaza.shared.resources.Res
import be.mazipro.janaza.shared.resources.sample_step_contact
import be.mazipro.janaza.shared.resources.sample_step_document_1
import be.mazipro.janaza.shared.resources.sample_step_document_2
import be.mazipro.janaza.shared.resources.sample_step_hours
import be.mazipro.janaza.shared.resources.sample_step_title
import be.mazipro.janaza.shared.resources.sample_step_where
import be.mazipro.janaza.shared.resources.sample_step_who
import be.mazipro.janaza.shared.ui.i18n.uiText

/**
 * Number of the fictitious step. Belgian subscriber numbers never start with 0, so it is not assigned; the app only
 * opens the dialer with it (ACTION_DIAL), it never places a call.
 */
const val FICTITIOUS_PHONE_NUMBER = "+32 2 000 00 00"

/**
 * Fictitious step of the M3-02 spike: no real rule, texts from the resources (CLAUDE.md, fictitious data only).
 * Replaced by the checklists of /content when they reach the app.
 */
@Composable
fun fictitiousStep(): StepCardUi =
    StepCardUi(
        moment = Moment.NOW,
        title = uiText(Res.string.sample_step_title),
        who = uiText(Res.string.sample_step_who),
        where = uiText(Res.string.sample_step_where),
        documents = listOf(uiText(Res.string.sample_step_document_1), uiText(Res.string.sample_step_document_2)),
        contactName = uiText(Res.string.sample_step_contact),
        contactHours = uiText(Res.string.sample_step_hours),
        phoneNumber = FICTITIOUS_PHONE_NUMBER,
    )
