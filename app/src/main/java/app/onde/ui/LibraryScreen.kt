package app.onde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.PlaylistSummary
import app.onde.data.Track
import app.onde.data.TrackSort
import app.onde.data.matches
import app.onde.data.searchWords
import app.onde.data.sortedBy
import kotlinx.coroutines.launch

private enum class Tab(val label: String) { Playlists("Playlists"), Liked("Favoris"), Offline("Hors-ligne"), History("Historique") }

@Composable
fun LibraryScreen(onPlaylist: (Long) -> Unit) {
    val app = LocalApp.current
    var tab by rememberSaveable { mutableStateOf(Tab.Playlists) }
    var query by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Column {
            ScreenTitle("Bibliothèque") {
                TextButton({ app.importRequest.value = "" }) { Icon(Icons.Rounded.FileDownload, null); Text("Importer", Modifier.padding(start = 8.dp)) }
            }
            FilterField(query, "Titre, artiste ou playlist", Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(bottom = 12.dp)) { query = it }
            if (query.isBlank()) {
                PillTabs(Tab.entries, tab, { it.label }) { tab = it }
                Spacer(Modifier.height(8.dp))
            }
            if (query.isNotBlank()) SearchResults(query, onPlaylist) else when (tab) {
                Tab.Playlists -> Playlists(onPlaylist)
                Tab.Liked -> {
                    val tracks by remember { app.library.liked() }.collectAsStateWithLifecycle(null)
                    TrackList(tracks, Icons.Rounded.FavoriteBorder, "Aucun favori", "Touche le cœur d'un titre pour le retrouver ici.")
                }
                Tab.Offline -> {
                    val cache by app.cache.status.collectAsStateWithLifecycle()
                    val tracks by produceState<List<Track>?>(null, cache.complete) {
                        value = app.library.tracks(cache.complete.toList()).sortedBy { it.artist.lowercase() }
                    }
                    TrackList(tracks, Icons.Rounded.OfflineBolt, "Rien en cache pour l'instant",
                        "Les titres écoutés et préchargés apparaîtront ici, lisibles sans réseau.")
                }
                Tab.History -> {
                    val tracks by remember { app.library.history(200) }.collectAsStateWithLifecycle(null)
                    TrackList(tracks, Icons.Rounded.History, "Historique vide", "Les titres que tu écoutes apparaîtront ici.")
                }
            }
        }
        if (tab == Tab.Playlists && query.isBlank()) ExtendedFloatingActionButton(
            { creating = true }, Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = BottomSpace),
        ) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null); Text("Créer", Modifier.padding(start = 12.dp)) }
    }
    if (creating) NameDialog("Nouvelle playlist", "", "Créer", { creating = false }) { name ->
        app.scope.launch { app.library.createPlaylist(name) }
    }
}

@Composable
private fun Playlists(onPlaylist: (Long) -> Unit) {
    val app = LocalApp.current
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(null)
    // Sur un écran large, une grille de pochettes plutôt qu'une liste.
    if (LocalLayout.current.width >= 600.dp && playlists?.isEmpty() == false) return LazyVerticalGrid(
        GridCells.Adaptive(160.dp), contentPadding = PaddingValues(start = Gutter - 4.dp, end = Gutter - 4.dp, bottom = BottomSpace + 72.dp),
    ) {
        gridItems(playlists.orEmpty(), { it.id }) { p ->
            Box(contentAlignment = Alignment.Center) {
                MediaCard(p.name, titles(p.count), p.cover, { onPlaylist(p.id) }, stacked = true, badge = if (p.offline) Icons.Rounded.DownloadDone else null)
            }
        }
    }
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace + 72.dp)) {
        if (playlists?.isEmpty() == true) item {
            Message(Icons.AutoMirrored.Rounded.PlaylistAdd, "Aucune playlist", "Crée-en une, enregistre un album depuis la recherche, ou importe une playlist Deezer, Spotify ou YouTube.")
        }
        items(playlists.orEmpty(), { it.id }) { PlaylistRow(it, onPlaylist) }
    }
}

@Composable
private fun PlaylistRow(p: PlaylistSummary, onPlaylist: (Long) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable { onPlaylist(p.id) }.padding(horizontal = Gutter, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    StackedCover(p.cover, 64.dp)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(p.name, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(titles(p.count), Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium)
    }
    if (p.offline) Icon(Icons.Rounded.DownloadDone, "Hors-ligne", tint = MaterialTheme.colorScheme.primary)
}

/** Recherche dans tout ce qui est rangé, aimé, écouté ou en cache. */
@Composable
private fun SearchResults(query: String, onPlaylist: (Long) -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(emptyList())
    val known by remember { app.library.libraryTracks() }.collectAsStateWithLifecycle(null)
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val cached by produceState(emptyList<Track>(), cache.complete) { value = app.library.tracks(cache.complete.toList()) }
    val words = searchWords(query)
    val all = known ?: return Loading()
    val tracks = remember(all, cached, words) { (all + cached).distinctBy { it.id }.filter { it.matches(words) } }
    val lists = playlists.filter { matches(it.name, words) }
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        if (tracks.isEmpty() && lists.isEmpty()) item {
            Message(Icons.Rounded.SearchOff, "Rien dans ta bibliothèque", "Pour trouver de nouveaux titres, utilise l'onglet Recherche.")
        }
        items(lists, { "p${it.id}" }) { PlaylistRow(it, onPlaylist) }
        items(tracks, { it.id }) { t -> TrackRow(t, { app.player.play(tracks, tracks.indexOf(t)) }, onMenu = { sheets.open(t) }) }
    }
}

@Composable
private fun TrackList(tracks: List<Track>?, icon: ImageVector, emptyTitle: String, emptyText: String) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    var sort by rememberSaveable(emptyTitle) { mutableStateOf(TrackSort.Default) }
    val given = tracks ?: return Loading()
    val list = remember(given, sort) { given.sortedBy(sort) }
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        if (list.isEmpty()) item { Message(icon, emptyTitle, emptyText) }
        else item {
            Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(countLabel(list), Modifier.weight(1f).alpha(0.66f))
                SortButton(sort) { sort = it }
                FilledTonalIconButton({ app.player.play(list, shuffle = true) }) { Icon(Icons.Rounded.Shuffle, "Lecture aléatoire") }
                FilledIconButton({ app.player.play(list) }) { Icon(Icons.Rounded.PlayArrow, "Lire") }
            }
        }
        items(list, { it.id }) { t -> TrackRow(t, { app.player.play(list, list.indexOf(t)) }, onMenu = { sheets.open(t) }) }
    }
}
