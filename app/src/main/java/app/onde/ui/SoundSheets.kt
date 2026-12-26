package app.onde.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.playback.EQ_BANDS
import app.onde.playback.EQ_MAX_DB
import app.onde.playback.EqPreset
import app.onde.playback.Sleep
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Minutes restantes, arrondies au-dessus, mises à jour tant que l'élément est affiché. */
@Composable
private fun minutesLeft(sleep: Sleep.At): Int {
    fun now() = ((sleep.time - SystemClock.elapsedRealtime() + 59_999) / 60_000).toInt().coerceAtLeast(1)
    return produceState(now(), sleep) { while (true) { value = now(); delay(5_000) } }.value
}

/** Bouton du lecteur : montre le temps restant quand le minuteur est lancé. */
@Composable
fun SleepButton() {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val sleep by app.sleep.collectAsStateWithLifecycle()
    when (val s = sleep) {
        null -> IconButton({ sheets.sleep = true }) { Icon(Icons.Rounded.Bedtime, "Minuteur de sommeil") }
        else -> TextButton({ sheets.sleep = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Icon(Icons.Rounded.Bedtime, "Minuteur de sommeil actif", Modifier.size(20.dp))
            Text(if (s is Sleep.At) "${minutesLeft(s)} min" else "Fin du titre", Modifier.padding(start = 4.dp), maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepSheet(onClose: () -> Unit) {
    val app = LocalApp.current
    val sleep by app.sleep.collectAsStateWithLifecycle()
    val start = { minutes: Int ->
        app.sleep.value = Sleep.At(SystemClock.elapsedRealtime() + minutes * 60_000L)
        app.messages.tryEmit("La musique s'arrêtera dans $minutes min")
        onClose()
    }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = Gutter).padding(bottom = 24.dp)) {
            Text("Minuteur de sommeil", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                when (val s = sleep) {
                    null -> "Le son baisse doucement avant l'arrêt."
                    is Sleep.At -> "Arrêt dans ${minutesLeft(s)} min"
                    Sleep.EndOfTrack -> "Arrêt à la fin du titre en cours"
                }, Modifier.padding(top = 4.dp, bottom = 12.dp).alpha(0.66f),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 20, 30, 45, 60, 90).forEach { m -> SuggestionChip({ start(m) }, { Text("$m min") }) }
                SuggestionChip({
                    app.sleep.value = Sleep.EndOfTrack
                    app.messages.tryEmit("La musique s'arrêtera à la fin du titre")
                    onClose()
                }, { Text("Fin du titre") })
            }
            if (sleep != null) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (sleep as? Sleep.At)?.let { s -> FilledTonalButton({ app.sleep.value = Sleep.At(s.time + 10 * 60_000) }) { Text("+ 10 min") } }
                TextButton({ app.sleep.value = null; onClose() }) { Text("Désactiver") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EqualizerSheet(onClose: () -> Unit) {
    val s = LocalApp.current.settings
    val on by s.equalizer.flow.collectAsStateWithLifecycle()
    val gains by s.eqGains.flow.collectAsStateWithLifecycle()
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScrollable().padding(horizontal = Gutter).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Égaliseur", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Switch(on, { s.equalizer.value = it })
            }
            FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EqPreset.entries.forEach { p ->
                    FilterChip(on && gains == p.gains, { s.eqGains.value = p.gains; s.equalizer.value = true }, { Text(p.label) })
                }
            }
            EQ_BANDS.forEachIndexed { i, hz ->
                Row(Modifier.alpha(if (on) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (hz < 1000) "$hz Hz" else "${"%.1f".format(hz / 1000f).removeSuffix(",0").removeSuffix(".0")} kHz", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium)
                    val fraction = (gains[i] + EQ_MAX_DB) / (2f * EQ_MAX_DB)
                    val slider = remember { SliderState(fraction) }
                    SideEffect { slider.value = fraction }
                    Slider(slider, { v ->
                        val db = (v * 2 * EQ_MAX_DB).roundToInt() - EQ_MAX_DB
                        if (db != gains[i]) s.eqGains.value = gains.toMutableList().also { it[i] = db }
                        s.equalizer.value = true
                    }, Modifier.weight(1f))
                    Text("${if (gains[i] > 0) "+" else ""}${gains[i]} dB", Modifier.width(56.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(
                "Pousser une bande baisse un peu le volume général, pour éviter la saturation.",
                Modifier.padding(top = 8.dp).alpha(0.66f), style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
