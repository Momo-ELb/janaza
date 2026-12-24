package be.janaza.app.ui.navigation

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import be.janaza.app.R
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.NearbyPlace
import be.janaza.app.domain.usecase.ShareLabels
import be.janaza.app.ui.common.AppLanguage
import be.janaza.app.ui.common.ExternalActions
import be.janaza.app.ui.common.contentLanguage
import be.janaza.app.ui.common.query
import be.janaza.app.ui.components.BottomBar
import be.janaza.app.ui.components.Tab
import be.janaza.app.ui.contacts.ContactActions
import be.janaza.app.ui.contacts.ContactScreen
import be.janaza.app.ui.contacts.ContactViewModel
import be.janaza.app.ui.contacts.ContactsActions
import be.janaza.app.ui.contacts.ContactsScreen
import be.janaza.app.ui.contacts.ContactsViewModel
import be.janaza.app.ui.documents.DocumentsScreen
import be.janaza.app.ui.documents.DocumentsViewModel
import be.janaza.app.ui.guide.GuideActions
import be.janaza.app.ui.guide.GuideScreen
import be.janaza.app.ui.guide.GuideViewModel
import be.janaza.app.ui.settings.NeutralityScreen
import be.janaza.app.ui.settings.PrivacyScreen
import be.janaza.app.ui.settings.SettingsActions
import be.janaza.app.ui.settings.SettingsScreen
import be.janaza.app.ui.settings.SettingsViewModel
import be.janaza.app.ui.start.StartActions
import be.janaza.app.ui.start.StartQuestion
import be.janaza.app.ui.start.StartScreen
import be.janaza.app.ui.start.StartViewModel
import be.janaza.app.ui.step.StepActions
import be.janaza.app.ui.step.StepScreen
import be.janaza.app.ui.step.StepViewModel
import kotlinx.coroutines.launch

/** Ce que les écrans partagent pour sortir de l'app ou changer d'écran. */
private class Exits(
    val navController: NavController,
    val external: ExternalActions,
    val onGuideAction: (GuideAction) -> Unit,
    val onNearby: (NearbyPlace) -> Unit,
)

@Composable
fun JanazaNavHost(hasSituation: Boolean) {
    // Point de départ choisi une fois : répondre aux questions ne doit pas reconstruire la navigation.
    val startsWithGuide = rememberSaveable { hasSituation }
    val navController = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val exits = rememberExits(navController, snackbar)
    val currentEntry by navController.currentBackStackEntryAsState()
    val tab = currentEntry?.tab()
    Scaffold(
        bottomBar = { if (tab != null) BottomBar(selected = tab, onSelect = navController::openTab) },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = if (startsWithGuide) GuideRoute else StartRoute(),
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        ) {
            questionDestination(exits)
            guideDestination(exits)
            stepDestination(exits)
            documentsDestination()
            contactDestinations(exits)
            settingsDestinations(exits)
        }
    }
}

@Composable
private fun rememberExits(
    navController: NavController,
    snackbar: SnackbarHostState,
): Exits {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    return remember(context, resources, navController, snackbar, scope) {
        val external = ExternalActions(context) { problem -> scope.launch { snackbar.showSnackbar(problem) } }
        val onNearby: (NearbyPlace) -> Unit = { external.search(resources.getString(it.query)) }
        Exits(
            navController = navController,
            external = external,
            onNearby = onNearby,
            onGuideAction = { action ->
                when (action) {
                    is GuideAction.Call -> external.dial(action.number)
                    is GuideAction.Nearby -> onNearby(action.place)
                    is GuideAction.OpenWebsite -> external.web(action.source.url)
                    is GuideAction.OpenContacts ->
                        navController.navigate(ContactsRoute(action.category.name, action.country, pushed = true))
                    GuideAction.ChangeSituation ->
                        navController.navigate(StartRoute(editing = true, question = StartQuestion.BURIAL.name))
                }
            },
        )
    }
}

private fun NavBackStackEntry.tab(): Tab? =
    when {
        destination.hasRoute<GuideRoute>() -> Tab.GUIDE
        destination.hasRoute<DocumentsRoute>() -> Tab.DOCUMENTS
        destination.hasRoute<ContactsRoute>() && !toRoute<ContactsRoute>().pushed -> Tab.CONTACTS
        else -> null
    }

