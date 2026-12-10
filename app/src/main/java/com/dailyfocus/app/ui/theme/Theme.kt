package com.dailyfocus.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dailyfocus.app.data.db.ActivityClassification
import com.dailyfocus.app.data.settings.Appearance
import com.dailyfocus.app.data.settings.ThemeMode
import com.dailyfocus.app.domain.ColorUtils

/** Design tokens beyond Material's color scheme. All UI colors come from here. */
@Immutable
data class DFTokens(
    val success: Color,
    val warning: Color,
    val error: Color,
    val border: Color,
    val textSecondary: Color,
    val card: Color,
    val corner: Dp,
    val spacing: Dp,
    val compact: Boolean,
    val animations: Boolean,
    val dark: Boolean,
    val productive: Color = Color(0xFF639C80),
    val breakColor: Color = Color(0xFFD7B363),
    val gym: Color = Color(0xFF789CC9),
    val entertainment: Color = Color(0xFFAE93C6),
    val personal: Color = Color(0xFF91A6A0),
    val routine: Color = Color(0xFFC4A25E),
    val idle: Color = Color(0xFFD18A80),
    val excluded: Color = Color(0xFFB8C2BD),
)

val LocalTokens = staticCompositionLocalOf {
    DFTokens(Color(0xFF478A68), Color(0xFFD6A34F), Color(0xFFC96B6B), Color(0xFFE0E7E3), Color(0xFF718078), Color.White, 16.dp, 12.dp, false, true, false)
}

object DF {
    val tokens: DFTokens @Composable get() = LocalTokens.current
}

fun hex(s: String?, fallback: Color): Color = ColorUtils.parse(s)?.let { Color(it) } ?: fallback

fun classColor(c: ActivityClassification?, fallback: Color = Color(0xFF91A6A0)): Color = hex(c?.colorHex, fallback)

fun fontFamily(name: String): FontFamily = when (name) {
    "serif" -> FontFamily.Serif
    "mono" -> FontFamily.Monospace
    "rounded" -> FontFamily.SansSerif
    else -> FontFamily.Default
}

private fun scaled(t: TextStyle, f: Float, family: FontFamily) = t.copy(fontSize = t.fontSize * f, lineHeight = t.lineHeight * f, fontFamily = family)

@Composable
fun DailyFocusTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val primary = hex(appearance.primary, Color(0xFF568B75))
    val secondary = hex(appearance.secondary, Color(0xFF86B6A0))
    val onPrimary = Color(ColorUtils.onColor(ColorUtils.parse(appearance.primary) ?: 0xFF568B75.toInt()))
    val scheme = if (!dark) {
        val bg = hex(appearance.background, Color(0xFFF4F7F5))
        val card = hex(appearance.cardBackground, Color.White)
        lightColorScheme(
            primary = primary, onPrimary = onPrimary, secondary = secondary, onSecondary = Color(ColorUtils.onColor(ColorUtils.parse(appearance.secondary) ?: 0)),
            primaryContainer = lerp(primary, Color.White, 0.8f), onPrimaryContainer = lerp(primary, Color.Black, 0.6f),
            secondaryContainer = lerp(secondary, Color.White, 0.75f), onSecondaryContainer = lerp(secondary, Color.Black, 0.65f),
            background = bg, onBackground = hex(appearance.textPrimary, Color(0xFF25352E)),
            surface = card, onSurface = hex(appearance.textPrimary, Color(0xFF25352E)),
            surfaceVariant = lerp(bg, primary, 0.06f), onSurfaceVariant = hex(appearance.textSecondary, Color(0xFF718078)),
            surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerLow = bg,
            outline = hex(appearance.border, Color(0xFFE0E7E3)), outlineVariant = hex(appearance.border, Color(0xFFE0E7E3)),
            error = hex(appearance.error, Color(0xFFC96B6B)),
        )
    } else {
        val bg = Color(0xFF131A17)
        val card = Color(0xFF1C2521)
        val p = lerp(primary, Color.White, 0.25f)
        darkColorScheme(
            primary = p, onPrimary = Color(ColorUtils.onColor(android.graphics.Color.argb(255, (p.red * 255).toInt(), (p.green * 255).toInt(), (p.blue * 255).toInt()))),
            secondary = lerp(secondary, Color.White, 0.2f), primaryContainer = lerp(primary, bg, 0.6f), onPrimaryContainer = lerp(primary, Color.White, 0.75f),
            secondaryContainer = lerp(secondary, bg, 0.65f), onSecondaryContainer = lerp(secondary, Color.White, 0.75f),
            background = bg, onBackground = Color(0xFFE3ECE7), surface = card, onSurface = Color(0xFFE3ECE7),
            surfaceVariant = Color(0xFF24302B), onSurfaceVariant = Color(0xFFA3B2AA), surfaceContainer = card, surfaceContainerHigh = Color(0xFF222D28),
            surfaceContainerLow = bg, outline = Color(0xFF34423C), outlineVariant = Color(0xFF2C3833), error = lerp(hex(appearance.error, Color(0xFFC96B6B)), Color.White, 0.15f),
        )
    }
    val family = fontFamily(appearance.font)
    val f = appearance.fontScale
    val base = Typography()
    val typography = Typography(
        displayLarge = scaled(base.displayLarge, f, family), displayMedium = scaled(base.displayMedium, f, family), displaySmall = scaled(base.displaySmall, f, family),
        headlineLarge = scaled(base.headlineLarge, f, family), headlineMedium = scaled(base.headlineMedium, f, family), headlineSmall = scaled(base.headlineSmall, f, family),
        titleLarge = scaled(base.titleLarge, f, family), titleMedium = scaled(base.titleMedium, f, family), titleSmall = scaled(base.titleSmall, f, family),
        bodyLarge = scaled(base.bodyLarge, f, family), bodyMedium = scaled(base.bodyMedium, f, family), bodySmall = scaled(base.bodySmall, f, family),
        labelLarge = scaled(base.labelLarge, f, family), labelMedium = scaled(base.labelMedium, f, family), labelSmall = scaled(base.labelSmall, f, family),
    )
    val r = appearance.cornerRadius.dp
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(r / 4), small = RoundedCornerShape(r / 2), medium = RoundedCornerShape(r),
        large = RoundedCornerShape(r * 1.25f), extraLarge = RoundedCornerShape(r * 1.5f),
    )
    val tokens = DFTokens(
        success = hex(appearance.success, Color(0xFF478A68)), warning = hex(appearance.warning, Color(0xFFD6A34F)),
        error = scheme.error, border = scheme.outline, textSecondary = scheme.onSurfaceVariant, card = scheme.surface,
        corner = r, spacing = if (appearance.compact) (appearance.spacing * 0.7f).dp else appearance.spacing.dp,
        compact = appearance.compact, animations = appearance.animations, dark = dark,
    )
    CompositionLocalProvider(LocalTokens provides tokens) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
    }
}
