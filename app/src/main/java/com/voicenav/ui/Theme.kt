package com.voicenav.ui
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.voicenav.settings.AppTheme

// Палитра в духе Яндекс.Навигатора: графит, синий маршрут, оранжевый акцент.
private val LightColors = lightColorScheme(
    primary = Color(0xFF1F7BFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E8FF),
    onPrimaryContainer = Color(0xFF001B3D),
    secondary = Color(0xFFFF9F1C),
    onSecondary = Color(0xFF2A1800),
    secondaryContainer = Color(0xFFFFE2B8),
    onSecondaryContainer = Color(0xFF2A1800),
    tertiary = Color(0xFFFFB020),
    onTertiary = Color(0xFF2A1800),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF12161B),
    surface = Color.White,
    onSurface = Color(0xFF12161B),
    surfaceVariant = Color(0xFFE9EDF2),
    onSurfaceVariant = Color(0xFF5B6572),
    outline = Color(0xFFC8CFD9),
    outlineVariant = Color(0xFFE1E6ED),
    error = Color(0xFFE53935),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF1B1F24),
    inverseOnSurface = Color(0xFFF2F5F8),
    inversePrimary = Color(0xFF8AB4FF),
    scrim = Color.Black
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF4DA3FF),
    onPrimary = Color(0xFF002B52),
    primaryContainer = Color(0xFF0B3A66),
    onPrimaryContainer = Color(0xFFD6E7FF),
    secondary = Color(0xFFFFB020),
    onSecondary = Color(0xFF2B1A00),
    secondaryContainer = Color(0xFF4A3000),
    onSecondaryContainer = Color(0xFFFFD9A6),
    tertiary = Color(0xFFFF9F1C),
    onTertiary = Color(0xFF2A1800),
    background = Color(0xFF090B0E),
    onBackground = Color(0xFFF2F5F8),
    surface = Color(0xFF111418),
    onSurface = Color(0xFFF2F5F8),
    surfaceVariant = Color(0xFF1D232B),
    onSurfaceVariant = Color(0xFFA7B0BC),
    outline = Color(0xFF3B4450),
    outlineVariant = Color(0xFF262D36),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF330000),
    errorContainer = Color(0xFF5A1010),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE6E9EE),
    inverseOnSurface = Color(0xFF1B1F24),
    inversePrimary = Color(0xFF1F7BFF),
    scrim = Color.Black
)

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Float = 0f): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = spacing.sp
)

// Системный sans-serif — ближайший доступный аналог Yandex Sans без внешнего шрифта.
private val YandexTypography = Typography(
    displayLarge = style(48, 56, FontWeight.Bold, -0.5f),
    displayMedium = style(40, 48, FontWeight.Bold, -0.4f),
    displaySmall = style(34, 40, FontWeight.Bold, -0.3f),
    headlineLarge = style(32, 38, FontWeight.Bold, -0.2f),
    headlineMedium = style(28, 34, FontWeight.Bold, -0.2f),
    headlineSmall = style(24, 30, FontWeight.SemiBold, -0.1f),
    titleLarge = style(22, 28, FontWeight.SemiBold),
    titleMedium = style(16, 22, FontWeight.Medium),
    titleSmall = style(14, 20, FontWeight.Medium),
    bodyLarge = style(16, 24, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    bodySmall = style(12, 16, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.Medium, 0.1f),
    labelMedium = style(12, 16, FontWeight.Medium, 0.1f),
    labelSmall = style(11, 16, FontWeight.Medium, 0.1f)
)

@Composable
fun VoiceNavTheme(theme: AppTheme, content: @Composable () -> Unit) {
    val dark = when (theme) {
        AppTheme.LIGHT -> false
        AppTheme.DARK -> true
        AppTheme.AUTO -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = YandexTypography,
        content = content
    )
}
