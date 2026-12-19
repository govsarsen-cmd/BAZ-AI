package com.bazassistant.app.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.unit.dp

private val CleanLight = lightColorScheme(
    primary = Color(0xFF0A84FF),
    onPrimary = Color.White,
    secondary = Color(0xFF526477),
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF17171A),
    surface = Color.White,
    onSurface = Color(0xFF17171A),
    surfaceVariant = Color(0xFFE7E7ED),
    onSurfaceVariant = Color(0xFF555560),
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
    val useDark = if (darkMode) true else isSystemInDarkTheme()
    val colors = when (style) {
        BazStyle.CLEAN -> if (useDark) CleanDark else CleanLight
        BazStyle.MATERIAL -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (useDark) MaterialFallbackDark else MaterialFallbackLight
        }
    }

    MaterialTheme(
        colorScheme = colors,
        typography = Typography(),
        shapes = Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(30.dp)
        ),
        content = content
    )
}
