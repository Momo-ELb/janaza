package be.janaza.app.ui.navigation

import be.janaza.app.ui.start.StartQuestion
import kotlinx.serialization.Serializable

/** Les trois questions. En modification, on peut ouvrir directement une question ([StartQuestion.name]). */
@Serializable
data class StartRoute(
    val editing: Boolean = false,
    val question: String? = null,
)

@Serializable
data object GuideRoute

@Serializable
data object DocumentsRoute

/** Onglet Contacts, ou même liste ouverte depuis une étape (`pushed`) avec un bouton de retour. */
@Serializable
data class ContactsRoute(
    val category: String? = null,
    val country: String? = null,
    val pushed: Boolean = false,
)

@Serializable
data class StepRoute(
    val stepId: String,
)

@Serializable
data class ContactRoute(
    val contactId: String,
)

@Serializable
data object SettingsRoute

@Serializable
data object NeutralityRoute

@Serializable
data object PrivacyRoute
