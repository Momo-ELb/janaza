package be.mazipro.janaza.testing

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.espresso.IdlingPolicies
import java.util.concurrent.TimeUnit

/**
 * Real-time budget of the Compose idling loop under Robolectric (docs/specs/M3-02-spike-rtl.md, section 9).
 *
 * RobolectricIdlingStrategy (Compose ui-test 1.12) drains the main looper at least twice and, before each drain, fails
 * with AppNotIdleException once Espresso's master idling policy (60 s by default) has passed in real time. The first
 * drain in a fresh Robolectric sandbox loads and instruments the Compose, Android and Skia classes. The whole first
 * screenshot test takes about 4 s on two free CPUs and 30 to 50 s when busy processes share them; the CI failure most
 * probably crossed 60 s in that first drain, without any fault in the screen. A real infinite composition loop still
 * fails, once this budget has passed. No retry: a test that fails is reported as failed.
 */
fun allowColdSandboxStart() {
    IdlingPolicies.setMasterPolicyTimeout(COLD_SANDBOX_IDLE_MINUTES, TimeUnit.MINUTES)
}

/** createComposeRule() for the Robolectric tests, with the budget of [allowColdSandboxStart]. */
fun createRobolectricComposeRule(): ComposeContentTestRule {
    allowColdSandboxStart()
    return createComposeRule()
}

/** Five times the default: room for a starved cold start, well below the 30-minute timeout of the CI job. */
private const val COLD_SANDBOX_IDLE_MINUTES = 5L
