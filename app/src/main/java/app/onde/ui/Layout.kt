package app.onde.ui

import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Forme de l'écran. Téléphone : barre d'onglets en bas et lecteur qui se déploie.
 * Tablette et télévision : onglets dans un rail à gauche, et lecteur fixe à droite quand la place le permet.
 */
data class Layout(
    /** Onglets à gauche plutôt qu'en bas. */
    val rail: Boolean = false,
    /** Lecteur toujours visible à droite, sans mini-lecteur. */
    val panel: Boolean = false,
    /** Télévision : tout se fait à la télécommande. */
    val tv: Boolean = false,
    /** Largeur laissée aux écrans, rail et lecteur déduits. */
    val width: Dp = 360.dp,
) {
    companion object {
        val Rail = 80.dp
        val Panel = 400.dp

        fun of(width: Dp, height: Dp, tv: Boolean, playing: Boolean): Layout {
            val rail = width >= 600.dp
            val panel = width >= 840.dp && height >= 480.dp
            return Layout(rail, panel, tv, width - (if (rail) Rail else 0.dp) - (if (panel && playing) Panel else 0.dp))
        }
    }
}

val LocalLayout = compositionLocalOf { Layout() }

/** L'élément sélectionné à la télécommande doit se voir de loin. */
@OptIn(ExperimentalMaterial3Api::class)
val TvRipple = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.3f, hoveredAlpha = 0.08f, pressedAlpha = 0.16f))
