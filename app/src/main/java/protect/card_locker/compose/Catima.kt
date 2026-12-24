package protect.card_locker.compose

import androidx.activity.OnBackPressedDispatcher
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.hazeGlass
import protect.card_locker.R
import protect.card_locker.compose.theme.LocalGlassAvailable
import dev.chrisbanes.haze.glass.LocalGlassStyle
import protect.card_locker.preferences.Settings

@OptIn(ExperimentalMaterial3Api::class, dev.chrisbanes.haze.ExperimentalHazeApi::class)
@Composable
fun CatimaTopAppBar(
    title: String,
    onBackPressedDispatcher: OnBackPressedDispatcher?,
    actions: @Composable RowScope.() -> Unit = {},
    hazeState: HazeState? = null,
) {
    val context = LocalContext.current
    val settings = Settings(context)
    val isDarkMode = when (settings.theme) {
        AppCompatDelegate.MODE_NIGHT_NO -> false
        AppCompatDelegate.MODE_NIGHT_YES -> true
        else -> isSystemInDarkTheme()
    }

    val glassAvailable = hazeState != null && LocalGlassAvailable.current && !(isDarkMode && settings.oledDark)

    val appBarColors = when {
        glassAvailable -> TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        )
        isDarkMode && settings.oledDark -> TopAppBarDefaults.topAppBarColors(containerColor = Color.Black)
        hazeState != null -> TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        )
        else -> TopAppBarDefaults.topAppBarColors()
    }

    TopAppBar(
        modifier = if (glassAvailable && hazeState != null) {
            Modifier
                .testTag("topbar_catima")
                .hazeGlass(
                    input = HazeInput.Backdrop(hazeState),
                    style = LocalGlassStyle.current,
                )
        } else {
            Modifier.testTag("topbar_catima")
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors = appBarColors,
        navigationIcon = {
            if (onBackPressedDispatcher != null) {
                IconButton(onClick = { onBackPressedDispatcher.onBackPressed() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back)
                    )
                }
            }
        },
        actions = actions
    )
}
