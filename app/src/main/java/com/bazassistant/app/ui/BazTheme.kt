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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bazassistant.app.R

private val InterFont = FontFamily(Font(R.font.inter_variable))

private val CleanLight = lightColorScheme(
    primary = Color(0xFF0A84FF),
    onPrimary = Color.White,
    secondary = Color(0xFF526477),
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF17171A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF17171A),
    surfaceVariant = Color(0xFFE7E7ED),
    onSurfaceVariant = Color(0xFF555560),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFFD8D8DE),
    error = Color(0xFFFF3B30)
)

private val CleanDark = darkColorScheme(
    primary = Color(0xFF0A84FF),
    onPrimary = Color.White,
    secondary = Color(0xFF9BAFC4),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFFC4C4CC),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFF3A3A3C),
    error = Color(0xFFFF453A)
)

private val MaterialFallbackLight = lightColorScheme(
    primary = Color(0xFF2A6FE6),
    onPrimary = Color.White,
    secondary = Color(0xFF53627C),
    background = Color(0xFFF6F7FB),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE7EAF2)
)

private val MaterialFallbackDark = darkColorScheme(
    primary = Color(0xFFA9C7FF),
    onPrimary = Color(0xFF003064),
    secondary = Color(0xFFBAC7E0),
    background = Color(0xFF101319),
    surface = Color(0xFF191E26),
    surfaceVariant = Color(0xFF29313D)
)

@Composable
fun BazTheme(
    style: BazStyle,
    darkMode: Boolean,
    reduceMotion: Boolean,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colors = when (style) {
        BazStyle.CLEAN -> if (darkMode) CleanDark else CleanLight
        BazStyle.MATERIAL -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (darkMode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (darkMode) MaterialFallbackDark else MaterialFallbackLight
        }
    }
    val type = Typography(
        displayLarge = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 48.sp),
        headlineLarge = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp),
        headlineMedium = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 29.sp, lineHeight = 35.sp),
        headlineSmall = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
        titleLarge = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        bodyLarge = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontSize = 16.sp, lineHeight = 23.sp),
        bodyMedium = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = androidx.compose.ui.text.TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp)
    )
    MaterialTheme(
        colorScheme = colors,
        typography = type,
        shapes = Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(30.dp)
        ),
        content = content
    )
}
