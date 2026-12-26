package app.onde.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.Artist
import app.onde.data.Blocked
import app.onde.data.blockedArtistKey
import app.onde.data.errorText
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ArtistScreen(name: String, onBack: () -> Unit, onArtist: (String) -> Unit, onRemote: (String) -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<Load<Artist>>(Load.Pending, name, attempt) {
        value = Load.Pending
        value = try { Load.Done(app.catalog.artist(name)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Failed(errorText(e)) }
    }
    val blocked by remember { app.library.blocked() }.collectAsStateWithLifecycle(emptyList())
    val key = blockedArtistKey(name)
    val isBlocked = blocked.any { it.key == key }
    var all by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        when (val s = state) {
            Load.Pending -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            is Load.Failed -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Message(Icons.Rounded.CloudOff, "Page indisponible", s.message, "Réessayer") { attempt++ }
            }
            is Load.Done -> {
                val artist = s.value
                LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                    item {
                        Column(
                            Modifier.fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f), Color.Transparent)))
                                .statusBarsPadding().padding(top = 48.dp, start = Gutter, end = Gutter, bottom = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Picture(artist.picture, Modifier.size(176.dp))
                            Text(artist.name, Modifier.padding(vertical = 16.dp), fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            val songs = artist.songs
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button({ app.player.play(songs) }, enabled = songs.isNotEmpty()) { Icon(Icons.Rounded.PlayArrow, null); Text("Lire") }
                                FilledTonalIconButton({ app.player.play(songs, shuffle = true) }, enabled = songs.isNotEmpty()) { Icon(Icons.Rounded.Shuffle, "Lecture aléatoire") }
                                FilledTonalIconButton({ app.player.startRadio(songs.take(5).random()) }, enabled = songs.isNotEmpty()) { Icon(Icons.Rounded.Sensors, "Radio similaire") }
                                FilledTonalIconToggleButton(isBlocked, { on ->
                                    app.scope.launch { if (on) app.library.block(Blocked(key, name)) else app.library.unblock(key) }
                                }) { Icon(Icons.Rounded.ThumbDown, if (isBlocked) "Proposer à nouveau dans les radios" else "Ne plus proposer dans les radios") }
                            }
                        }
                    }
                    if (artist.songs.isEmpty()) item { Message(Icons.Rounded.MusicNote, "Aucun titre trouvé", "YouTube Music ne propose rien sous ce nom.") }
                    else item { ShelfHeader("Titres populaires") }
                    itemsIndexed(if (all) artist.songs else artist.songs.take(5), { _, t -> t.id }) { i, t ->
                        TrackRow(t, { app.player.play(artist.songs, i) }, onMenu = { sheets.open(t) })
                    }
                    if (!all && artist.songs.size > 5) item { TextButton({ all = true }, Modifier.padding(horizontal = 12.dp)) { Text("Afficher plus") } }
                    if (artist.albums.isNotEmpty()) item {
                        ShelfHeader("Albums")
                        LazyRow(contentPadding = PaddingValues(horizontal = Gutter - 4.dp)) {
                            items(artist.albums, { it.url }) { a -> MediaCard(a.name, a.author, a.cover, { onRemote(a.url) }, stacked = true) }
                        }
                    }
                    if (artist.related.isNotEmpty()) item {
                        ShelfHeader("Artistes proches")
                        LazyRow(contentPadding = PaddingValues(horizontal = Gutter - 4.dp)) {
                            items(artist.related, { it.id }) { t ->
                                Column(Modifier.clip(CoverShape).clickable { onArtist(t.artist) }.padding(8.dp).width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Picture(t.cover, Modifier.size(112.dp))
                                    Text(t.artist, Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
        BackButton(onBack)
    }
}

@Composable
private fun Picture(url: String, modifier: Modifier) = Box(
    modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center,
) {
    Icon(Icons.Rounded.Person, null, Modifier.size(48.dp))
    if (url.isNotEmpty()) AsyncImage(url, null, Modifier.matchParentSize().scale(if ("hqdefault" in url) 1.35f else 1f), contentScale = ContentScale.Crop)
}
