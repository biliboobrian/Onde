package app.onde.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import app.onde.OndeApp
import app.onde.data.ThemeMode
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalApp = staticCompositionLocalOf<OndeApp> { error("OndeApp absent") }
val DefaultSeed = Color(0xFF7A5CFF)

@Composable
fun isDark(): Boolean {
    val mode by LocalApp.current.settings.theme.flow.collectAsStateWithLifecycle()
    return when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
}

@Composable
fun OndeTheme(seed: Color, content: @Composable () -> Unit) {
    val amoled by LocalApp.current.settings.amoled.flow.collectAsStateWithLifecycle()
    val dark = isDark()
    val animatedSeed by animateColorAsState(seed, tween(600), label = "seed")
    val scheme: ColorScheme = remember(animatedSeed, dark, amoled) {
        dynamicColorScheme(seedColor = animatedSeed, isDark = dark, isAmoled = amoled && dark, style = PaletteStyle.TonalSpot)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Couleur dominante de la pochette. */
@Composable
fun rememberCoverSeed(cover: String?): Color {
    val context = LocalContext.current
    var seed by remember { mutableStateOf(DefaultSeed) }
    LaunchedEffect(cover) {
        if (cover.isNullOrEmpty()) { seed = DefaultSeed; return@LaunchedEffect }
        val request = ImageRequest.Builder(context).data(cover).size(128).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        val palette = withContext(Dispatchers.Default) { Palette.from(bitmap).generate() }
        val swatch = palette.vibrantSwatch ?: palette.lightVibrantSwatch ?: palette.dominantSwatch
        seed = swatch?.let { Color(it.rgb) } ?: DefaultSeed
    }
    return seed
}
