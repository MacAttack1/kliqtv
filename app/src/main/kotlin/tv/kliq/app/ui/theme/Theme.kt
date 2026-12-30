package tv.kliq.app.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tv.kliq.app.R
import tv.kliq.app.data.Accent
import tv.kliq.app.data.ThemeMode

enum class FormFactor { TV, PHONE, TABLET; val isTv get() = this == TV; val isTouch get() = this != TV }

/**
 * Graphite neutrals with one warm signal colour, taken from the backlit dial of a hi-fi tuner. The
 * accent marks only what is live or selected. Focus is a solid light plate, readable across a room.
 */
@Immutable
data class KliqColors(
    val dark: Boolean,
    val background: Color, val surface: Color, val raised: Color, val line: Color,
    val text: Color, val muted: Color,
    val accent: Color, val onAccent: Color,
    /** Accent dark enough for text on a light background. The same as [accent] in the dark theme. */
    val accentText: Color,
    val focus: Color, val onFocus: Color, val onFocusMuted: Color,
    val danger: Color, val scrim: Color,
)

private class AccentPair(val bright: Color, val deep: Color)
private val accents = mapOf(
    Accent.AMBER to AccentPair(Color(0xFFFFB547), Color(0xFF8A5200)), Accent.TIDE to AccentPair(Color(0xFF6FD3C7), Color(0xFF0B6B60)), Accent.IRIS to AccentPair(Color(0xFFB3A6FF), Color(0xFF5642B8)),
    Accent.CORAL to AccentPair(Color(0xFFFF9580), Color(0xFFA83A22)), Accent.SKY to AccentPair(Color(0xFF85C6FF), Color(0xFF125E9C)),
)
fun accentSwatch(accent: Accent) = accents.getValue(accent).bright

fun kliqColors(dark: Boolean, accent: Accent): KliqColors {
    val a = accents.getValue(accent)
    return if (dark) KliqColors(true, Color(0xFF14171C), Color(0xFF1C2027), Color(0xFF282D36), Color(0xFF343A45), Color(0xFFF1F3F6), Color(0xFFA6AEBB), a.bright, Color(0xFF17130A), a.bright, Color(0xFFF1F3F6), Color(0xFF14171C), Color(0xFF4A515D), Color(0xFFFF8A7A), Color(0xB3101216))
    else KliqColors(false, Color(0xFFF3F4F7), Color(0xFFFFFFFF), Color(0xFFE6E9EF), Color(0xFFD3D8E0), Color(0xFF171A20), Color(0xFF565E6B), a.bright, Color(0xFF17130A), a.deep, Color(0xFF1C2027), Color(0xFFF7F8FA), Color(0xFFB9C0CB), Color(0xFFB3261E), Color(0x99101216))
}

val Archivo = FontFamily(Font(R.font.archivo_regular, FontWeight.Normal), Font(R.font.archivo_medium, FontWeight.Medium), Font(R.font.archivo_semibold, FontWeight.SemiBold))
/** The wide cut is KLIQ TV's voice: screen titles and channel names in large sizes, nowhere else. */
val ArchivoExpanded = FontFamily(Font(R.font.archivo_expanded_bold, FontWeight.Bold))

/** Times and channel numbers use figures of equal width so columns line up. */
private const val TABULAR = "tnum"

@Immutable
data class KliqType(val display: TextStyle, val title: TextStyle, val heading: TextStyle, val item: TextStyle, val body: TextStyle, val label: TextStyle, val small: TextStyle, val time: TextStyle)

private fun type(tv: Boolean): KliqType {
    fun s(size: Int, line: Int, w: FontWeight = FontWeight.Normal, family: FontFamily = Archivo, features: String? = null) = TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = w, fontFeatureSettings = features)
    return if (tv) KliqType(s(34, 40, FontWeight.Bold, ArchivoExpanded), s(22, 28, FontWeight.Bold, ArchivoExpanded), s(17, 22, FontWeight.SemiBold), s(16, 20, FontWeight.Medium), s(15, 21), s(14, 18, FontWeight.Medium), s(13, 17), s(13, 17, FontWeight.Medium, features = TABULAR))
    else KliqType(s(32, 38, FontWeight.Bold, ArchivoExpanded), s(22, 28, FontWeight.Bold, ArchivoExpanded), s(17, 23, FontWeight.SemiBold), s(16, 21, FontWeight.Medium), s(15, 22), s(14, 19, FontWeight.Medium), s(13, 18), s(13, 18, FontWeight.Medium, features = TABULAR))
}

object Space { val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 24.dp; val xxl = 40.dp }
object Shapes {
    /** Corner size follows the size of the object, so a chip and a dialog do not share a radius. */
    val small = RoundedCornerShape(6.dp); val medium = RoundedCornerShape(10.dp); val large = RoundedCornerShape(18.dp)
}

val LocalKliqColors = staticCompositionLocalOf { kliqColors(true, Accent.AMBER) }
val LocalKliqType = staticCompositionLocalOf { type(false) }
val LocalFormFactor = staticCompositionLocalOf { FormFactor.PHONE }

object Kliq {
    val colors: KliqColors @Composable @ReadOnlyComposable get() = LocalKliqColors.current
    val type: KliqType @Composable @ReadOnlyComposable get() = LocalKliqType.current
    val form: FormFactor @Composable @ReadOnlyComposable get() = LocalFormFactor.current
}

fun isTelevision(context: Context): Boolean =
    (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature("android.software.leanback") || context.packageManager.hasSystemFeature("amazon.hardware.fire_tv")

@Composable
fun rememberFormFactor(): FormFactor {
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    val smallest = LocalConfiguration.current.smallestScreenWidthDp
    return when { tv -> FormFactor.TV; smallest >= 600 -> FormFactor.TABLET; else -> FormFactor.PHONE }
}

@Composable
fun KliqTheme(mode: ThemeMode, accent: Accent, form: FormFactor = rememberFormFactor(), content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
    val colors = remember(dark, accent) { kliqColors(dark, accent) }
    val type = remember(form) { type(form.isTv) }
    val scheme = remember(colors) {
        (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = colors.accentText, onPrimary = if (dark) colors.onAccent else Color.White, background = colors.background, onBackground = colors.text, surface = colors.surface, onSurface = colors.text,
            surfaceVariant = colors.raised, onSurfaceVariant = colors.muted, outline = colors.line, error = colors.danger, surfaceContainerHigh = colors.surface, surfaceContainerLow = colors.surface,
        )
    }
    CompositionLocalProvider(LocalKliqColors provides colors, LocalKliqType provides type, LocalFormFactor provides form) {
        MaterialTheme(colorScheme = scheme) { CompositionLocalProvider(LocalContentColor provides colors.text, content = content) }
    }
}
