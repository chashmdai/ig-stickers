package app.igstickers.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.igstickers.R

/**
 * Neutros sin tinte para no alterar cómo se percibe la imagen, y un solo color propio:
 * el verde petróleo del papel protector, reservado para lo que está seleccionado.
 */
@Immutable
class Palette(
    val background: Color,
    val surface: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val danger: Color,
    val checkerA: Color,
    val checkerB: Color,
    val isDark: Boolean,
)

private val Light = Palette(
    background = Color(0xFFF1F3F2), surface = Color(0xFFFFFFFF), raised = Color(0xFFE2E6E4),
    ink = Color(0xFF121413), muted = Color(0xFF58605D), accent = Color(0xFF0C5A54), onAccent = Color(0xFFFFFFFF),
    danger = Color(0xFFA8281E), checkerA = Color(0xFFFFFFFF), checkerB = Color(0xFFE6E9E8), isDark = false,
)

private val Dark = Palette(
    background = Color(0xFF000000), surface = Color(0xFF1B1B1B), raised = Color(0xFF2C2C2C),
    ink = Color(0xFFF6F6F6), muted = Color(0xFFA6A6A6), accent = Color(0xFF8FD6CC), onAccent = Color(0xFF00302C),
    danger = Color(0xFFFFB3A8), checkerA = Color(0xFF2A2A2A), checkerB = Color(0xFF202020), isDark = true,
)

val LocalPalette = staticCompositionLocalOf { Light }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Instrument = FontFamily(
    listOf(400, 500, 600).map {
        Font(R.font.instrument_sans, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

object Type {
    val title = TextStyle(fontFamily = Instrument, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.015).em)
    val heading = TextStyle(fontFamily = Instrument, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp, letterSpacing = (-0.005).em)
    val body = TextStyle(fontFamily = Instrument, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp)
    val button = TextStyle(fontFamily = Instrument, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
    val label = TextStyle(fontFamily = Instrument, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp)
    val small = TextStyle(fontFamily = Instrument, fontWeight = FontWeight.Medium, fontSize = 12.5.sp, lineHeight = 16.sp)
    /** Cifras de ancho fijo: la duración no baila mientras se ajusta. */
    val figures = label.copy(fontFeatureSettings = "tnum")
}

@Composable
fun StickerTheme(content: @Composable () -> Unit) {
    val palette = if (isSystemInDarkTheme()) Dark else Light
    val base = if (palette.isDark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = palette.accent, onPrimary = palette.onAccent, background = palette.background,
            surface = palette.surface, surfaceContainerLow = palette.surface, surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surface, onSurface = palette.ink, onBackground = palette.ink,
            onSurfaceVariant = palette.muted, error = palette.danger, scrim = Color.Black,
        ),
    ) {
        CompositionLocalProvider(
            LocalPalette provides palette,
            LocalContentColor provides palette.ink,
            LocalTextStyle provides Type.body,
            content = content,
        )
    }
}
