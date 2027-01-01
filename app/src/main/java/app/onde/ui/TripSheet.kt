package app.onde.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.moods
import app.onde.data.Track

private const val MINE = "Mes goûts"

@Composable
fun TripSheet(listened: List<Track>, onClose: () -> Unit) {
    val app = LocalApp.current
    val network by app.network.flow.collectAsStateWithLifecycle()
    val high by app.settings.highQuality.flow.collectAsStateWithLifecycle()
    val mine = remember(listened) { listened.filter { it.duration < 15 * 60 }.distinctBy { it.artist } }
    var name by remember { mutableStateOf("") }
    var hours by remember { mutableIntStateOf(2) }
    var style by remember { mutableStateOf(if (mine.isEmpty()) moods.first().name else MINE) }
    // Environ 1,2 Mo par minute en haute qualité, 0,55 sinon.
    val size = (hours * 60 * if (high) 1.2f else 0.55f).toInt()

    Sheet(onClose, "Préparer un trajet") {
        Text(
            "Onde compose une playlist de la durée du trajet et la garde hors-ligne : environ $size Mo à télécharger" +
                if (network.metered) ", en données mobiles. Préfère le Wi-Fi si tu peux." else ".",
            Modifier.padding(horizontal = Gutter), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp,
        )
        Field(name, { name = it.take(60) }, "Destination (ex. Lyon)", Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 12.dp))
        Label("Durée")
        Chips { listOf(1, 2, 3, 4, 5, 6, 8).forEach { h -> Pill("$h h", hours == h) { hours = h } } }
        Label("Style")
        Chips {
            if (mine.isNotEmpty()) Pill(MINE, style == MINE) { style = MINE }
            moods.forEach { mood -> Pill(mood.name, style == mood.name) { style = mood.name } }
        }
        Btn(if (network.online) "Préparer" else "Pas de réseau", {
            val mood = moods.find { it.name == style }
            app.trips.prepare(name.trim().ifEmpty { "Route" }, hours) {
                if (mood != null) app.radios.forStyle(mood.seeds) else app.radios.blend(mine.shuffled().take(4))
            }
            onClose()
        }, Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp), icon = OndeIcons.route, enabled = network.online)
    }
}
