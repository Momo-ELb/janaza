package be.janaza.app.ui.common

import kotlinx.coroutines.flow.SharingStarted

private const val STOP_AFTER_MILLIS = 5_000L

/** Garde l'état pendant une rotation, puis arrête de lire quand l'écran n'est plus visible. */
val whileVisible: SharingStarted = SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS)
