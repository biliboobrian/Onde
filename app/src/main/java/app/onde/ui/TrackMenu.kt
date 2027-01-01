package app.onde.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.Track
import app.onde.data.trackUrl
import app.onde.data.sourceName
import kotlinx.coroutines.launch

/** Feuilles modales accessibles depuis tous les écrans. */
class Sheets {
    var menu by mutableStateOf<Track?>(null)
    var removeFrom by mutableStateOf<Long?>(null)
    /** Ouvre la page d'un artiste, depuis n'importe où. */
    var openArtist: (String) -> Unit = {}
    /** Déploie l'écran de lecture. */
    var openPlayer: () -> Unit = {}
    var addToPlaylist by mutableStateOf<List<Track>?>(null)
    var sleep by mutableStateOf(false)
    var equalizer by mutableStateOf(false)
    /** Onglet de la bibliothèque, pour y arriver depuis l'accueil. */
    var libraryTab by mutableIntStateOf(0)

    fun open(track: Track, playlistId: Long? = null) { removeFrom = playlistId; menu = track }
}

val LocalSheets = staticCompositionLocalOf<Sheets> { error("Sheets absent") }

@Composable
fun SheetHost(sheets: Sheets) {
    sheets.menu?.let { TrackMenu(it, sheets) }
    sheets.addToPlaylist?.let { AddToPlaylist(it) { sheets.addToPlaylist = null } }
    if (sheets.sleep) SleepSheet { sheets.sleep = false }
    if (sheets.equalizer) EqualizerSheet { sheets.equalizer = false }
}

@Composable
fun MenuItem(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) = SheetItem(icon, label, danger = danger, onClick = onClick)

@Composable
private fun TrackMenu(track: Track, sheets: Sheets) {
    val app = LocalApp.current
    val context = LocalContext.current
    val saved by remember(track.id) { app.library.track(track.id) }.collectAsStateWithLifecycle(null)
    val liked = (saved?.likedAt ?: 0) > 0
    val offline = saved?.offline == true
    val close = { sheets.menu = null }
    Sheet(close) {
        Row(Modifier.padding(start = Gutter, end = Gutter, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(track.cover, Modifier.size(56.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(track.artist, sourceName(track.id)).filter { it.isNotEmpty() }.joinToString(" · "), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        MenuItem(OndeIcons.playlistAdd, "Lire juste après") { app.player.playNext(listOf(track)); close() }
        MenuItem(OndeIcons.queue, "Ajouter à la file d'attente") { app.player.enqueue(listOf(track)); close() }
        MenuItem(OndeIcons.radio, "Lancer une radio à partir de ce titre") { app.player.startRadio(track); close() }
        MenuItem(OndeIcons.add, "Ajouter à une playlist") { sheets.addToPlaylist = listOf(track); close() }
        MenuItem(OndeIcons.heart, if (liked) "Retirer des favoris" else "Ajouter aux favoris") { app.scope.launch { app.library.setLiked(track, !liked) }; close() }
        MenuItem(if (offline) OndeIcons.offline else OndeIcons.download, if (offline) "Ne plus garder hors-ligne" else "Garder hors-ligne") {
            app.scope.launch { app.library.setOffline(track, !offline) }; close()
        }
        if (track.artist.isNotEmpty()) MenuItem(OndeIcons.person, "Voir ${track.artist}") { close(); sheets.openArtist(track.artist) }
        MenuItem(OndeIcons.share, "Partager") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, trackUrl(track.id))
            context.startActivity(Intent.createChooser(send, null))
            close()
        }
        sheets.removeFrom?.let { id ->
            MenuItem(OndeIcons.trash, "Retirer de la playlist") { app.scope.launch { app.library.removeFromPlaylist(id, track.id) }; close() }
        }
        MenuItem(OndeIcons.block, "Ne plus proposer ce titre", danger = true) { app.player.block(track, wholeArtist = false); close() }
        if (track.artist.isNotEmpty())
            MenuItem(OndeIcons.block, "Ne plus proposer ${track.artist}", danger = true) { app.player.block(track, wholeArtist = true); close() }
    }
}

@Composable
private fun AddToPlaylist(tracks: List<Track>, onClose: () -> Unit) {
    val app = LocalApp.current
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(null)
    val mixId by app.settings.mixId.flow.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    Sheet(onClose, "Ajouter à une playlist", scroll = false) {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            item { MenuItem(OndeIcons.add, "Nouvelle playlist") { creating = true } }
            items(playlists.orEmpty().filter { it.id != mixId }, { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable {
                        app.scope.launch {
                            val added = app.library.addToPlaylist(p.id, tracks)
                            app.messages.emit(if (added > 0) "Ajouté à « ${p.name} »" else "Déjà dans « ${p.name} »")
                        }
                        onClose()
                    }.padding(horizontal = Gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Cover(p.cover, Modifier.size(44.dp), OndeIcons.queue)
                    Column(Modifier.weight(1f)) {
                        Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(titles(p.count), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
                    }
                }
            }
        }
    }
    if (creating) NameDialog("Nouvelle playlist", "", "Créer", { creating = false }) { name ->
        app.scope.launch { app.library.createPlaylist(name, tracks); app.messages.emit("Playlist créée") }
        onClose()
    }
}
