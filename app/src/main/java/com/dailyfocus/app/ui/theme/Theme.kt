package com.dailyfocus.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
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
    /** Accent for "play/start" controls. */
    val go: Color = Color(0xFF4CC38A),
    /** Accent for "pause/stop" controls. */
    val stop: Color = Color(0xFFF2545B),
    /** Gradient used by hero cards. */
    val heroStart: Color = Color(0xFF568B75),
    val heroEnd: Color = Color(0xFF86B6A0),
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

/** Scaled style with word-friendly line breaking: balanced lines, hyphenation instead of mid-word splits. */
private fun scaled(t: TextStyle, f: Float, family: FontFamily, heading: Boolean = false) = t.copy(
    fontSize = t.fontSize * f, lineHeight = t.lineHeight * f, fontFamily = family,
    lineBreak = if (heading) LineBreak.Heading else LineBreak.Paragraph,
    hyphens = Hyphens.Auto,
)

/** Labels (buttons, chips, tabs) are short: break only between words and never hyphenate. */
private fun label(t: TextStyle, f: Float, family: FontFamily) = t.copy(
    fontSize = t.fontSize * f, lineHeight = t.lineHeight * f, fontFamily = family,
    lineBreak = LineBreak.Simple, hyphens = Hyphens.None,
)

