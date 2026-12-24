package protect.card_locker

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import protect.card_locker.compose.theme.CatimaTheme

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AboutActivityTest {
    @get:Rule
    private val rule: ComposeContentTestRule = createComposeRule()

    @Test
    fun showsProjectInfoAndRepositoryLinksWithoutCatimaLinks() = runComposeUiTest {
        val content = AboutContent(InstrumentationRegistry.getInstrumentation().targetContext)
        setContent {
            CatimaTheme {
                AboutScreenContent(content = content)
            }
        }

        onNodeWithTag("topbar_catima").assertIsDisplayed()
        onNodeWithTag("card_project_version").assertIsDisplayed()
        onNodeWithTag("card_project_about").assertIsDisplayed()

        onNodeWithTag("card_source_github").performScrollTo().assertIsDisplayed()
        onNodeWithTag("card_releases").performScrollTo().assertIsDisplayed()
        onNodeWithTag("check_updates_button").performScrollTo().assertIsDisplayed()
        onNodeWithTag("card_report_error").performScrollTo().assertIsDisplayed()
        onNodeWithTag("card_license").performScrollTo().assertIsDisplayed()

        onNodeWithTag("card_translate", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("card_donate", useUnmergedTree = true).assertDoesNotExist()
    }
}
