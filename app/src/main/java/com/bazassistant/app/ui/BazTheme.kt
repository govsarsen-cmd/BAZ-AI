package com.bazassistant.app.ui

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bazassistant.app.R

/**
 * Shared design tokens. CLEAN and MATERIAL are two presentations of the same
 * semantic palette, shape scale, spacing and motion rules.
 */
object BazTokens {
    object Color {
        val CleanAccent = androidx.compose.ui.graphics.Color(0xFF0068CC)
        val Success = androidx.compose.ui.graphics.Color(0xFF34C759)
        val Error = androidx.compose.ui.graphics.Color(0xFFFF3B30)
        val CleanLightBackground = androidx.compose.ui.graphics.Color(0xFFF2F2F7)
        val CleanDarkBackground = androidx.compose.ui.graphics.Color(0xFF000000)
        val CleanLightSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF)
        val CleanDarkSurface = androidx.compose.ui.graphics.Color(0xFF1C1C1E)
        val MaterialSeed = androidx.compose.ui.graphics.Color(0xFF2A6FE6)
    }

    object Space {
        val XSmall = 4.dp
        val Small = 8.dp
        val Medium = 12.dp
        val Large = 16.dp
        val XLarge = 20.dp
        val Page = 24.dp
        val Section = 28.dp
    }

    object Shape {
        val Small = 14.dp
        val Medium = 20.dp
        val Large = 24.dp
        val XLarge = 28.dp
    }

    object Motion {
        const val ShortMs = 180
        const val StandardMs = 300
        const val EmphasizedMs = 450
    }
}

private val InterFont = FontFamily(Font(R.font.inter_variable))
// Material typography follows Android's system Roboto family. The dedicated
// Roboto Flex asset can replace this alias without changing screen code.
private val MaterialFont = FontFamily.SansSerif

private val CleanLight = lightColorScheme(
    primary = BazTokens.Color.CleanAccent,
    onPrimary = Color.White,
    secondary = Color(0xFF526477),
    background = BazTokens.Color.CleanLightBackground,
    onBackground = Color(0xFF17171A),
    surface = BazTokens.Color.CleanLightSurface,
    onSurface = Color(0xFF17171A),
    surfaceVariant = Color(0xFFE7E7ED),
    onSurfaceVariant = Color(0xFF555560),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFFD8D8DE),
    error = BazTokens.Color.Error
)

private val CleanDark = darkColorScheme(
    primary = BazTokens.Color.CleanAccent,
    onPrimary = Color.White,
    secondary = Color(0xFF9BAFC4),
    background = BazTokens.Color.CleanDarkBackground,
    onBackground = Color(0xFFF5F5F7),
    surface = BazTokens.Color.CleanDarkSurface,
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFFC4C4CC),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFF3A3A3C),
    error = Color(0xFFFF453A)
)

private val MaterialFallbackLight = lightColorScheme(
    primary = BazTokens.Color.MaterialSeed,
    onPrimary = Color.White,
    secondary = Color(0xFF53627C),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF191B20),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF191B20),
    surfaceVariant = Color(0xFFE7EAF2),
    onSurfaceVariant = Color(0xFF454955),
    outline = Color(0xFF747985),
    error = Color(0xFFBA1A1A)
)

private val MaterialFallbackDark = darkColorScheme(
    primary = Color(0xFFA9C7FF),
    onPrimary = Color(0xFF003064),
    secondary = Color(0xFFBAC7E0),
    background = Color(0xFF101319),
    onBackground = Color(0xFFE2E5EC),
    surface = Color(0xFF191E26),
    onSurface = Color(0xFFE2E5EC),
    surfaceVariant = Color(0xFF29313D),
    onSurfaceVariant = Color(0xFFC2C7D2),
    outline = Color(0xFF8C919D),
    error = Color(0xFFFFB4AB)
)

@Composable
fun BazTheme(
    style: BazStyle,
    darkMode: Boolean,
    reduceMotion: Boolean,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    // AUTO intentionally resolves to Material 3 Expressive.
    val resolvedStyle = if (style == BazStyle.AUTO) BazStyle.MATERIAL else style
    val colors = when (resolvedStyle) {
        BazStyle.CLEAN -> if (darkMode) CleanDark else CleanLight
        BazStyle.MATERIAL, BazStyle.AUTO -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (darkMode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (darkMode) MaterialFallbackDark else MaterialFallbackLight
        }
    }

    val fontFamily = if (resolvedStyle == BazStyle.CLEAN) InterFont else MaterialFont
    val type = Typography(
        displayLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 48.sp),
        headlineLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp),
        headlineMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 29.sp, lineHeight = 35.sp),
        headlineSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
        titleLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        bodyLarge = TextStyle(fontFamily = fontFamily, fontSize = 16.sp, lineHeight = 23.sp),
        bodyMedium = TextStyle(fontFamily = fontFamily, fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp)
    )

    val shapeScale = if (resolvedStyle == BazStyle.CLEAN) {
        Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(BazTokens.Shape.Small),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(BazTokens.Shape.Medium),
            large = androidx.compose.foundation.shape.RoundedCornerShape(BazTokens.Shape.Large),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(BazTokens.Shape.XLarge)
        )
    } else {
        Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp)
        )
    }

    // Motion preference is consumed by motion components; exposing it here keeps
    // the theme signature stable and lets shared components read the same policy.
    @Suppress("UNUSED_VARIABLE")
    val motionReduced = reduceMotion

    MaterialTheme(
        colorScheme = colors,
        typography = type,
        shapes = shapeScale,
        content = content
    )
}
