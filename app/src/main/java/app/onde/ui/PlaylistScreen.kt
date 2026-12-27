package app.onde.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.RemotePlaylist
import app.onde.data.Track
import app.onde.data.TrackSort
import app.onde.data.matches
import app.onde.data.searchWords
import app.onde.data.sortedBy
import app.onde.data.errorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
private fun Header(title: String, subtitle: String, cover: String?, tracks: List<Track>, buttons: @Composable RowScope.() -> Unit) {
    val app = LocalApp.current
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f), Color.Transparent)))
            .statusBarsPadding().padding(top = 64.dp, start = Gutter, end = Gutter, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StackedCover(cover, 208.dp)
        Text(title, Modifier.padding(top = 20.dp), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(subtitle, Modifier.padding(top = 4.dp, bottom = 12.dp).alpha(0.66f), textAlign = TextAlign.Center)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button({ app.player.play(tracks) }, enabled = tracks.isNotEmpty()) { Icon(Icons.Rounded.PlayArrow, null); Text("Lire") }
            FilledTonalIconButton({ app.player.play(tracks, shuffle = true) }, enabled = tracks.isNotEmpty()) { Icon(Icons.Rounded.Shuffle, "Lecture aléatoire") }
            FilledTonalIconButton({ app.player.startRadio(tracks.random()) }, enabled = tracks.isNotEmpty()) { Icon(Icons.Rounded.Sensors, "Radio similaire") }
            buttons()
        }
    }
}

@Composable
fun BackButton(onBack: () -> Unit) = FilledTonalIconButton(onBack, Modifier.statusBarsPadding().padding(12.dp)) {
    Icon(Icons.Rounded.ArrowBackIosNew, "Retour", Modifier.size(20.dp))
}

@Composable
fun PlaylistScreen(id: Long, onBack: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val playlist by remember(id) { app.library.playlist(id) }.collectAsStateWithLifecycle(null)
    val stored by remember(id) { app.library.playlistTracks(id) }.collectAsStateWithLifecycle(null)
    val cache by app.cache.status.collectAsStateWithLifecycle()
    // Copie locale pour que le glisser-déposer soit immédiat ; la base est mise à jour au relâchement.
    var tracks by remember(stored) { mutableStateOf(stored.orEmpty()) }
    val importing by remember(id) { app.library.wanted(id).map { it.isNotEmpty() } }.collectAsStateWithLifecycle(true)
    var query by rememberSaveable(id) { mutableStateOf("") }
    var sort by rememberSaveable(id) { mutableStateOf(TrackSort.Default) }
    val sorted = remember(tracks, sort) { tracks.sortedBy(sort) }
    val shown = remember(sorted, query) { searchWords(query).let { words -> if (words.isEmpty()) sorted else sorted.filter { it.matches(words) } } }
    // Déplacer un titre n'a de sens que dans la liste complète et dans son ordre.
    val movable = sort == TrackSort.Default && shown.size == tracks.size && !LocalLayout.current.tv
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        // L'en-tête occupe l'indice 0.
        if (from.index > 0 && to.index > 0) tracks = tracks.toMutableList().apply { add(to.index - 1, removeAt(from.index - 1)) }
    }
    val p = playlist ?: return
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = BottomSpace)) {
            item(key = "header") {
                val ready = tracks.count { it.id in cache.complete }
                val status = if (p.offline && ready < tracks.size) "\n$ready sur ${tracks.size} téléchargés" else ""
                Header(p.name, countLabel(tracks) + status, tracks.firstOrNull()?.cover, sorted) {
                    FilledTonalIconToggleButton(p.offline, { on -> app.scope.launch { app.library.setPlaylistOffline(id, on) } }) {
                        Icon(if (p.offline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            if (p.offline) "Ne plus garder hors-ligne" else "Garder hors-ligne")
                    }
                    IconButton({ renaming = true }) { Icon(Icons.Rounded.Edit, "Renommer") }
                    IconButton({ deleting = true }) { Icon(Icons.Rounded.DeleteOutline, "Supprimer") }
                }
                ImportStatus(id)
                if (tracks.size > 7) Row(Modifier.padding(start = Gutter, end = 12.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterField(query, "Chercher dans la playlist", Modifier.weight(1f)) { query = it }
                    SortButton(sort) { sort = it }
                }
                if (shown.isEmpty() && tracks.isNotEmpty()) Text("Aucun titre ne correspond", Modifier.padding(Gutter).alpha(0.66f))
            }
            items(shown, { it.id }) { t ->
                ReorderableItem(reorder, t.id) { dragging ->
                    Surface(tonalElevation = if (dragging) 6.dp else 0.dp, color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent) {
                        TrackRow(t, { app.player.play(sorted, sorted.indexOf(t)) }, onMenu = { sheets.open(t, id) }) {
                            if (movable) IconButton({}, Modifier.draggableHandle(onDragStopped = {
                                val order = tracks.map { it.id }
                                app.scope.launch { app.library.reorder(id, order) }
                            })) { Icon(Icons.Rounded.DragHandle, "Déplacer", Modifier.alpha(0.5f)) }
                        }
                    }
                }
            }
            if (stored?.isEmpty() == true && !importing) item {
                Message(Icons.Rounded.MusicNote, "Playlist vide", "Ajoute des titres depuis la recherche ou le lecteur.")
            }
        }
        BackButton(onBack)
    }
    if (renaming) NameDialog("Renommer la playlist", p.name, "Renommer", { renaming = false }) { app.scope.launch { app.library.rename(id, it) } }
    if (deleting) AlertDialog(
        { deleting = false },
        title = { Text("Supprimer « ${p.name} » ?") },
        text = { Text("Les titres restent disponibles dans tes autres playlists et tes favoris.") },
        confirmButton = { TextButton({ deleting = false; onBack(); app.scope.launch { app.library.deletePlaylist(id) } }) { Text("Supprimer") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Annuler") } },
    )
}

/** Album ou playlist YouTube, SoundCloud ou Audiomack, enregistrable dans la bibliothèque. */
@Composable
fun RemotePlaylistScreen(url: String, onBack: () -> Unit, onSaved: (Long) -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<Load<Pair<RemotePlaylist, List<Track>>>>(Load.Pending, url, attempt) {
        value = Load.Pending
        value = try { Load.Done(app.catalog.playlist(url)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Failed(errorText(e)) }
    }
    Box(Modifier.fillMaxSize()) {
        when (val s = state) {
            Load.Pending -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            is Load.Failed -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Message(Icons.Rounded.CloudOff, "Chargement impossible", s.message, "Réessayer") { attempt++ }
            }
            is Load.Done -> {
                val (info, tracks) = s.value
                LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                    item {
                        Header(info.name, listOf(info.author, countLabel(tracks)).filter { it.isNotEmpty() }.joinToString("\n"), info.cover, tracks) {
                            FilledTonalIconButton({
                                scope.launch {
                                    val id = app.library.createPlaylist(info.name, tracks)
                                    app.messages.emit("« ${info.name} » enregistrée")
                                    onSaved(id)
                                }
                            }, enabled = tracks.isNotEmpty()) { Icon(Icons.Rounded.BookmarkAdd, "Enregistrer dans la bibliothèque") }
                        }
                    }
                    itemsIndexed(tracks, { _, t -> t.id }) { i, t -> TrackRow(t, { app.player.play(tracks, i) }, onMenu = { sheets.open(t) }) }
                }
            }
        }
        BackButton(onBack)
    }
}
