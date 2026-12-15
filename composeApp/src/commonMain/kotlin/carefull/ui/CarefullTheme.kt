package carefull.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Colours and type for older users (docs/ux/시니어-UX-UI-지침.md, 지침 6·7). One light scheme only. Every text colour
 * on its background is at least 7:1 (body) and 4.5:1 (labels, buttons); measured with the WCAG formula:
 * Ink/Paper 18.9, Primary/Paper 8.0, Danger/Paper 8.0, OnPrimaryContainer/PrimaryContainer 11.8,
 * OnDangerContainer/DangerContainer 12.6, Ink2/Quiet 14.3, Success/Paper 7.9. No light grey text anywhere:
 * onSurfaceVariant is as dark as body text, so library parts that use it stay readable.
 */
object CarefullColors {
    val Paper = Color(0xFFFFFFFF)
    val Ink = Color(0xFF111111)
    val Ink2 = Color(0xFF222222)
    val Quiet = Color(0xFFF1F3F6)
    val Border = Color(0xFF333333)
    val Primary = Color(0xFF0B4F9C)
    val PrimaryContainer = Color(0xFFDCEBFF)
    val OnPrimaryContainer = Color(0xFF0A2A55)
    val Danger = Color(0xFFA50021)
    val DangerContainer = Color(0xFFFDECEC)
    val OnDangerContainer = Color(0xFF5C0010)
    val Success = Color(0xFF1B5E20)
    val SuccessContainer = Color(0xFFE3F2E4) // Success on it 7.0
}

/** Sizes from 지침 6. */
object CarefullSizes {
    val Title = 28.sp
    val Body = 22.sp
    /** Smallest text anywhere: labels, dates, notices. */
    val Small = 18.sp
    val PrimaryButtonHeight = 64.dp
    val ButtonHeight = 56.dp
    val Gap = 12.dp
}

private val Scheme = lightColorScheme(
    primary = CarefullColors.Primary,
    onPrimary = CarefullColors.Paper,
    primaryContainer = CarefullColors.PrimaryContainer,
    onPrimaryContainer = CarefullColors.OnPrimaryContainer,
    secondary = CarefullColors.Primary,
    onSecondary = CarefullColors.Paper,
    secondaryContainer = CarefullColors.PrimaryContainer,
    onSecondaryContainer = CarefullColors.OnPrimaryContainer,
    tertiary = CarefullColors.Primary,
    onTertiary = CarefullColors.Paper,
    background = CarefullColors.Paper,
    onBackground = CarefullColors.Ink,
    surface = CarefullColors.Paper,
    onSurface = CarefullColors.Ink,
    surfaceVariant = CarefullColors.Quiet,
    onSurfaceVariant = CarefullColors.Ink2,
    surfaceContainer = CarefullColors.Quiet,
    outline = CarefullColors.Border,
    outlineVariant = CarefullColors.Border,
    error = CarefullColors.Danger,
    onError = CarefullColors.Paper,
    errorContainer = CarefullColors.DangerContainer,
    onErrorContainer = CarefullColors.OnDangerContainer,
)

private fun style(size: Int, bold: Boolean = false) =
    TextStyle(fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

/** No style is smaller than 18sp, so a Text without an explicit size is never small. */
private val Type = Typography(
    displayLarge = style(36, true),
    displayMedium = style(32, true),
    displaySmall = style(30, true),
    headlineLarge = style(30, true),
    headlineMedium = style(28, true),
    headlineSmall = style(28, true),
    titleLarge = style(24, true),
    titleMedium = style(22, true),
    titleSmall = style(20, true),
    bodyLarge = style(22),
    bodyMedium = style(22),
    bodySmall = style(18),
    labelLarge = style(20, true),
    labelMedium = style(18, true),
    labelSmall = style(18),
)

@Composable
fun CarefullTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
}
