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

private const val MINE = "Ce que j'écoute"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TripSheet(listened: List<Track>, onClose: () -> Unit) {
    val app = LocalApp.current
    val network by app.network.flow.collectAsStateWithLifecycle()
    val high by app.settings.highQuality.flow.collectAsStateWithLifecycle()
    val mine = remember(listened) { listened.filter { it.duration < 15 * 60 }.distinctBy { it.artist } }
    var hours by remember { mutableIntStateOf(2) }
    var style by remember { mutableStateOf(if (mine.isEmpty()) moods.first().name else MINE) }
    // Environ 1,2 Mo par minute en haute qualité, 0,55 sinon.
    val size = (hours * 60 * if (high) 1.2f else 0.55f).toInt()

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.weight(1f, fill = false).verticalScrollable()) {
            Text("Préparer un trajet", Modifier.padding(horizontal = Gutter), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Durée", Modifier.padding(start = Gutter, top = 16.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.primary)
            PillTabs(listOf(1, 2, 4, 6), hours, { "$it h" }) { hours = it }
            Text("Musique", Modifier.padding(start = Gutter, top = 16.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary)
            FlowRow(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val names = (if (mine.isEmpty()) emptyList() else listOf(MINE)) + moods.map { it.name }
                names.forEach { name -> FilterChip(style == name, { style = name }, { Text(name) }) }
            }
        }
        Text(
            "Environ $size Mo" + if (network.metered) ", en données mobiles. Préfère le Wi-Fi si tu peux." else ". Le résultat apparaît dans tes playlists.",
            Modifier.padding(horizontal = Gutter, vertical = 12.dp).alpha(0.66f), style = MaterialTheme.typography.bodyMedium,
        )
        Button({
            val mood = moods.find { it.name == style }
            app.trips.prepare(style, hours) {
                if (mood != null) app.radios.forStyle(mood.seeds) else app.radios.blend(mine.shuffled().take(4))
            }
            onClose()
        }, Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, bottom = 16.dp), enabled = network.online) {
            Text(if (network.online) "Télécharger $hours h de musique" else "Pas de réseau")
        }
    }
}
