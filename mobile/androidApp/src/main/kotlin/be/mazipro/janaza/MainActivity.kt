package be.mazipro.janaza

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import be.mazipro.janaza.shared.ui.entry.EntryRoute
import be.mazipro.janaza.shared.ui.step.StepScreen
import be.mazipro.janaza.shared.ui.step.fictitiousStep
import be.mazipro.janaza.shared.ui.theme.JanazaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            JanazaTheme {
                JanazaApp(onCall = ::openDialer)
            }
        }
    }

    /** Opens the dialer with the number filled in: the person presses call. No CALL_PHONE permission. */
    private fun openDialer(phoneNumber: String) {
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phoneNumber, null)))
        } catch (ignored: ActivityNotFoundException) {
            // No dialer on this device (some tablets): the number stays readable on the card.
        }
    }
}

/**
 * Spike M3-02: the entry screen, then one step card. The navigation of the journey (M3-03, M3-04) replaces this
 * two-state switch.
 */
@Composable
fun JanazaApp(onCall: (phoneNumber: String) -> Unit) {
    var showSteps by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showSteps) { showSteps = false }
    if (showSteps) {
        StepScreen(step = fictitiousStep(), onBack = { showSteps = false }, onCall = onCall)
    } else {
        EntryRoute(onContinue = { showSteps = true })
    }
}
