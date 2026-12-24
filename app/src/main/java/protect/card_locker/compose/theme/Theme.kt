@file:OptIn(dev.chrisbanes.haze.ExperimentalHazeApi::class)

package protect.card_locker.compose.theme

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.LocalHazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.LocalHazeBlurStyle
import dev.chrisbanes.haze.glass.GlassAccessibilitySettings
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.LocalGlassAccessibilitySettings
import dev.chrisbanes.haze.glass.LocalGlassStyle
import protect.card_locker.R
import protect.card_locker.preferences.Settings

// Frosted layer adapted from material-3-frosted (MIT License, https://github.com/marodriguezd/material-3-frosted).

data class FrostedUiPreferences(
    val reduceTransparency: Boolean = false,
    val increaseContrast: Boolean = false,
    val showBorders: Boolean = false,
)

val LocalFrostedUiPreferences: ProvidableCompositionLocal<FrostedUiPreferences> =
    staticCompositionLocalOf { FrostedUiPreferences() }

val LocalGlassAvailable: ProvidableCompositionLocal<Boolean> =
    compositionLocalOf { false }

val FrostedShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
    largeIncreased = RoundedCornerShape(20.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

private val baseTypography = Typography()
val FrostedTypography: Typography = baseTypography.copy(
    titleLarge = baseTypography.titleLarge.copy(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = baseTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun rememberAppBlurStyle(reduceTransparency: Boolean): HazeBlurStyle = remember(reduceTransparency) {
    HazeBlurStyle {
        blurEnabled(!reduceTransparency)
        blurRadius(16.dp)
        noiseFactor(0.15f)
    }
}

@Composable
fun rememberAppGlassStyle(
    surfaceTint: Color,
    reduceTransparency: Boolean,
): GlassStyle = remember(surfaceTint, reduceTransparency) {
    GlassStyle.regular.then {
        backgroundColor(Color.Transparent)
        tint(surfaceTint.copy(alpha = if (reduceTransparency) 0.96f else 0.72f))
        specularIntensity(if (reduceTransparency) 0.2f else 0.5f)
        ambientResponse(0.4f)
        edgeSoftness(12.dp)
    }
}

@Composable
fun rememberGlassAvailable(reduceTransparency: Boolean): Boolean {
    val context = LocalContext.current
    val enabled = androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    androidx.compose.runtime.DisposableEffect(context, reduceTransparency) {
        if (!reduceTransparency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val listener = java.util.function.Consumer<Boolean> { value -> enabled.value = value }
            enabled.value = wm.isCrossWindowBlurEnabled
            wm.addCrossWindowBlurEnabledListener(listener)
            onDispose { wm.removeCrossWindowBlurEnabledListener(listener) }
        } else {
            enabled.value = false
            onDispose { }
        }
    }
    return enabled.value
}

@Composable
fun CatimaTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = Settings(context)

    val brandPrimaryLight = colorResource(id = R.color.md_theme_light_primary)
    val brandPrimaryDark = colorResource(id = R.color.md_theme_dark_primary)
    val isDynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val reduceTransparency = settings.reduceTransparency

    val lightTheme: ColorScheme = if (isDynamicColorSupported) {
        dynamicLightColorScheme(context)
    } else {
        lightColorScheme(primary = brandPrimaryLight)
    }

    var darkTheme: ColorScheme = if (isDynamicColorSupported) {
        dynamicDarkColorScheme(context)
    } else {
        darkColorScheme(primary = brandPrimaryDark)
    }

    if (settings.oledDark) {
        darkTheme = darkTheme.copy(background = Color.Black, surface = Color.Black)
    }

    val colorScheme = when (settings.theme) {
        AppCompatDelegate.MODE_NIGHT_NO -> lightTheme
        AppCompatDelegate.MODE_NIGHT_YES -> darkTheme
        else -> if (isSystemInDarkTheme()) darkTheme else lightTheme
    }

    val isDark = when (settings.theme) {
        AppCompatDelegate.MODE_NIGHT_NO -> false
        AppCompatDelegate.MODE_NIGHT_YES -> true
        else -> isSystemInDarkTheme()
    }

    val glassAvailable = rememberGlassAvailable(reduceTransparency)
    val performanceMode = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.isLowRamDevice) HazePerformanceMode.Performance else HazePerformanceMode.Default
    }
    val surfaceTint = if (isDark) colorScheme.surfaceContainer else colorScheme.surfaceContainerLow

    CompositionLocalProvider(
        LocalFrostedUiPreferences provides FrostedUiPreferences(
            reduceTransparency = reduceTransparency,
        ),
        LocalGlassAvailable provides glassAvailable,
        LocalHazePerformanceMode provides performanceMode,
        LocalHazeBlurStyle provides rememberAppBlurStyle(reduceTransparency),
        LocalGlassStyle provides rememberAppGlassStyle(surfaceTint, reduceTransparency),
        LocalGlassAccessibilitySettings provides GlassAccessibilitySettings(
            reduceTransparency = reduceTransparency,
        ),
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = FrostedTypography,
            shapes = FrostedShapes,
            content = content,
        )
    }
}
