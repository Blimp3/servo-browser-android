package org.servobrowser.browser.ui.theme

import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import org.servobrowser.api.ThemeMode

@Immutable
data class BrowserPalette(
    val isDark: Boolean,
    val baseSurface: Color,
    val chromeSurface: Color,
    val omniboxSurface: Color,
    val elevatedSurface: Color,
    val privateChromeSurface: Color,
    val divider: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val accent: Color,
    val accentMuted: Color,
    val error: Color,
)

private val BrowserLightPalette = BrowserPalette(
    isDark = false,
    baseSurface = Color(0xFFFAF9F9),
    chromeSurface = Color(0xFFFAF9F9),
    omniboxSurface = Color(0xFFE8E8E8),
    elevatedSurface = Color(0xFFF4F3F3),
    privateChromeSurface = Color(0xFFECEEF8),
    divider = Color(0xFFE3E2E2),
    inkPrimary = Color(0xFF1A1C1C),
    inkSecondary = Color(0xFF5D5E5F),
    accent = Color(0xFF3450D1),
    accentMuted = Color(0xFFDEE1FF),
    error = Color(0xFFBA1A1A),
)

private val BrowserDarkPalette = BrowserPalette(
    isDark = true,
    baseSurface = Color(0xFF1A1C1C),
    chromeSurface = Color(0xFF1E2020),
    omniboxSurface = Color(0xFF242626),
    elevatedSurface = Color(0xFF2F3131),
    privateChromeSurface = Color(0xFF171A2C),
    divider = Color(0xFF464747),
    inkPrimary = Color(0xFFE3E2E2),
    inkSecondary = Color(0xFFC6C6C6),
    accent = Color(0xFFBAC3FF),
    accentMuted = Color(0xFF2C2F42),
    error = Color(0xFFFFB4AB),
)

val LocalBrowserPalette = staticCompositionLocalOf { BrowserDarkPalette }

object NoRippleIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        object : Modifier.Node(), DrawModifierNode {
            override fun ContentDrawScope.draw() {
                drawContent()
            }
        }

    override fun hashCode(): Int = -1
    override fun equals(other: Any?): Boolean = other === this
}

private val BrowserShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(7.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(12.dp),
)

@Composable
fun BrowserTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val palette = if (useDark) BrowserDarkPalette else BrowserLightPalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color(0xFF001159),
            background = palette.baseSurface,
            onBackground = palette.inkPrimary,
            surface = palette.chromeSurface,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.omniboxSurface,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.divider,
            error = palette.error,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color(0xFFFFFFFF),
            background = palette.baseSurface,
            onBackground = palette.inkPrimary,
            surface = palette.chromeSurface,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.omniboxSurface,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.divider,
            error = palette.error,
        )
    }

    CompositionLocalProvider(
        LocalBrowserPalette provides palette,
        LocalIndication provides (NoRippleIndication as Indication),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = BrowserShapes,
            content = content,
        )
    }
}
