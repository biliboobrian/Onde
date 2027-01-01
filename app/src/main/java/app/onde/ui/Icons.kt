package app.onde.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Les icônes du site, tracé pour tracé : ce fichier reprend `web/src/ui/Icon.svelte`. Elles sont dessinées au trait ;
 * celles de lecture sont pleines pour se lire de loin. Une icône ajoutée au site s'ajoute ici sous le même nom.
 */
object OndeIcons {
    private fun vector(d: String, stroke: Boolean, fill: Boolean) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            addPathNodes(d), fill = if (fill) SolidColor(Color.Black) else null, stroke = if (stroke) SolidColor(Color.Black) else null,
            strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()
    private fun stroke(d: String) = lazy { vector(d, stroke = true, fill = false) }
    private fun filled(d: String) = lazy { vector(d, stroke = true, fill = true) }
    private fun solid(d: String) = lazy { vector(d, stroke = false, fill = true) }

    val home by stroke("M4 11l8-7 8 7v9h-5v-6H9v6H4z")
    val android by stroke("M4.5 17a7.5 7.5 0 0 1 15 0zM7.5 6l1.8 3.2M16.5 6l-1.8 3.2M9 13.5h.01M15 13.5h.01")
    val live by stroke("M12 12.5a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3zM12 12.5V21M8.5 14.5a5 5 0 1 1 7 0M5.6 17.4a9 9 0 1 1 12.8 0")
    val search by stroke("M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l4.5 4.5")
    val library by stroke("M6 3h12v18l-6-4-6 4z")
    val settings by stroke("M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4")
    val heart by stroke("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.5A4 4 0 0 1 19 10c0 5.6-7 10-7 10z")
    /** Favori : le même cœur, plein. */
    val heartFilled by filled("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.5A4 4 0 0 1 19 10c0 5.6-7 10-7 10z")
    val more by stroke("M6 12h.01M12 12h.01M18 12h.01")
    val close by stroke("M6 6l12 12M18 6 6 18")
    val back by stroke("M15 5l-7 7 7 7")
    val add by stroke("M12 5v14M5 12h14")
    val check by stroke("M5 12.5l4.5 4.5L19 7.5")
    val shuffle by stroke("M4 7h3l10 10h3M4 17h3l3-3M14 10l3-3h3M18 5l2 2-2 2M18 15l2 2-2 2")
    val repeat by stroke("M17 3l3 3-3 3M20 6H7a3 3 0 0 0-3 3v2M7 21l-3-3 3-3M4 18h13a3 3 0 0 0 3-3v-2")
    val repeatOne by stroke("M17 3l3 3-3 3M20 6H7a3 3 0 0 0-3 3v2M7 21l-3-3 3-3M4 18h13a3 3 0 0 0 3-3v-2M11.5 10.5l1-.7V14")
    val queue by stroke("M4 6h12M4 12h12M4 18h8M20 6v9M18 19a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z")
    val download by stroke("M12 4v11M7 11l5 5 5-5M5 20h14")
    val copy by stroke("M9 9h10v11H9zM5 15V4h10")
    val install by stroke("M12 3v10M8 9l4 4 4-4M4 14v4a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-4")
    val downloaded by stroke("M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8 12.5l3 3 5-6")
    val bolt by stroke("M13 3L5 13h6l-1 8 8-10h-6z")
    val radio by stroke("M12 14.2a2.2 2.2 0 1 0 0-4.4 2.2 2.2 0 0 0 0 4.4zM7.8 16.2a6 6 0 0 1 0-8.4M16.2 7.8a6 6 0 0 1 0 8.4M4.9 19.1a10 10 0 0 1 0-14.2M19.1 4.9a10 10 0 0 1 0 14.2")
    val mic by stroke("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3")
    val car by stroke("M5 11l1.5-4.5A2 2 0 0 1 8.4 5h7.2a2 2 0 0 1 1.9 1.5L19 11M4 11h16a1 1 0 0 1 1 1v5H3v-5a1 1 0 0 1 1-1zM6 17v2M18 17v2M7 14h.01M17 14h.01")
    val route by stroke("M6 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM18 9a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM8 17h6a3 3 0 0 0 0-6h-4a3 3 0 0 1 0-6h6")
    val trash by stroke("M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13")
    val edit by stroke("M4 20h4L19 9l-4-4L4 16zM13 7l4 4")
    val share by stroke("M12 15V4M8 8l4-4 4 4M5 13v6h14v-6")
    val block by stroke("M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM5.6 5.6l12.8 12.8")
    val person by stroke("M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0")
    val timer by stroke("M12 21a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM12 9v4l2.5 2M9 2h6")
    val eq by stroke("M6 4v6M6 14v6M12 4v2M12 10v10M18 4v10M18 18v2M4 12h4M10 8h4M16 16h4")
    val up by stroke("M5 15l7-7 7 7")
    val down by stroke("M5 9l7 7 7-7")
    val right by stroke("M9 5l7 7-7 7")
    val offline by stroke("M3 3l18 18M7 18a4 4 0 0 1-.5-8 6 6 0 0 1 1-2M10.5 6.2A6 6 0 0 1 18 11a3.5 3.5 0 0 1 2 6")
    val logout by stroke("M15 4h4v16h-4M10 8l-4 4 4 4M6 12h10")
    val playlistAdd by stroke("M4 6h12M4 12h8M4 18h8M17 12v8M13 16h8")
    val sort by stroke("M4 6h16M4 12h10M4 18h5")
    val link by stroke("M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1")
    val note by stroke("M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z")
    val apps by stroke("M5 5h4v4H5zM15 5h4v4h-4zM5 15h4v4H5zM15 15h4v4h-4z")
    val sparkle by stroke("M10 4l1.8 4.2L16 10l-4.2 1.8L10 16l-1.8-4.2L4 10l4.2-1.8zM18 14l.9 2.1L21 17l-2.1.9L18 20l-.9-2.1L15 17l2.1-.9z")
    val bars by stroke("M6 10v10M12 4v16M18 13v7")
    val volume by stroke("M4 9.5v5h3.5l4.5 4V5.5l-4.5 4zM15.5 9.5a4 4 0 0 1 0 5M18 7a7.5 7.5 0 0 1 0 10")
    val mute by stroke("M4 9.5v5h3.5l4.5 4V5.5l-4.5 4zM16 9.5l5 5M21 9.5l-5 5")

    val play by solid("M8 5v14l11-7z")
    val pause by solid("M6 19h4V5H6v14zm8-14v14h4V5h-4z")
    val next by solid("M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z")
    val previous by solid("M6 6h2v12H6zm3.5 6l8.5 6V6z")
}
