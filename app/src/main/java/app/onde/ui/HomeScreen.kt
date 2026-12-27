package app.onde.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.moods
import app.onde.data.Track
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(onSettings: () -> Unit, onCar: () -> Unit, onPlaylist: (Long) -> Unit, onLibrary: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val history by remember { app.library.history(30) }.collectAsStateWithLifecycle(emptyList())
    val most by remember { app.library.mostPlayed(18) }.collectAsStateWithLifecycle(emptyList())
    val liked by remember { app.library.liked() }.collectAsStateWithLifecycle(emptyList())
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(emptyList())
    val network by app.network.flow.collectAsStateWithLifecycle()
    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    // Une radio par artiste écouté ou aimé.
    val seeds = remember(history, most, liked) { (most + liked.take(20) + history).filter { it.duration < 15 * 60 }.distinctBy { it.artist }.take(12) }

    val mixId by app.settings.mixId.flow.collectAsStateWithLifecycle()
    val mix = playlists.find { it.id == mixId && it.count > 0 }
    val others = playlists.filter { it.id != mix?.id }
    val scope = rememberCoroutineScope()

    val preparing by app.trips.preparing.collectAsStateWithLifecycle()
    var planning by remember { mutableStateOf(false) }
    if (planning) TripSheet(most + liked + history) { planning = false }

    val tv = LocalLayout.current.tv
    val columns = (LocalLayout.current.width / 200.dp).toInt().coerceIn(3, 4)
    // Sur un téléphone, trois cases de front sont étroites : le texte se resserre pour ne pas couper les mots.
    val narrow = LocalLayout.current.width < 600.dp
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item {
            ScreenTitle("Onde") {
                if (!network.online) Icon(Icons.Rounded.CloudOff, "Sans réseau", Modifier.padding(12.dp), MaterialTheme.colorScheme.primary)
                // Une télévision ne roule pas.
                if (!tv) IconButton(onCar) { Icon(Icons.Rounded.DirectionsCar, "Mode voiture") }
                FilledTonalIconButton(onSettings) { Icon(Icons.Rounded.Settings, "Réglages") }
            }
        }
        // Toujours présente : une case qui apparaît au chargement décalerait toutes les suivantes sous le doigt.
        item {
            Box(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = Gutter)) {
                if (radioLoading) LinearProgressIndicator(Modifier.fillMaxSize())
            }
        }
        // Une télévision ne part pas en voyage.
        if (!tv) item {
            Surface(
                { planning = true }, Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp),
                enabled = !preparing, shape = CoverShape, color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (preparing) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    else Icon(Icons.Rounded.Route, null, Modifier.size(28.dp))
                    Column(Modifier.padding(start = 16.dp)) {
                        Text("Préparer un trajet", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(if (preparing) "Choix des titres en cours…" else "Des heures de musique, sans réseau", Modifier.alpha(0.75f),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (mix != null) item {
            Surface(
                { onPlaylist(mix.id) }, Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp),
                shape = CoverShape, color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(mix.cover, Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Mix du jour", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("${titles(mix.count)}, prêts sans réseau", Modifier.alpha(0.75f), style = MaterialTheme.typography.bodyMedium)
                    }
                    FilledIconButton({ scope.launch { app.player.play(app.library.playlistTracks(mix.id).first()) } }) { Icon(Icons.Rounded.PlayArrow, "Lire le mix du jour") }
                }
            }
        }
        if (seeds.isNotEmpty()) item {
            ShelfHeader("Tes radios", "Des titres similaires à ce que tu écoutes")
            Shelf(seeds) { t ->
                MediaCard("Radio ${t.artist}", "D'après « ${t.title} »", t.cover, { app.player.startRadio(t) },
                    onMenu = { sheets.open(t) }, badge = Icons.Rounded.Sensors)
            }
        }
        if (others.isNotEmpty()) item {
            ShelfHeader("Tes playlists", onMore = onLibrary)
            Shelf(others) { p -> MediaCard(p.name, titles(p.count), p.cover, { onPlaylist(p.id) }, stacked = true) }
        }
        if (history.isNotEmpty()) item { TrackPages("Écoutés récemment", history) }
        if (most.size >= 3) item { TrackPages("Les plus écoutés", most) }
        item { ShelfHeader("Radios par ambiance", if (seeds.isEmpty()) "Choisis un style, la musique démarre toute seule" else null) }
        items(moods.chunked(columns)) { pair ->
            Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { mood ->
                    Box(
                        Modifier.weight(1f).height(72.dp).clip(CoverShape)
                            .background(Brush.linearGradient(listOf(Color.hsl(mood.hue, 0.5f, 0.42f), Color.hsl((mood.hue + 40) % 360, 0.5f, 0.22f))))
                            .clickable(enabled = !radioLoading) { app.player.startRadio(mood.name, mood.seeds) }.padding(if (narrow) 10.dp else 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(mood.name, color = Color.White, fontSize = if (narrow) 14.sp else 16.sp, lineHeight = if (narrow) 18.sp else 22.sp, fontWeight = FontWeight.Bold) }
                }
                // La dernière rangée garde des cases de la même largeur.
                repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun <T> Shelf(list: List<T>, content: @Composable (T) -> Unit) =
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter - 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(list) { content(it) }
    }

/** Titres par pages de trois, à faire défiler horizontalement. */
@Composable
private fun TrackPages(title: String, tracks: List<Track>) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val pages = tracks.chunked(3)
    ShelfHeader(title, onShuffle = { app.player.play(tracks, shuffle = true) })
    // Sur un écran large, plusieurs pages tiennent côte à côte.
    val size = if (LocalLayout.current.width >= 600.dp) PageSize.Fixed(360.dp) else PageSize.Fill
    HorizontalPager(rememberPagerState { pages.size }, contentPadding = PaddingValues(end = 40.dp), pageSize = size, verticalAlignment = Alignment.Top) { page ->
        Column {
            pages.getOrNull(page)?.forEachIndexed { i, t ->
                TrackRow(t, { app.player.play(tracks, page * 3 + i) }, onMenu = { sheets.open(t) })
            }
        }
    }
}
