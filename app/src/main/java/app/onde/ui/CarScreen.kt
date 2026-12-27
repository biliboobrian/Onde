package app.onde.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.moods
import app.onde.data.SearchFilter
import app.onde.data.Track
import app.onde.data.errorText
import app.onde.data.isSong
import app.onde.playback.PlayerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class CarPage { Home, Playing, Playlists, Radios }

private class CarEntry(val title: String, val subtitle: String, val cover: String? = null, val hue: Float? = null, val play: () -> Unit)

private val Pad = 24.dp
private val Gap = 16.dp
private val TileShape = RoundedCornerShape(28.dp)
private val RowShape = RoundedCornerShape(24.dp)

/**
 * Mode voiture, pour le téléphone posé sur son support : peu de choix, de très grandes cibles, un appui pour tout.
 * Ni défilement ni appui long ni menu ; les listes avancent par pages avec deux gros boutons.
 */
@Composable
fun CarScreen(onExit: () -> Unit) {
    val app = LocalApp.current
    val state by app.player.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(if (app.player.state.value.track != null) CarPage.Playing else CarPage.Home) }
    BackHandler { if (page == CarPage.Home) onExit() else page = CarPage.Home }

    // L'écran reste allumé tant que le mode est affiché.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { app.messages.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) } }

    var searching by remember { mutableStateOf(false) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        scope.launch {
            searching = true
            try {
                // Le meilleur résultat, suivi de titres similaires : rien à choisir à l'écran.
                val found = app.catalog.search(said, SearchFilter.Songs).tracks
                val track = found.firstOrNull { it.isSong() } ?: found.firstOrNull()
                if (track == null) app.messages.tryEmit("Rien trouvé pour « $said »")
                else {
                    app.library.remember(listOf(track))
                    app.player.play(listOf(track), radio = "Radio · ${track.title}")
                    page = CarPage.Playing
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.messages.tryEmit(errorText(e))
            } finally {
                searching = false
            }
        }
    }
    val dictate = {
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Que veux-tu écouter ?")
        try { voice.launch(ask) } catch (_: ActivityNotFoundException) { app.messages.tryEmit("Recherche vocale indisponible sur cet appareil") }
        Unit
    }
    /** Lance une liste et montre le lecteur ; une liste vide s'explique au lieu de ne rien faire. */
    val start = { tracks: List<Track>, shuffle: Boolean, empty: String ->
        if (tracks.isEmpty()) app.messages.tryEmit(empty)
        else { app.player.play(tracks, shuffle = shuffle); page = CarPage.Playing }
        Unit
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(Pad)) {
            val wide = maxWidth > maxHeight
            when (page) {
                CarPage.Playing -> if (state.track == null) LaunchedEffect(Unit) { page = CarPage.Home } else Playing(state, wide, maxWidth, maxHeight, dictate) { page = CarPage.Home }
                CarPage.Home -> Home(state, wide, searching, dictate, start, { page = it }, onExit)
                CarPage.Playlists -> {
                    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(emptyList())
                    // Le mix du jour a déjà sa case.
                    val entries = playlists.filter { it.count > 0 && it.id != app.settings.mixId.value }.map { p ->
                        CarEntry(p.name, titles(p.count), p.cover) {
                            scope.launch { start(app.library.playlistTracks(p.id).first(), false, "Cette playlist est vide") }
                        }
                    }
                    PagedList("Playlists", "Aucune playlist pour l'instant", entries, wide, maxHeight) { page = CarPage.Home }
                }
                CarPage.Radios -> {
                    val most by remember { app.library.mostPlayed(18) }.collectAsStateWithLifecycle(emptyList())
                    val liked by remember { app.library.liked() }.collectAsStateWithLifecycle(emptyList())
                    val loading by app.player.radioLoading.collectAsStateWithLifecycle()
                    // Une radio lancée par style met quelques secondes à trouver ses titres : le lecteur s'ouvre quand elle démarre.
                    var waiting by remember { mutableStateOf(false) }
                    val playing = state.track?.id
                    LaunchedEffect(playing, loading) { if (waiting && !loading) { waiting = false; if (playing != null) page = CarPage.Playing } }
                    val entries = remember(most, liked) {
                        (most + liked.take(20)).filter { it.duration < 15 * 60 }.distinctBy { it.artist }.take(8).map { t ->
                            CarEntry("Radio ${t.artist}", "D'après « ${t.title} »", t.cover) { app.player.startRadio(t); page = CarPage.Playing }
                        } + moods.map { m -> CarEntry(m.name, "Radio par ambiance", hue = m.hue) { waiting = true; app.player.startRadio(m.name, m.seeds) } }
                    }
                    PagedList("Radios", "", entries, wide, maxHeight, loading) { page = CarPage.Home }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter)) { data ->
                Snackbar(shape = RowShape) { Text(data.visuals.message, Modifier.padding(vertical = 8.dp), fontSize = 20.sp, lineHeight = 26.sp) }
            }
        }
    }
}

