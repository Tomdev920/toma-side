package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val TomaLightColorScheme = lightColorScheme(
    primary = TomaPrimary,
    onPrimary = TomaOnPrimary,
    primaryContainer = TomaPrimarySoft,
    onPrimaryContainer = TomaPrimaryDark,
    secondary = TomaPrimaryDark,
    onSecondary = TomaOnPrimary,
    secondaryContainer = TomaDisc,
    onSecondaryContainer = TomaText,
    tertiary = TomaSuccess,
    onTertiary = TomaOnPrimary,
    background = TomaBg,
    onBackground = TomaText,
    surface = TomaSurface,
    onSurface = TomaText,
    surfaceVariant = TomaBgWarm,
    onSurfaceVariant = TomaTextSoft,
    outline = TomaLine,
    outlineVariant = TomaLine,
    error = TomaDanger,
    onError = TomaOnPrimary,
    errorContainer = TomaDangerSoft,
    onErrorContainer = TomaDanger
)

val TomaShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun TomaSideTheme(
    fontFamily: androidx.compose.ui.text.font.FontFamily = Cairo,
    content: @Composable () -> Unit
) {
    val typography = androidx.compose.runtime.remember(fontFamily) { tomaTypography(fontFamily) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = TomaLightColorScheme,
            typography = typography,
            shapes = TomaShapes,
            content = content
        )
    }
}
