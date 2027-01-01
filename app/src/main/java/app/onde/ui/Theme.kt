package app.onde.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.OndeApp
import app.onde.data.ThemeMode
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

val LocalApp = staticCompositionLocalOf<OndeApp> { error("OndeApp absent") }

/** Teinte de l'interface quand aucune pochette ne la donne : la même que celle du site. */
const val DefaultSeed = 252f

/**
 * Les couleurs du site, sous les mêmes noms que dans sa feuille de style (`app.css`) : toutes dérivent d'une seule
 * teinte, celle de la pochette en cours. Un changement de couleur se fait des deux côtés à la fois.
 */
data class OndeColors(
    val bg: Color, val surface: Color, val surface2: Color, val primary: Color, val onPrimary: Color,
    val container: Color, val text: Color, val muted: Color, val danger: Color,
)

private fun hsl(h: Float, s: Int, l: Int) = Color.hsl(((h % 360) + 360) % 360, s / 100f, l / 100f)

fun ondeColors(h: Float, dark: Boolean, amoled: Boolean) = when {
    !dark -> OndeColors(
        bg = hsl(h, 35, 97), surface = hsl(h, 30, 92), surface2 = hsl(h, 28, 86), primary = hsl(h, 55, 40), onPrimary = Color.White,
        container = hsl(h, 60, 86), text = hsl(h, 30, 10), muted = hsl(h, 10, 36), danger = Color(0xFFB3261E),
    )
    else -> OndeColors(
        bg = if (amoled) Color.Black else hsl(h, 14, 7), surface = if (amoled) hsl(h, 10, 8) else hsl(h, 14, 12),
        surface2 = if (amoled) hsl(h, 10, 14) else hsl(h, 14, 18), primary = hsl(h, 85, 80), onPrimary = hsl(h, 60, 14),
        container = hsl(h, 35, 24), text = hsl(h, 25, 94), muted = hsl(h, 10, 68), danger = Color(0xFFFF8A80),
    )
}

val LocalOnde = staticCompositionLocalOf { ondeColors(DefaultSeed, dark = true, amoled = false) }

/** Les couleurs du site, à utiliser de préférence à celles de Material. */
val Onde: OndeColors @Composable @ReadOnlyComposable get() = LocalOnde.current

@Composable
fun isDark(): Boolean {
    val mode by LocalApp.current.settings.theme.flow.collectAsStateWithLifecycle()
    return when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
}

/** Les composants Material (fenêtres, menus, champs) prennent les couleurs du site. */
private fun OndeColors.scheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = onPrimary, primaryContainer = container, onPrimaryContainer = text, inversePrimary = onPrimary,
        secondary = primary, onSecondary = onPrimary, secondaryContainer = container, onSecondaryContainer = text,
        tertiary = primary, onTertiary = onPrimary, tertiaryContainer = container, onTertiaryContainer = text,
        background = bg, onBackground = text, surface = bg, onSurface = text, surfaceVariant = surface2, onSurfaceVariant = muted,
        surfaceTint = bg, inverseSurface = text, inverseOnSurface = bg, error = danger, onError = bg, outline = muted, outlineVariant = surface2,
        surfaceBright = surface2, surfaceDim = bg, surfaceContainerLowest = bg, surfaceContainerLow = surface, surfaceContainer = surface,
        surfaceContainerHigh = surface, surfaceContainerHighest = surface2,
    )
}

/** Le texte du site : 16 px, interligne 1,4, sans l'espacement que Material ajoute entre les lettres. */
private val OndeTypography = Typography().run {
    fun TextStyle.plain() = copy(letterSpacing = 0.sp)
    copy(
        displayLarge = displayLarge.plain(), displayMedium = displayMedium.plain(), displaySmall = displaySmall.plain(),
        headlineLarge = headlineLarge.plain(), headlineMedium = headlineMedium.plain(), headlineSmall = headlineSmall.plain(),
        titleLarge = titleLarge.plain(), titleMedium = titleMedium.plain(), titleSmall = titleSmall.plain(),
        bodyLarge = bodyLarge.copy(letterSpacing = 0.sp, lineHeight = 22.4.sp), bodyMedium = bodyMedium.copy(letterSpacing = 0.sp, lineHeight = 19.6.sp),
        bodySmall = bodySmall.plain(), labelLarge = labelLarge.plain(), labelMedium = labelMedium.plain(), labelSmall = labelSmall.plain(),
    )
}

/** [seed] est la teinte de l'interface, en degrés. */
@Composable
fun OndeTheme(seed: Float, content: @Composable () -> Unit) {
    val amoled by LocalApp.current.settings.amoled.flow.collectAsStateWithLifecycle()
    val dark = isDark()
    val hue by animateFloatAsState(seed, tween(600), label = "teinte")
    val colors = remember(hue, dark, amoled) { ondeColors(hue, dark, amoled) }
    CompositionLocalProvider(LocalOnde provides colors) {
        MaterialTheme(colorScheme = remember(colors, dark) { colors.scheme(dark) }, typography = OndeTypography, content = content)
    }
}

/**
 * Teinte de la pochette, calculée comme sur le site : la moyenne des teintes de l'image réduite à 24 points de côté,
 * pondérée par leur saturation pour que les gris ne comptent pas. Une image sans couleur franche garde la teinte habituelle.
 */
@Composable
fun rememberCoverSeed(cover: String?): Float {
    val context = LocalContext.current
    var seed by remember { mutableFloatStateOf(DefaultSeed) }
    LaunchedEffect(cover) {
        if (cover.isNullOrEmpty()) { seed = DefaultSeed; return@LaunchedEffect }
        val request = ImageRequest.Builder(context).data(cover).size(24, 24).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        seed = withContext(Dispatchers.Default) {
            val side = 24
            val small = android.graphics.Bitmap.createScaledBitmap(bitmap, side, side, true)
            val pixels = IntArray(side * side).also { small.getPixels(it, 0, side, 0, 0, side, side) }
            var x = 0.0
            var y = 0.0
            for (p in pixels) {
                val r = (p shr 16 and 255) / 255.0; val g = (p shr 8 and 255) / 255.0; val b = (p and 255) / 255.0
                val max = maxOf(r, g, b); val d = max - minOf(r, g, b)
                if (d < 0.08) continue
                val h = (if (max == r) ((g - b) / d) % 6 else if (max == g) (b - r) / d + 2 else (r - g) / d + 4) * Math.PI / 3
                x += cos(h) * d
                y += sin(h) * d
            }
            if (hypot(x, y) > 4) ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat() else DefaultSeed
        }
    }
    return seed
}
