package protect.card_locker

import android.os.Bundle
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import protect.card_locker.compose.CatimaAboutSection
import protect.card_locker.compose.CatimaTopAppBar
import protect.card_locker.compose.theme.CatimaTheme
import protect.card_locker.update.UpdateManager

class AboutActivity : CatimaComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fixedEdgeToEdge()

        val content = AboutContent(this)
        title = content.pageTitle

        setContent {
            CatimaTheme {
                AboutScreenContent(
                    content = content,
                    onBackPressedDispatcher = onBackPressedDispatcher,
                    onCheckUpdates = { UpdateManager.checkManually(this@AboutActivity) }
                )
            }
        }
    }

    companion object {
        const val GITHUB_REPO_URL = "https://github.com/dagov42/cardholder"
        const val GITHUB_RELEASES_URL = "https://github.com/dagov42/cardholder/releases"
        const val GITHUB_ISSUES_URL = "https://github.com/dagov42/cardholder/issues"
    }
}

@OptIn(dev.chrisbanes.haze.ExperimentalHazeApi::class)
@Composable
fun AboutScreenContent(
    content: AboutContent,
    onBackPressedDispatcher: OnBackPressedDispatcher? = null,
    onCheckUpdates: () -> Unit = {},
) {
    val hazeState = rememberHazeState()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            CatimaTopAppBar(
                title = content.pageTitle.toString(),
                onBackPressedDispatcher = onBackPressedDispatcher,
                hazeState = hazeState,
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState)
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CatimaAboutSection(
                stringResource(R.string.app_name),
                content.versionLabel,
                modifier = Modifier.testTag("card_project_version")
            )
            CatimaAboutSection(
                stringResource(R.string.about_project_title),
                stringResource(R.string.about_project_description),
                modifier = Modifier.testTag("card_project_about")
            )
            CatimaAboutSection(
                stringResource(R.string.source_repository),
                stringResource(R.string.github_repo_url_text),
                modifier = Modifier.testTag("card_source_github"),
                onClickUrl = AboutActivity.GITHUB_REPO_URL
            )
            CatimaAboutSection(
                stringResource(R.string.releases_and_updates),
                stringResource(R.string.github_releases_url_text),
                modifier = Modifier.testTag("card_releases"),
                onClickUrl = AboutActivity.GITHUB_RELEASES_URL
            )
            Button(
                onClick = onCheckUpdates,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("check_updates_button")
            ) {
                Text(text = stringResource(R.string.settings_check_updates_title))
            }
            CatimaAboutSection(
                stringResource(R.string.report_error),
                stringResource(R.string.on_github),
                modifier = Modifier.testTag("card_report_error"),
                onClickUrl = AboutActivity.GITHUB_ISSUES_URL
            )
            CatimaAboutSection(
                stringResource(R.string.license),
                stringResource(R.string.app_license),
                modifier = Modifier.testTag("card_license"),
                onClickDialogText = AnnotatedString.fromHtml(
                    htmlString = content.licenseHtml,
                    linkStyles = TextLinkStyles(
                        style = SpanStyle(
                            textDecoration = TextDecoration.Underline,
                            color = MaterialTheme.colorScheme.primary
                        )
                    )
                )
            )
        }
    }
}

@Preview
@Composable
private fun AboutActivityPreview() {
    AboutScreenContent(AboutContent(LocalContext.current))
}
