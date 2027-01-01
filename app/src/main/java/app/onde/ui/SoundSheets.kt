package app.onde.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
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

@Composable
fun SleepSheet(onClose: () -> Unit) {
    val app = LocalApp.current
    val sleep by app.sleep.collectAsStateWithLifecycle()
    Sheet(onClose, "Minuteur de sommeil") {
        when (val s = sleep) {
            null -> {}
            is Sleep.At -> Text("Arrêt dans ${minutesLeft(s)} min", Modifier.padding(start = Gutter, end = Gutter, bottom = 8.dp), color = Onde.primary)
            Sleep.EndOfTrack -> Text("Arrêt à la fin du titre", Modifier.padding(start = Gutter, end = Gutter, bottom = 8.dp), color = Onde.primary)
        }
        listOf(15, 30, 45, 60, 90).forEach { minutes ->
            SheetItem(OndeIcons.timer, "Dans $minutes minutes") {
                app.sleep.value = Sleep.At(SystemClock.elapsedRealtime() + minutes * 60_000L)
                app.messages.tryEmit("La lecture s'arrêtera dans $minutes minutes")
                onClose()
            }
        }
        SheetItem(OndeIcons.note, "À la fin du titre en cours") { app.sleep.value = Sleep.EndOfTrack; onClose() }
        if (sleep != null) SheetItem(OndeIcons.close, "Désactiver le minuteur") { app.sleep.value = null; onClose() }
    }
}

@Composable
fun EqualizerSheet(onClose: () -> Unit) {
    val s = LocalApp.current.settings
    val on by s.equalizer.flow.collectAsStateWithLifecycle()
    val gains by s.eqGains.flow.collectAsStateWithLifecycle()
    Sheet(onClose, "Égaliseur") {
        SwitchSetting("Activer l'égaliseur", "Pousser une bande baisse un peu le volume général, pour éviter la saturation", on) { s.equalizer.value = it }
        PillTabs(EqPreset.entries, EqPreset.entries.find { it.gains == gains }, { it?.label.orEmpty() }) { if (on && it != null) s.eqGains.value = it.gains }
        EQ_BANDS.forEachIndexed { i, hz ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (hz < 1000) "$hz Hz" else "${"%.1f".format(hz / 1000f).removeSuffix(",0").removeSuffix(".0")} kHz", Modifier.width(64.dp), fontSize = 14.sp)
                Range(gains[i].toFloat(), { v ->
                    val db = v.roundToInt()
                    if (db != gains[i]) s.eqGains.value = gains.toMutableList().also { it[i] = db }
                }, Modifier.weight(1f), -EQ_MAX_DB.toFloat()..EQ_MAX_DB.toFloat(), step = 1f, enabled = on)
                Text("${if (gains[i] > 0) "+" else ""}${gains[i]} dB", Modifier.width(52.dp), color = Onde.muted, fontSize = 14.sp, textAlign = TextAlign.End)
            }
        }
    }
}