@Composable
private fun Home(
    state: PlayerState, wide: Boolean, searching: Boolean, dictate: () -> Unit,
    start: (List<Track>, Boolean, String) -> Unit, open: (CarPage) -> Unit, onExit: () -> Unit,
) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> Tile("Dire un titre", Icons.Rounded.Mic, m, colors.primary, colors.onPrimary, colors.onPrimary, busy = searching, onClick = dictate) },
        { m ->
            Tile("Mix du jour", Icons.Rounded.AutoAwesome, m) {
                scope.launch { start(app.library.playlistTracks(app.settings.mixId.value).first(), false, "Le mix du jour n'est pas encore prêt") }
            }
        },
        { m -> Tile("Favoris", Icons.Rounded.Favorite, m) { scope.launch { start(app.library.liked().first(), true, "Aucun favori pour l'instant") } } },
        { m -> Tile("Playlists", Icons.AutoMirrored.Rounded.QueueMusic, m) { open(CarPage.Playlists) } },
        { m -> Tile("Radios", Icons.Rounded.Sensors, m) { open(CarPage.Radios) } },
        { m ->
            Tile("Hors ligne", Icons.Rounded.DownloadDone, m) {
                scope.launch { start(app.library.tracks(app.cache.status.value.complete.toList()), true, "Aucun titre en cache pour l'instant") }
            }
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        tiles.chunked(if (wide) 3 else 2).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Gap)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        }
        Row(Modifier.height(72.dp), horizontalArrangement = Arrangement.spacedBy(Gap)) {
            CarButton(Icons.Rounded.Close, "Quitter le mode voiture", Modifier.width(72.dp).fillMaxHeight(), RowShape, colors.surfaceContainer, size = 30.dp, onClick = onExit)
            val track = state.track
            if (track != null) Surface({ open(CarPage.Playing) }, Modifier.weight(1f).fillMaxHeight(), shape = RowShape, color = colors.surfaceContainer) {
                Row(Modifier.padding(start = 10.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(track.cover, Modifier.size(52.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(track.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, Modifier.alpha(0.7f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    CarButton(
                        if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.playing) "Pause" else "Lecture",
                        Modifier.size(if (wide) 88.dp else 72.dp, 56.dp), RoundedCornerShape(18.dp), colors.primary, colors.onPrimary, 32.dp, onClick = app.player::toggle,
                    )
                    // Sur un écran étroit, le titre a besoin de la place.
                    if (wide) CarButton(Icons.Rounded.SkipNext, "Titre suivant", Modifier.padding(start = 8.dp).size(88.dp, 56.dp), RoundedCornerShape(18.dp),
                        colors.surfaceContainerHighest, size = 32.dp, onClick = app.player::next)
                }
            }
        }
    }
}

@Composable
private fun Playing(state: PlayerState, wide: Boolean, width: Dp, height: Dp, dictate: () -> Unit, onHome: () -> Unit) {
    val app = LocalApp.current
    val track = state.track ?: return
    val colors = MaterialTheme.colorScheme
    val saved by remember(track.id) { app.library.track(track.id) }.collectAsStateWithLifecycle(null)
    val liked = (saved?.likedAt ?: 0) > 0
    val like = { app.scope.launch { app.library.setLiked(track, !liked) }; Unit }
    val position by produceState(app.player.position, track.id, state.playing) {
        while (true) { value = app.player.position; delay(if (state.playing) 500 else 1000) }
    }
    val duration = app.player.duration

    val titles: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text(track.title, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, Modifier.alpha(0.7f), fontSize = 22.sp, lineHeight = 30.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val progress: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(
                { if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                trackColor = colors.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {},
            )
            Row(Modifier.fillMaxWidth().alpha(0.7f), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(position), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(if (duration > 0) formatTime(duration) else "", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    val controls: @Composable RowScope.(Dp) -> Unit = { h ->
        CarButton(Icons.Rounded.SkipPrevious, "Titre précédent", Modifier.weight(1f).height(h), TileShape, colors.surfaceContainerHighest, size = 48.dp, onClick = app.player::previous)
        Surface(app.player::toggle, Modifier.width(if (wide) 152.dp else 130.dp).height(h), shape = TileShape, color = colors.primary, contentColor = colors.onPrimary) {
            Box(contentAlignment = Alignment.Center) {
                if (state.loading) CircularProgressIndicator(Modifier.size(48.dp), colors.onPrimary, 5.dp)
                else Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.playing) "Pause" else "Lecture", Modifier.size(64.dp))
            }
        }
        CarButton(Icons.Rounded.SkipNext, "Titre suivant", Modifier.weight(1f).height(h), TileShape, colors.surfaceContainerHighest, size = 48.dp, onClick = app.player::next)
    }
    val heart = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder
    val heartLabel = if (liked) "Retirer des favoris" else "Ajouter aux favoris"
    val home: @Composable () -> Unit = {
        CarButton(Icons.Rounded.Apps, "Choisir autre chose", Modifier.size(72.dp, 64.dp), RoundedCornerShape(20.dp), colors.surfaceContainer, size = 32.dp, onClick = onHome)
    }

    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(track.cover, Modifier.size(minOf(height, width * 0.4f)), fullSize = true)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) { titles(Modifier.weight(1f)); home() }
            progress()
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                CarButton(heart, heartLabel, Modifier.size(64.dp, 112.dp), TileShape, colors.surfaceContainer, colors.primary, 32.dp, onClick = like)
                controls(112.dp)
            }
        }
    } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Mode voiture", Modifier.alpha(0.7f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            home()
        }
        // Les commandes occupent environ 460 dp ; la pochette prend le reste.
        Cover(track.cover, Modifier.align(Alignment.CenterHorizontally).size(minOf(width, (height - 460.dp).coerceAtLeast(96.dp))), fullSize = true)
        titles(Modifier.fillMaxWidth())
        progress()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { controls(120.dp) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabelButton(heart, if (liked) "Aimé" else "Favori", Modifier.weight(1f), like)
            LabelButton(Icons.Rounded.Mic, "Voix", Modifier.weight(1f), dictate)
        }
    }
}

