package com.gomusicdl.android.ui.theme

import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import com.gomusicdl.android.model.ThemeMode

// Keep the surface ladder violet as well as the accents, so default Material components
// (including the navigation bar and its selected indicator) carry the same palette.
private val DarkColors = darkColorScheme(
    primary = Color(0xFFD2BAFF),
    onPrimary = Color(0xFF352064),
    primaryContainer = Color(0xFF412674),
    onPrimaryContainer = Color(0xFFF0E5FF),
    secondary = Color(0xFFD2BFF1),
    onSecondary = Color(0xFF382954),
    secondaryContainer = Color(0xFF4A346C),
    onSecondaryContainer = Color(0xFFF0E5FF),
    tertiary = Color(0xFFF2B8E6),
    onTertiary = Color(0xFF472040),
    tertiaryContainer = Color(0xFF512C55),
    onTertiaryContainer = Color(0xFFFFE4F5),
    background = Color(0xFF14101D),
    onBackground = Color(0xFFF2EAF9),
    surface = Color(0xFF171220),
    onSurface = Color(0xFFF2EAF9),
    surfaceVariant = Color(0xFF30253F),
    onSurfaceVariant = Color(0xFFCBC0D8),
    surfaceTint = Color(0xFFD2BAFF),
    inverseSurface = Color(0xFFF0E6F6),
    inverseOnSurface = Color(0xFF30243C),
    inversePrimary = Color(0xFF6333A5),
    outline = Color(0xFF9A8CAA),
    outlineVariant = Color(0xFF463853),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceBright = Color(0xFF3C304A),
    surfaceDim = Color(0xFF171220),
    surfaceContainerLowest = Color(0xFF0F0B17),
    surfaceContainerLow = Color(0xFF1E172A),
    surfaceContainer = Color(0xFF251D33),
    surfaceContainerHigh = Color(0xFF2E243E),
    surfaceContainerHighest = Color(0xFF382C49),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF6333A5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE9DBFF),
    onPrimaryContainer = Color(0xFF2E1353),
    secondary = Color(0xFF655083),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEDE1FA),
    onSecondaryContainer = Color(0xFF38264F),
    tertiary = Color(0xFF874473),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF7E0F2),
    onTertiaryContainer = Color(0xFF461B3C),
    background = Color(0xFFFAF6FF),
    onBackground = Color(0xFF23172D),
    surface = Color(0xFFFCF8FF),
    onSurface = Color(0xFF23172D),
    surfaceVariant = Color(0xFFEEE4F6),
    onSurfaceVariant = Color(0xFF594D64),
    surfaceTint = Color(0xFF6333A5),
    inverseSurface = Color(0xFF392B44),
    inverseOnSurface = Color(0xFFF8EEFE),
    inversePrimary = Color(0xFFD2BAFF),
    outline = Color(0xFF82748D),
    outlineVariant = Color(0xFFD9CBE5),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceBright = Color(0xFFFCF8FF),
    surfaceDim = Color(0xFFE5D9F0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F1FD),
    surfaceContainer = Color(0xFFF2EAF9),
    surfaceContainerHigh = Color(0xFFECE2F5),
    surfaceContainerHighest = Color(0xFFE7DCF1),
)

@Composable
fun sourceBadgeColor(sourceId: String): Color {
    // SourcePill reuses this as text and a translucent fill. Both variants stay legible
    // against tinted surfaces while preserving the individual sources' color families.
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return Color(
        when (sourceId) {
            "netease" -> if (darkTheme) 0xFFFFA7B3 else 0xFF9F193C
            "qq" -> if (darkTheme) 0xFF96E3AD else 0xFF126035
            "kugou" -> if (darkTheme) 0xFF9DCEFF else 0xFF26559A
            "kuwo" -> if (darkTheme) 0xFFFFD88C else 0xFF6E4D00
            "migu" -> if (darkTheme) 0xFFFFA9C6 else 0xFF942854
            "bilibili" -> if (darkTheme) 0xFFFFB6D9 else 0xFF8D3265
            "soda" -> if (darkTheme) 0xFF90E4D5 else 0xFF005E52
            "fivesing" -> if (darkTheme) 0xFFA3E0BC else 0xFF166047
            "qianqian" -> if (darkTheme) 0xFFADBFFF else 0xFF3C4D9B
            "jamendo" -> if (darkTheme) 0xFFFFBF9E else 0xFF8D381D
            "joox" -> if (darkTheme) 0xFFB3E39B else 0xFF3D601A
            "apple" -> if (darkTheme) 0xFFFFAAB2 else 0xFF9D2537
            "local" -> if (darkTheme) 0xFFC6CDDD else 0xFF4B5568
            else -> if (darkTheme) 0xFFD2BAFF else 0xFF6333A5
        },
    )
}

@Composable
internal fun GoMusicSystemBars(window: Window, splashVisible: Boolean = false) {
    val splashTop = Color(0xFFF3F8FA)
    val splashBottom = Color(0xFFF1EDFB)
    val status = if (splashVisible) splashTop else MaterialTheme.colorScheme.background
    val navigation = if (splashVisible) splashBottom else MaterialTheme.colorScheme.surfaceContainer
    SideEffect {
        window.statusBarColor = status.toArgb()
        window.navigationBarColor = navigation.toArgb()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = status.luminance() > 0.5f
            isAppearanceLightNavigationBars = navigation.luminance() > 0.5f
        }
    }
}

@Composable
fun GoMusicTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
