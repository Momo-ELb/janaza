package be.mazipro.janaza

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import be.mazipro.janaza.shared.data.cache.CacheMetadataStore
import be.mazipro.janaza.shared.data.cache.CachedVersion
import be.mazipro.janaza.shared.ui.entry.ENTRY_CONTINUE_TAG
import be.mazipro.janaza.shared.ui.step.StepTags
import be.mazipro.janaza.testing.allowColdSandboxStart
import io.ktor.client.HttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** M3-01: the real application (Koin, Android SQLite driver, OkHttp engine) starts and shows the spike screens. */
@RunWith(RobolectricTestRunner::class)
@Config(application = JanazaApplication::class)
class AppWiringTest {
    /** Outer rule: stops Koin even when the activity fails to launch, so the next test can start it again. */
    @get:Rule(order = 0)
    val koin =
        object : ExternalResource() {
            override fun after() {
                stopKoin()
            }
        }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>().also { allowColdSandboxStart() }

    @Test
    fun `A1 A5 the app opens on the entry screen, leads to the step card and back`() {
        compose.onNodeWithText("Les premières 72 heures").assertIsDisplayed()

        compose.onNodeWithText("Wallonie").performScrollTo().performClick()
        compose.onNodeWithText("À domicile").performScrollTo().performClick()
        compose.onNodeWithText("Pas encore décidé").performScrollTo().performClick()
        compose.onNodeWithTag(ENTRY_CONTINUE_TAG).performClick()
        compose.onNodeWithTag(StepTags.CALL_BUTTON).performScrollTo().assertIsDisplayed()

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Les premières 72 heures").assertIsDisplayed()
    }

    @Test
    fun `N4 Koin opens the offline cache on the device database and builds the HTTP client`() {
        val koin = GlobalContext.get()
        val store = koin.get<CacheMetadataStore>()

        store.record(CachedVersion("directory", "v1", 1L))

        assertEquals("v1", store.find("directory")?.version)
        koin.get<HttpClient>()
    }
}
