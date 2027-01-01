package app.onde.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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

@OptIn(ExperimentalLayoutApi::class)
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

    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    Column {
        ScreenTitle((state as? Load.Done)?.value?.name ?: name, onBack) {
            IconBtn(OndeIcons.block, if (isBlocked) "Proposer à nouveau dans les radios" else "Ne plus proposer dans les radios",
                { app.scope.launch { if (isBlocked) app.library.unblock(key) else app.library.block(Blocked(key, name)) } }, lit = isBlocked)
        }
        when (val s = state) {
            Load.Pending -> Loading()
            is Load.Failed -> Message(OndeIcons.offline, "Page indisponible", s.message, "Réessayer") { attempt++ }
            is Load.Done -> {
                val artist = s.value
                val songs = artist.songs
                LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                    item {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 8.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(artist.picture, Modifier.size(120.dp), OndeIcons.person, fullSize = true, shape = CircleShape)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Btn("Lire", { app.player.play(songs) }, icon = OndeIcons.play, enabled = songs.isNotEmpty())
                                IconBtn(OndeIcons.shuffle, "Lecture aléatoire", { app.player.play(songs, shuffle = true) }, tonal = true, enabled = songs.isNotEmpty())
                                Btn("Radio", { app.player.startRadio(artist.name) }, style = BtnStyle.Tonal, icon = OndeIcons.radio, enabled = !radioLoading)
                            }
                        }
                    }
                    if (songs.isNotEmpty()) item { ShelfHeader("Titres", action = if (all) "Réduire" else "Tout voir", onMore = if (songs.size > 5) ({ all = !all }) else null) }
                    itemsIndexed(if (all) songs else songs.take(5), { _, t -> t.id }) { i, t ->
                        TrackRow(t, { app.player.play(songs, i) }, onMenu = { sheets.open(t) })
                    }
                    if (artist.albums.isNotEmpty()) item {
                        ShelfHeader("Albums")
                        LazyRow(contentPadding = PaddingValues(horizontal = Gutter - 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(artist.albums, { it.url }) { a -> MediaCard(a.name, a.author, a.cover, { onRemote(a.url) }, icon = OndeIcons.queue) }
                        }
                    }
                    if (artist.related.isNotEmpty()) item {
                        ShelfHeader("Artistes proches")
                        LazyRow(contentPadding = PaddingValues(horizontal = Gutter - 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(artist.related, { it.id }) { t -> MediaCard(t.artist, "", t.cover, { onArtist(t.artist) }, round = true) }
                        }
                    }
                    if (songs.isEmpty() && artist.albums.isEmpty()) item { Message(null, "", "Rien trouvé pour cet artiste.") }
                }
            }
        }
    }
}