/** Liste sans défilement : autant de lignes que l'écran en montre, et deux boutons pour changer de page. */
@Composable
private fun PagedList(title: String, empty: String, entries: List<CarEntry>, wide: Boolean, height: Dp, busy: Boolean = false, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // En-tête, et en portrait la rangée de boutons, déduits de la hauteur.
    val rows = ((height - (if (wide) 70.dp else 166.dp)) / 80.dp).toInt().coerceAtLeast(2)
    val pages = entries.chunked(rows)
    var index by rememberSaveable { mutableIntStateOf(0) }
    if (index > pages.lastIndex) index = maxOf(0, pages.lastIndex)
    val previous: @Composable (Modifier) -> Unit = { m ->
        CarButton(Icons.Rounded.KeyboardArrowUp, "Page précédente", m.alpha(if (index > 0) 1f else 0.4f), RowShape, colors.surfaceContainerHighest, size = 44.dp, enabled = index > 0) { index-- }
    }
    val next: @Composable (Modifier) -> Unit = { m ->
        CarButton(Icons.Rounded.KeyboardArrowDown, "Page suivante", m.alpha(if (index < pages.lastIndex) 1f else 0.4f), RowShape, colors.surfaceContainerHighest, size = 44.dp,
            enabled = index < pages.lastIndex) { index++ }
    }
    val counter: @Composable () -> Unit = {
        Text("${index + 1} / ${maxOf(1, pages.size)}", Modifier.alpha(0.7f).widthIn(min = 72.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
    val list: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.height(60.dp), horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
                CarButton(Icons.Rounded.ArrowBackIosNew, "Retour", Modifier.size(72.dp, 60.dp), RoundedCornerShape(20.dp), colors.surfaceContainer, size = 28.dp, onClick = onBack)
                Text(title, Modifier.weight(1f), fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (busy) CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 4.dp)
            }
            if (entries.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(empty, Modifier.alpha(0.7f), fontSize = 22.sp, textAlign = TextAlign.Center)
            }
            pages.getOrNull(index)?.forEach { e ->
                Surface(e.play, Modifier.weight(1f).fillMaxWidth(), enabled = !busy, shape = RowShape, color = colors.surfaceContainer) {
                    Row(Modifier.padding(start = 12.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (e.hue != null) Box(
                            Modifier.size(60.dp).clip(CoverShape)
                                .background(Brush.linearGradient(listOf(Color.hsl(e.hue, 0.5f, 0.42f), Color.hsl((e.hue + 40) % 360, 0.5f, 0.22f)))),
                        ) else Cover(e.cover, Modifier.size(60.dp), Icons.AutoMirrored.Rounded.QueueMusic)
                        Column(Modifier.padding(start = 18.dp)) {
                            Text(e.title, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.subtitle, Modifier.alpha(0.7f), fontSize = 17.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            // Une dernière page incomplète garde des lignes de la même hauteur.
            repeat(rows - (pages.getOrNull(index)?.size ?: rows)) { Spacer(Modifier.weight(1f)) }
        }
    }
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        list(Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.width(88.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            previous(Modifier.weight(1f).fillMaxWidth()); counter(); next(Modifier.weight(1f).fillMaxWidth())
        }
    } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        list(Modifier.weight(1f).fillMaxWidth())
        Row(Modifier.height(84.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            previous(Modifier.weight(1f).fillMaxHeight()); counter(); next(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun Tile(
    label: String, icon: ImageVector, modifier: Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest, content: Color = MaterialTheme.colorScheme.onSurface,
    tint: Color = MaterialTheme.colorScheme.primary, busy: Boolean = false, onClick: () -> Unit,
) = Surface(onClick, modifier, enabled = !busy, shape = TileShape, color = color, contentColor = content) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
        if (busy) CircularProgressIndicator(Modifier.size(40.dp), tint, 4.dp) else Icon(icon, null, Modifier.size(40.dp), tint)
        Text(label, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CarButton(
    icon: ImageVector, label: String, modifier: Modifier, shape: RoundedCornerShape, color: Color,
    tint: Color = MaterialTheme.colorScheme.onSurface, size: Dp = 40.dp, enabled: Boolean = true, onClick: () -> Unit,
) = Surface(onClick, modifier, enabled = enabled, shape = shape, color = color, contentColor = tint) {
    Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(size)) }
}

@Composable
private fun LabelButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) =
    Surface(onClick, modifier.height(84.dp), shape = RowShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary)
            Text(label, Modifier.padding(start = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
