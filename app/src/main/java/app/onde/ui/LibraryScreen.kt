package app.onde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.PlaylistSummary
import app.onde.data.Track
import app.onde.data.matches
import app.onde.data.searchWords
import kotlinx.coroutines.launch

private val tabs = listOf("Playlists", "Favoris", "Titres", "Hors-ligne")

@Composable
fun LibraryScreen(onPlaylist: (Long) -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val tab = sheets.libraryTab
    var creating by remember { mutableStateOf(false) }
    Column {
        ScreenTitle("Bibliothèque") {
            IconBtn(OndeIcons.link, "Importer une playlist", { app.importRequest.value = "" })
            IconBtn(OndeIcons.add, "Nouvelle playlist", { creating = true })
        }
        PillTabs(tabs.indices.toList(), tab, { tabs[it] }) { sheets.libraryTab = it }
        when (tab) {
            0 -> Playlists(onPlaylist)
            1 -> {
                val tracks by remember { app.library.liked() }.collectAsStateWithLifecycle(null)
                TrackList(tab, tracks, "Touche le cœur d'un titre pour le retrouver ici.")
            }
            2 -> {
                val tracks by remember { app.library.libraryTracks() }.collectAsStateWithLifecycle(null)
                TrackList(tab, tracks, "Les titres que tu écoutes ou gardes apparaîtront ici.")
            }
            else -> {
                val cache by app.cache.status.collectAsStateWithLifecycle()
                val tracks by produceState<List<Track>?>(null, cache.complete) {
                    value = app.library.tracks(cache.complete.toList()).sortedBy { it.artist.lowercase() }
                }
                TrackList(tab, tracks, "Aucun titre sur cet appareil pour l'instant.")
            }
        }
    }
    if (creating) NameDialog("Nouvelle playlist", "", "Créer", { creating = false }) { name ->
        app.scope.launch { onPlaylist(app.library.createPlaylist(name)) }
    }
}

@Composable
private fun Playlists(onPlaylist: (Long) -> Unit) {
    val app = LocalApp.current
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(null)
    val mixId by app.settings.mixId.flow.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = BottomSpace)) {
        if (playlists?.isEmpty() == true) item {
            Message(OndeIcons.queue, "Aucune playlist", "Crée-en une, ou importe-la depuis Deezer, Spotify ou YouTube.", "Importer", OndeIcons.link) { app.importRequest.value = "" }
        }
        items(playlists.orEmpty(), { it.id }) { PlaylistRow(it, it.id == mixId, onPlaylist) }
    }
}

/** Une playlist dans une liste : même ligne qu'un titre, avec une flèche au bout. */
@Composable
fun PlaylistRow(p: PlaylistSummary, mix: Boolean = false, onPlaylist: (Long) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onPlaylist(p.id) }.padding(start = Gutter, end = 12.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Cover(p.cover, Modifier.size(56.dp), if (mix) OndeIcons.sparkle else OndeIcons.queue)
    Column(Modifier.weight(1f)) {
        Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(titles(p.count) + if (p.offline) " · hors-ligne" else "", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
    }
    Icon(OndeIcons.right, null, Modifier.size(20.dp))
}

@Composable
private fun TrackList(tab: Int, tracks: List<Track>?, empty: String) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    var filter by rememberSaveable(tab) { mutableStateOf("") }
    val given = tracks ?: return Loading()
    val shown = remember(given, filter) { searchWords(filter).let { words -> if (words.isEmpty()) given else given.filter { it.matches(words) } } }
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item {
            Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterField(filter, "Filtrer", Modifier.weight(1f)) { filter = it }
                IconBtn(OndeIcons.shuffle, "Lecture aléatoire", { app.player.play(shown, shuffle = true) }, tonal = true, enabled = shown.isNotEmpty())
                IconBtn(OndeIcons.play, "Tout lire", { app.player.play(shown) }, filled = true, enabled = shown.isNotEmpty())
            }
            Text(countLabel(shown), Modifier.padding(horizontal = Gutter), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
        }
        if (shown.isEmpty()) item { Message(null, "", if (filter.isNotBlank()) "Aucun titre ne correspond." else empty) }
        items(shown, { it.id }) { t -> TrackRow(t, { app.player.play(shown, shown.indexOf(t)) }, onMenu = { sheets.open(t) }) }
    }
}