private fun onColorFor(c: Color): Color =
    Color(ColorUtils.onColor(android.graphics.Color.argb(255, (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())))

// --------------------------------------------------------------------------- presets

/** "Focus" preset: navy dark / clean white light with a blue accent. */
private object FocusPalette {
    val blue = Color(0xFF5B85EB)
    val green = Color(0xFF4CC38A)
    val red = Color(0xFFF2545B)
    val yellow = Color(0xFFF7C244)
    val orange = Color(0xFFF5953A)
    val purple = Color(0xFF8B6CF2)
    val teal = Color(0xFF2DB3C5)

    fun scheme(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
        primary = blue, onPrimary = Color.White,
        primaryContainer = Color(0xFF34406B), onPrimaryContainer = Color(0xFFDCE4FF),
        secondary = green, onSecondary = Color.White,
        secondaryContainer = Color(0xFF2E4A44), onSecondaryContainer = Color(0xFFCFF3E2),
        background = Color(0xFF1F2035), onBackground = Color(0xFFF4F5FA),
        surface = Color(0xFF282A42), onSurface = Color(0xFFF4F5FA),
        surfaceVariant = Color(0xFF33354F), onSurfaceVariant = Color(0xFF9EA1BD),
        surfaceContainer = Color(0xFF282A42), surfaceContainerHigh = Color(0xFF2E3049), surfaceContainerLow = Color(0xFF1F2035),
        surfaceContainerHighest = Color(0xFF33354F), surfaceContainerLowest = Color(0xFF1A1B2E),
        outline = Color(0xFF3B3D5A), outlineVariant = Color(0xFF34364F),
        error = red, onError = Color.White,
    ) else lightColorScheme(
        primary = blue, onPrimary = Color.White,
        primaryContainer = Color(0xFFE6EDFF), onPrimaryContainer = Color(0xFF1E3576),
        secondary = green, onSecondary = Color.White,
        secondaryContainer = Color(0xFFDDF5EA), onSecondaryContainer = Color(0xFF145A3A),
        background = Color(0xFFF7F8FC), onBackground = Color(0xFF1D1E2C),
        surface = Color.White, onSurface = Color(0xFF1D1E2C),
        surfaceVariant = Color(0xFFEFF1F7), onSurfaceVariant = Color(0xFF8A8CA3),
        surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerLow = Color(0xFFF7F8FC),
        surfaceContainerHighest = Color(0xFFEFF1F7), surfaceContainerLowest = Color.White,
        outline = Color(0xFFE6E8F0), outlineVariant = Color(0xFFEDEFF5),
        error = red, onError = Color.White,
    )

    fun tokens(dark: Boolean, base: DFTokens) = base.copy(
        success = green, warning = yellow, error = red, go = green, stop = red,
        productive = blue, breakColor = yellow, gym = green, entertainment = purple, personal = teal,
        routine = orange, idle = red.copy(alpha = 0.85f), excluded = if (dark) Color(0xFF5A5D7A) else Color(0xFFC5C8D6),
        heroStart = Color(0xFF5B85EB), heroEnd = Color(0xFF7FA2F5),
    )
}

private fun calmOrCustomScheme(a: Appearance, dark: Boolean): ColorScheme {
    val primary = hex(a.primary, Color(0xFF568B75))
    val secondary = hex(a.secondary, Color(0xFF86B6A0))
    return if (!dark) {
        val bg = hex(a.background, Color(0xFFF4F7F5))
        val card = hex(a.cardBackground, Color.White)
        lightColorScheme(
            primary = primary, onPrimary = onColorFor(primary), secondary = secondary, onSecondary = onColorFor(secondary),
            primaryContainer = lerp(primary, Color.White, 0.8f), onPrimaryContainer = lerp(primary, Color.Black, 0.6f),
            secondaryContainer = lerp(secondary, Color.White, 0.75f), onSecondaryContainer = lerp(secondary, Color.Black, 0.65f),
            background = bg, onBackground = hex(a.textPrimary, Color(0xFF25352E)),
            surface = card, onSurface = hex(a.textPrimary, Color(0xFF25352E)),
            surfaceVariant = lerp(bg, primary, 0.06f), onSurfaceVariant = hex(a.textSecondary, Color(0xFF718078)),
            surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerLow = bg,
            outline = hex(a.border, Color(0xFFE0E7E3)), outlineVariant = hex(a.border, Color(0xFFE0E7E3)),
            error = hex(a.error, Color(0xFFC96B6B)),
        )
    } else {
        val bg = Color(0xFF131A17)
        val card = Color(0xFF1C2521)
        val p = lerp(primary, Color.White, 0.25f)
        darkColorScheme(
            primary = p, onPrimary = onColorFor(p),
            secondary = lerp(secondary, Color.White, 0.2f), primaryContainer = lerp(primary, bg, 0.6f), onPrimaryContainer = lerp(primary, Color.White, 0.75f),
            secondaryContainer = lerp(secondary, bg, 0.65f), onSecondaryContainer = lerp(secondary, Color.White, 0.75f),
            background = bg, onBackground = Color(0xFFE3ECE7), surface = card, onSurface = Color(0xFFE3ECE7),
            surfaceVariant = Color(0xFF24302B), onSurfaceVariant = Color(0xFFA3B2AA), surfaceContainer = card, surfaceContainerHigh = Color(0xFF222D28),
            surfaceContainerLow = bg, outline = Color(0xFF34423C), outlineVariant = Color(0xFF2C3833), error = lerp(hex(a.error, Color(0xFFC96B6B)), Color.White, 0.15f),
        )
    }
}

@Composable
fun DailyFocusTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val preset = appearance.preset
    val scheme = if (preset == "focus") FocusPalette.scheme(dark) else calmOrCustomScheme(if (preset == "calm") Appearance(themeMode = appearance.themeMode) else appearance, dark)

    val family = fontFamily(appearance.font)
    val f = appearance.fontScale
    val base = Typography()
    val typography = Typography(
        displayLarge = scaled(base.displayLarge, f, family, heading = true), displayMedium = scaled(base.displayMedium, f, family, heading = true), displaySmall = scaled(base.displaySmall, f, family, heading = true),
        headlineLarge = scaled(base.headlineLarge, f, family, heading = true), headlineMedium = scaled(base.headlineMedium, f, family, heading = true), headlineSmall = scaled(base.headlineSmall, f, family, heading = true),
        titleLarge = scaled(base.titleLarge, f, family, heading = true), titleMedium = scaled(base.titleMedium, f, family, heading = true), titleSmall = scaled(base.titleSmall, f, family, heading = true),
        bodyLarge = scaled(base.bodyLarge, f, family), bodyMedium = scaled(base.bodyMedium, f, family), bodySmall = scaled(base.bodySmall, f, family),
        labelLarge = label(base.labelLarge, f, family), labelMedium = label(base.labelMedium, f, family), labelSmall = label(base.labelSmall, f, family),
    )
    val r = appearance.cornerRadius.dp
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(r / 4), small = RoundedCornerShape(r / 2), medium = RoundedCornerShape(r),
        large = RoundedCornerShape(r * 1.25f), extraLarge = RoundedCornerShape(r * 1.5f),
    )
    val baseTokens = DFTokens(
        success = hex(appearance.success, Color(0xFF478A68)), warning = hex(appearance.warning, Color(0xFFD6A34F)),
        error = scheme.error, border = scheme.outline, textSecondary = scheme.onSurfaceVariant, card = scheme.surface,
        corner = r, spacing = if (appearance.compact) (appearance.spacing * 0.7f).dp else appearance.spacing.dp,
        compact = appearance.compact, animations = appearance.animations, dark = dark,
        heroStart = scheme.primary, heroEnd = lerp(scheme.primary, scheme.secondary, 0.6f),
    )
    val tokens = if (preset == "focus") FocusPalette.tokens(dark, baseTokens) else baseTokens
    CompositionLocalProvider(LocalTokens provides tokens) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
    }
}
