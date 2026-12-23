package com.gomusicdl.android.ui.theme

import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.gomusicdl.android.model.ThemeMode

// Fixed-contrast pairs for the artwork panels and transport controls in both modes.
// Volt is deliberately not a text color on light surfaces.
internal object Pace {
    val Ink = Color(0xFF0C1834)
    val Track = Color(0xFF1C45AA)
    val Volt = Color(0xFFC4FA59)
    val Frost = Color(0xFFE0EBFF)
    val Ice = Color(0xFF78E5F7)
    val Alert = Color(0xFFFFBAC0)
}

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA8C5FF),
    onPrimary = Color(0xFF002962),
    primaryContainer = Color(0xFF1A3872),
    onPrimaryContainer = Color(0xFFDFEBFF),
    secondary = Pace.Ice,
    onSecondary = Color(0xFF00333E),
    secondaryContainer = Color(0xFF123D4D),
    onSecondaryContainer = Color(0xFFC6F5FF),
    tertiary = Color(0xFFFFAABC),
    onTertiary = Color(0xFF5D1028),
    tertiaryContainer = Color(0xFF592239),
    onTertiaryContainer = Color(0xFFFFE0E7),
    background = Color(0xFF090F1C),
    onBackground = Color(0xFFF0F4FF),
    surface = Color(0xFF121C2E),
    onSurface = Color(0xFFF0F4FF),
    surfaceVariant = Color(0xFF26344B),
    onSurfaceVariant = Color(0xFFB8C6DE),
    surfaceTint = Color(0xFFA8C5FF),
    inverseSurface = Color(0xFFE2EAFB),
    inverseOnSurface = Color(0xFF152135),
    inversePrimary = Color(0xFF1546CA),
    outline = Color(0xFF8C9DB6),
    outlineVariant = Color(0xFF31405A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceBright = Color(0xFF35435A),
    surfaceDim = Color(0xFF0B1220),
    surfaceContainerLowest = Color(0xFF070C16),
    surfaceContainerLow = Color(0xFF101929),
    surfaceContainer = Color(0xFF152136),
    surfaceContainerHigh = Color(0xFF1B2A42),
    surfaceContainerHighest = Color(0xFF25354E),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1546CA),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDE8FF),
    onPrimaryContainer = Color(0xFF092C7A),
    secondary = Color(0xFF005D73),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFF4FC),
    onSecondaryContainer = Color(0xFF003945),
    tertiary = Color(0xFFAD224D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDEE6),
    onTertiaryContainer = Color(0xFF600E2C),
    background = Color(0xFFF3F6FC),
    onBackground = Pace.Ink,
    surface = Color.White,
    onSurface = Pace.Ink,
    surfaceVariant = Color(0xFFE5EBF6),
    onSurfaceVariant = Color(0xFF485970),
    surfaceTint = Color(0xFF1546CA),
    inverseSurface = Color(0xFF192641),
    inverseOnSurface = Color(0xFFF2F6FF),
    inversePrimary = Color(0xFFA8C5FF),
    outline = Color(0xFF71829B),
    outlineVariant = Color(0xFFCFD9EA),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFD7E0EF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9FF),
    surfaceContainer = Color(0xFFEDF2FA),
    surfaceContainerHigh = Color(0xFFE6EDF8),
    surfaceContainerHighest = Color(0xFFDDE6F5),
)

internal val ColorScheme.positive: Color
    get() = if (surface.luminance() < 0.5f) Color(0xFF71E8BD) else Color(0xFF006447)

internal val ColorScheme.warning: Color
    get() = if (surface.luminance() < 0.5f) Color(0xFFFFCC82) else Color(0xFF864400)

internal val ColorScheme.splashBottom: Color
    get() = lerp(background, primaryContainer, 0.55f)

private val PaceTypography = Typography(
    headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
)

private val PaceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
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
            "podcast" -> if (darkTheme) 0xFF7CE8C8 else 0xFF0A6B5C
            "local" -> if (darkTheme) 0xFFC6CDDD else 0xFF4B5568
            else -> return MaterialTheme.colorScheme.primary
        },
    )
}

@Composable
internal fun GoMusicSystemBars(window: Window, splashVisible: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val status = colors.background
    val navigation = if (splashVisible) colors.splashBottom else colors.surface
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
        typography = PaceTypography,
        shapes = PaceShapes,
        content = content,
    )
}
