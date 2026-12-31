package spendwise.app.ui.theme

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import spendwise.app.R

/** Every color in the app. The app has one light look, so there is no dark variant. */
object SwColors {
    val Canvas = Color(0xFFF5F4F2)
    val Surface = Color(0xFFFFFFFF)
    val Ink = Color(0xFF141414)
    val Muted = Color(0xFF6E6E73)
    /** Too light to read on white (2.8:1), so it is for marks and dots, not for words. */
    val Caption = Color(0xFF9A9AA0)
    val Orange = Color(0xFFFF5E1F)
    val Lime = Color(0xFFC6F165)

    /** Warnings and small orange text on white. The bright orange is only 3:1 there. */
    val Alert = Color(0xFFA83200)
    val AlertSurface = Color(0xFFFFE3D6)
    val Hairline = Color(0xFFD3D1CC)
    val Track = Color(0xFFF0EFEC)

    val InkTrack = Color(0xFF2E2E2E)
    val InkHairline = Color(0xFF3A3A3A)
    val OnInkMuted = Color(0xFFB4B4B8)

    val MeshLavender = Color(0xFFDDD2FF)
    val MeshBlush = Color(0xFFF6DCF2)
    val MeshCream = Color(0xFFF4F4F0)
}

object SwShapes {
    val Card = RoundedCornerShape(24.dp)
    val Dialog = RoundedCornerShape(28.dp)
    val Sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val Field = RoundedCornerShape(20.dp)
    val Square = RoundedCornerShape(18.dp)
    val Pill = CircleShape
}

object SwSpace {
    val Edge = 20.dp
    val Section = 20.dp
    val Row = 10.dp
    val Chip = 8.dp
    val CardInner = 20.dp
    /** The floating bar, the gap under it and some air above it. */
    val BottomBar = 104.dp
}

@OptIn(ExperimentalTextApi::class)
private fun jakarta(weight: FontWeight) =
    Font(R.font.plus_jakarta_sans, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

/** Bundled, because the app has no internet permission to download fonts with. */
val PlusJakartaSans = FontFamily(
    jakarta(FontWeight.Normal), jakarta(FontWeight.Medium), jakarta(FontWeight.SemiBold), jakarta(FontWeight.Bold),
)

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = PlusJakartaSans, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.em,
    // Every style, so amounts, dates and counts always line up.
    fontFeatureSettings = "tnum",
)

private val type = Typography(
    displaySmall = style(34, 38, FontWeight.Bold, -0.03),
    headlineLarge = style(32, 37, FontWeight.Bold, -0.03),
    headlineMedium = style(29, 34, FontWeight.Bold, -0.03),
    headlineSmall = style(22, 28, FontWeight.Bold, -0.02),
    titleLarge = style(18, 24, FontWeight.Bold, -0.02),
    titleMedium = style(17, 22, FontWeight.Bold, -0.01),
    titleSmall = style(16, 22, FontWeight.Bold),
    bodyLarge = style(15, 22, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    bodySmall = style(13, 18, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.SemiBold),
    labelMedium = style(13, 18, FontWeight.Bold),
    labelSmall = style(12, 16, FontWeight.SemiBold),
)

private val scheme = lightColorScheme(
    primary = SwColors.Ink, onPrimary = Color.White, primaryContainer = SwColors.Lime, onPrimaryContainer = SwColors.Ink,
    secondary = SwColors.Orange, onSecondary = SwColors.Ink, secondaryContainer = SwColors.AlertSurface, onSecondaryContainer = SwColors.Ink,
    background = SwColors.Canvas, onBackground = SwColors.Ink, surface = SwColors.Canvas, onSurface = SwColors.Ink,
    surfaceVariant = SwColors.Track, onSurfaceVariant = SwColors.Muted, surfaceContainer = Color.White, surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = SwColors.Track, surfaceTint = Color.Transparent,
    outline = SwColors.Hairline, outlineVariant = SwColors.Track, error = SwColors.Alert, onError = Color.White,
)

@Composable
fun SpendWiseTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = type, content = content)

private val categoryPalette = listOf(
    Color(0xFFFF5E1F), Color(0xFF7B61E8), Color(0xFF5E9E1B), Color(0xFFD64FA0), Color(0xFF141414), Color(0xFF1E8C93), Color(0xFFB98A00),
)

/** The same category always gets the same color. Grey means no category. */
fun categoryColor(id: Long?): Color = if (id == null) SwColors.Caption else categoryPalette[Math.floorMod(id, categoryPalette.size.toLong()).toInt()]

/** The lavender, blush and cream blend behind the Home header. */
fun Modifier.meshBackground(): Modifier = drawBehind {
    drawRect(SwColors.Canvas)
    fun glow(color: Color, x: Float, y: Float, radius: Dp) =
        drawRect(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = Offset(size.width * x, size.height * y), radius = radius.toPx()))
    glow(SwColors.MeshCream, 0.5f, 0.2f, 420.dp)
    glow(SwColors.MeshBlush, 0.95f, 0.03f, 340.dp)
    glow(SwColors.MeshLavender, 0.1f, 0f, 340.dp)
}

@Composable
fun keyboardOpen(): Boolean = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp

/** Room to leave at the bottom of a tab screen: above the keyboard when it is open, else above the floating bar. */
@Composable
fun bottomSpace(): Dp {
    val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    return if (keyboard > 0.dp) keyboard + 16.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + SwSpace.BottomBar
}
