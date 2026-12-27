package app.onde.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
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
fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Gutter, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null)
    Text(label, Modifier.padding(start = 20.dp), fontSize = 16.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackMenu(track: Track, sheets: Sheets) {
    val app = LocalApp.current
    val context = LocalContext.current
    val saved by remember(track.id) { app.library.track(track.id) }.collectAsStateWithLifecycle(null)
    val liked = (saved?.likedAt ?: 0) > 0
    val offline = saved?.offline == true
    val close = { sheets.menu = null }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Row(Modifier.padding(start = Gutter, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(track.cover, Modifier.size(64.dp))
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(track.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, Modifier.alpha(0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton({ app.scope.launch { app.library.setLiked(track, !liked) } }) {
                    Icon(
                        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (liked) "Retirer des favoris" else "Ajouter aux favoris", tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            MenuItem(Icons.Rounded.Sensors, "Lancer une radio similaire") { app.player.startRadio(track); close() }
            MenuItem(Icons.AutoMirrored.Rounded.PlaylistPlay, "Lire ensuite") { app.player.playNext(listOf(track)); close() }
            MenuItem(Icons.AutoMirrored.Rounded.QueueMusic, "Ajouter à la file d'attente") { app.player.enqueue(listOf(track)); close() }
            MenuItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "Ajouter à une playlist") { sheets.addToPlaylist = listOf(track); close() }
            MenuItem(
                if (offline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                if (offline) "Ne plus garder hors-ligne" else "Garder hors-ligne",
            ) { app.scope.launch { app.library.setOffline(track, !offline) }; close() }
            if (track.artist.isNotEmpty()) MenuItem(Icons.Rounded.Person, "Voir ${track.artist}") { close(); sheets.openArtist(track.artist) }
            sheets.removeFrom?.let { id ->
                MenuItem(Icons.Rounded.RemoveCircleOutline, "Retirer de la playlist") {
                    app.scope.launch { app.library.removeFromPlaylist(id, track.id) }; close()
                }
            }
            MenuItem(Icons.Rounded.ThumbDown, "Ne plus proposer ce titre") { app.player.block(track, wholeArtist = false); close() }
            if (track.artist.isNotEmpty())
                MenuItem(Icons.Rounded.PersonOff, "Ne plus proposer ${track.artist}") { app.player.block(track, wholeArtist = true); close() }
            MenuItem(Icons.Rounded.Share, "Partager") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, trackUrl(track.id))
                context.startActivity(Intent.createChooser(send, null))
                close()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToPlaylist(tracks: List<Track>, onClose: () -> Unit) {
    val app = LocalApp.current
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(null)
    var creating by remember { mutableStateOf(false) }
    ModalBottomSheet(onClose) {
        Text("Ajouter à une playlist", Modifier.padding(horizontal = Gutter, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item { MenuItem(Icons.Rounded.Add, "Nouvelle playlist") { creating = true } }
            items(playlists.orEmpty(), { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        app.scope.launch {
                            val added = app.library.addToPlaylist(p.id, tracks)
                            app.messages.emit(if (added > 0) "Ajouté à « ${p.name} »" else "Déjà dans « ${p.name} »")
                        }
                        onClose()
                    }.padding(horizontal = Gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StackedCover(p.cover, 56.dp)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(p.name, fontSize = 16.sp)
                        Text(titles(p.count), Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    if (creating) NameDialog("Nouvelle playlist", "", "Créer", { creating = false }) { name ->
        app.scope.launch { app.library.createPlaylist(name, tracks); app.messages.emit("Ajouté à « $name »") }
        onClose()
    }
}