private fun NavController.openTab(tab: Tab) {
    val route: Any =
        when (tab) {
            Tab.GUIDE -> GuideRoute
            Tab.DOCUMENTS -> DocumentsRoute
            Tab.CONTACTS -> ContactsRoute()
        }
    navigate(route) {
        popUpTo<GuideRoute> { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Repart d'une pile vide : le retour ne ramène pas aux questions, ni à un guide effacé. */
private fun NavController.restartAt(route: Any) = navigate(route) { popUpTo(graph.id) { inclusive = true } }

private fun NavGraphBuilder.questionDestination(exits: Exits) {
    composable<StartRoute> {
        val viewModel = hiltViewModel<StartViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(state.finished) {
            if (state.finished) {
                if (state.editing) exits.navController.popBackStack() else exits.navController.restartAt(GuideRoute)
            }
        }
        StartScreen(
            state = state,
            actions =
                StartActions(
                    onPlace = viewModel::choosePlace,
                    onRegion = viewModel::chooseRegion,
                    onBurial = viewModel::chooseBurial,
                    onBack = { if (!viewModel.back()) exits.navController.popBackStack() },
                    onCallFirst = { exits.navController.navigate(ContactsRoute(pushed = true)) },
                    onLanguage = AppLanguage::select,
                ),
        )
    }
}

private fun NavGraphBuilder.guideDestination(exits: Exits) {
    composable<GuideRoute> {
        val viewModel = hiltViewModel<GuideViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val language = contentLanguage()
        val labels =
            ShareLabels(
                heading = stringResource(R.string.share_heading),
                done = stringResource(R.string.step_state_done),
                todo = stringResource(R.string.step_state_todo),
                footer = stringResource(R.string.share_footer),
            )
        GuideScreen(
            state = state,
            actions =
                GuideActions(
                    onEditSituation = { exits.navController.navigate(StartRoute(editing = true)) },
                    onSettings = { exits.navController.navigate(SettingsRoute) },
                    onOpenStep = { exits.navController.navigate(StepRoute(it)) },
                    onAction = exits.onGuideAction,
                    onShare = { viewModel.shareText(language, labels)?.let(exits.external::share) },
                ),
        )
    }
}

private fun NavGraphBuilder.stepDestination(exits: Exits) {
    composable<StepRoute> {
        val viewModel = hiltViewModel<StepViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(state.gone) { if (state.gone) exits.navController.popBackStack() }
        StepScreen(
            state = state,
            actions =
                StepActions(
                    onBack = { exits.navController.popBackStack() },
                    onAction = exits.onGuideAction,
                    onDone = viewModel::setDone,
                    onDocument = viewModel::setDocumentChecked,
                    onAssign = viewModel::assign,
                    onSource = { exits.external.web(it.url) },
                ),
        )
    }
}

private fun NavGraphBuilder.documentsDestination() {
    composable<DocumentsRoute> {
        val viewModel = hiltViewModel<DocumentsViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        DocumentsScreen(documents = state, onCheckedChange = viewModel::setChecked)
    }
}

private fun NavGraphBuilder.contactDestinations(exits: Exits) {
    composable<ContactsRoute> { entry ->
        val viewModel = hiltViewModel<ContactsViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val back: () -> Unit = { exits.navController.popBackStack() }
        ContactsScreen(
            state = state,
            actions =
                ContactsActions(
                    onBack = back.takeIf { entry.toRoute<ContactsRoute>().pushed },
                    onSearch = viewModel::search,
                    onCategory = viewModel::show,
                    onNearby = exits.onNearby,
                    onOpen = { exits.navController.navigate(ContactRoute(it)) },
                    onCall = exits.external::dial,
                ),
        )
    }
    composable<ContactRoute> {
        val viewModel = hiltViewModel<ContactViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        ContactScreen(
            state = state,
            actions =
                ContactActions(
                    onBack = { exits.navController.popBackStack() },
                    onCall = exits.external::dial,
                    onRoute = exits.external::search,
                    onEmail = exits.external::email,
                    onWebsite = exits.external::web,
                ),
        )
    }
}

private fun NavGraphBuilder.settingsDestinations(exits: Exits) {
    composable<SettingsRoute> {
        val viewModel = hiltViewModel<SettingsViewModel>()
        val settings by viewModel.settings.collectAsStateWithLifecycle()
        SettingsScreen(
            settings = settings,
            crashReportsAvailable = viewModel.crashReportsAvailable,
            actions =
                SettingsActions(
                    onBack = { exits.navController.popBackStack() },
                    onLanguage = AppLanguage::select,
                    onTheme = viewModel::setTheme,
                    onCrashReports = viewModel::setCrashReports,
                    onNeutrality = { exits.navController.navigate(NeutralityRoute) },
                    onPrivacy = { exits.navController.navigate(PrivacyRoute) },
                    onErase = { viewModel.eraseJourney { exits.navController.restartAt(StartRoute()) } },
                ),
        )
    }
    composable<NeutralityRoute> {
        val viewModel = hiltViewModel<SettingsViewModel>()
        val sources by viewModel.sources.collectAsStateWithLifecycle()
        NeutralityScreen(
            sources = sources,
            onBack = { exits.navController.popBackStack() },
            onSource = { exits.external.web(it.url) },
        )
    }
    composable<PrivacyRoute> {
        val viewModel = hiltViewModel<SettingsViewModel>()
        PrivacyScreen(
            crashReportsAvailable = viewModel.crashReportsAvailable,
            onBack = { exits.navController.popBackStack() },
        )
    }
}
