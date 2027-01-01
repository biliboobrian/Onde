package app.onde.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

/**
 * Volume du téléphone pour la musique : le même que celui des boutons de l'appareil, qui déplacent aussi ce curseur.
 * Le haut-parleur coupe le son, puis rétablit le volume d'avant.
 */
@Composable
fun VolumeRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableIntStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    var before by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        // Boutons de l'appareil, autoradio, autre app : le curseur suit.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) { level = audio.getStreamVolume(AudioManager.STREAM_MUSIC) }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    fun set(value: Int) {
        // Refusé par certains modes « Ne pas déranger » : le curseur reste alors où le téléphone l'a laissé.
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, value.coerceIn(0, max), 0) }
        level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    }
    Row(modifier.fillMaxWidth().offset(x = (-10).dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IconBtn(if (level > 0) OndeIcons.volume else OndeIcons.mute, if (level > 0) "Couper le son" else "Rétablir le son",
            { if (level > 0) { before = level; set(0) } else set(before.takeIf { it > 0 } ?: (max / 2)) })
        Range(level.toFloat(), { set(Math.round(it)) }, Modifier.weight(1f), 0f..max.toFloat(), step = 1f)
        Text("${Math.round(level * 100f / max)} %", Modifier.width(48.dp), color = Onde.muted, fontSize = 14.sp, textAlign = TextAlign.End)
    }
}
