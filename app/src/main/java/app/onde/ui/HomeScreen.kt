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
fun HomeScreen(onSettings: () -> Unit, onCar: () -> Unit, onPlaylist: (Long) -> Unit, onSearch: () -> Unit, onStations: () -> Unit, onLibrary: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val history by remember { app.library.history(30) }.collectAsStateWithLifecycle(null)
    val most by remember { app.library.mostPlayed(18) }.collectAsStateWithLifecycle(emptyList())
    val liked by remember { app.library.liked() }.collectAsStateWithLifecycle(emptyList())
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(emptyList())
    val network by app.network.flow.collectAsStateWithLifecycle()
    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    val stations by app.settings.stations.flow.collectAsStateWithLifecycle()

    val mixId by app.settings.mixId.flow.collectAsStateWithLifecycle()
    val mix = playlists.find { it.id == mixId && it.count > 0 }
    val others = playlists.filter { it.id != mixId }
    val scope = rememberCoroutineScope()

    val preparing by app.trips.preparing.collectAsStateWithLifecycle()
    var planning by remember { mutableStateOf(false) }
    val account by app.account.state.collectAsStateWithLifecycle()
    var signing by remember { mutableStateOf(false) }
    if (signing) AccountDialog { signing = false }
    if (planning) TripSheet(most + liked + history.orEmpty()) { planning = false }

    val tv = LocalLayout.current.tv
    // Comme la grille du site : autant de cases d'au moins 150 dp que la largeur en contient.
    val columns = ((LocalLayout.current.width - Gutter * 2 + 8.dp) / 158.dp).toInt().coerceAtLeast(2)
    val hello = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY).let { if (it < 5 || it >= 18) "Bonsoir" else "Bonjour" } }
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item {
            ScreenTitle(hello + (account?.name?.let { ", $it" } ?: "")) {
                IconBtn(OndeIcons.person, if (account == null) "Se connecter à un compte Onde" else "Compte ${account?.name}", { signing = true }, lit = account != null)
                // Une télévision ne roule pas.
                if (!tv) IconBtn(OndeIcons.car, "Mode voiture", onCar)
                IconBtn(OndeIcons.settings, "Réglages", onSettings)
            }
        }
        if (!network.online) item {
            Card { Icon(OndeIcons.offline, null); Text("Pas de réseau : seuls les titres déjà sur cet appareil peuvent jouer.", Modifier.weight(1f)) }
        }
        if (mix != null) item {
            Card(accent = true, onClick = { onPlaylist(mix.id) }) {
                Icon(OndeIcons.sparkle, null, Modifier.size(32.dp))
                Column(Modifier.weight(1f)) {
                    Text("Mix du jour", fontWeight = FontWeight.Bold)
                    Text("${titles(mix.count)} choisis d'après tes écoutes", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
                }
                IconBtn(OndeIcons.play, "Lire le mix du jour", { scope.launch { app.player.play(app.library.playlistTracks(mix.id).first()) } }, filled = true)
            }
        }
        // Une télévision ne part pas en voyage.
        if (!tv) item {
            Card(enabled = !preparing, onClick = { planning = true }) {
                if (preparing) Spinner(track = Onde.bg) else Icon(OndeIcons.route, null, Modifier.size(32.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (preparing) "Trajet en préparation…" else "Préparer un trajet", fontWeight = FontWeight.Bold)
                    Text("Une playlist de la durée de la route, gardée hors-ligne", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
                }
            }
        }
        val recent = history
        if (recent == null) item { Loading() }
        else if (recent.isNotEmpty()) item { TrackPages("Écoutés récemment", recent) }
        else item {
            Message(OndeIcons.note, "Bienvenue sur Onde", "Cherche un titre ou lance une radio ci-dessous : ta musique apparaîtra ici.", "Chercher", OndeIcons.search, onSearch)
        }
        if (others.isNotEmpty()) item {
            ShelfHeader("Playlists", onMore = { sheets.libraryTab = 0; onLibrary() })
            Shelf(others) { p -> MediaCard(p.name, titles(p.count), p.cover, { onPlaylist(p.id) }, stacked = true) }
        }
        if (most.isNotEmpty()) item {
            ShelfHeader("Les plus écoutés")
            Shelf(most) { t -> MediaCard(t.title, t.artist, t.cover, { app.player.play(most, most.indexOf(t)) }, onMenu = { sheets.open(t) }) }
        }
        if (liked.isNotEmpty()) item {
            val shown = liked.take(18)
            ShelfHeader("Favoris", onMore = { sheets.libraryTab = 1; onLibrary() })
            Shelf(shown) { t -> MediaCard(t.title, t.artist, t.cover, { app.player.play(shown, shown.indexOf(t)) }, onMenu = { sheets.open(t) }) }
        }
        if (network.online) {
            if (stations.isEmpty()) item {
                Card(Modifier.padding(top = 12.dp), onClick = onStations) {
                    Icon(OndeIcons.live, null, Modifier.size(32.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Radios en direct", fontWeight = FontWeight.Bold)
                        Text("Les stations du monde entier, en continu", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
                    }
                }
            } else item {
                ShelfHeader("Radios en direct", action = "Chercher", onMore = onStations)
                Shelf(stations) { s -> MediaCard(s.name, s.detail, s.logo, { app.player.play(s) }, onMenu = { toggleStation(app, s) }, icon = OndeIcons.live) }
            }
            item {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Gutter, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Radios", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    if (radioLoading) Spinner(Modifier.padding(end = 12.dp))
                }
            }
            items(moods.chunked(columns)) { row ->
                Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { mood ->
                        Box(
                            Modifier.weight(1f).height(72.dp).clip(CoverShape)
                                .background(Brush.linearGradient(listOf(Color.hsl(mood.hue % 360, 0.6f, 0.42f), Color.hsl((mood.hue + 40) % 360, 0.6f, 0.28f))))
                                .alpha(if (radioLoading) 0.4f else 1f)
                                .clickable(enabled = !radioLoading) { app.player.startRadio(mood.name, mood.seeds) }.padding(12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text(mood.name, color = Color.White, fontWeight = FontWeight.Bold) }
                    }
                    // La dernière rangée garde des cases de la même largeur.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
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
    ShelfHeader(title)
    // Sur un écran large, plusieurs pages tiennent côte à côte.
    val size = if (LocalLayout.current.width > 380.dp) PageSize.Fixed(380.dp) else PageSize.Fill
    HorizontalPager(rememberPagerState { pages.size }, pageSize = size, verticalAlignment = Alignment.Top) { page ->
        Column {
            pages.getOrNull(page)?.forEachIndexed { i, t ->
                // Sur le site, ces lignes sont un peu plus espacées que dans une liste.
                TrackRow(t, { app.player.play(tracks, page * 3 + i) }, Modifier.padding(vertical = 4.dp), onMenu = { sheets.open(t) })
            }
        }
    }
}
