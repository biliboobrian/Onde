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
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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

private class CarEntry(val title: String, val subtitle: String, val play: () -> Unit)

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

    val open = { target: CarPage -> page = target }
    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    // Une radio met quelques secondes à démarrer : le lecteur s'affiche quand elle joue.
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(state.track?.id, radioLoading) { if (waiting && !radioLoading) { waiting = false; if (state.track != null) page = CarPage.Playing } }
    val radio by app.radio.collectAsStateWithLifecycle()
    val network by app.network.flow.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(Onde.bg)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) {
            val wide = maxWidth > maxHeight
            val track = state.track
            val body: @Composable (Modifier) -> Unit = { m ->
                Box(m) {
                    when (page) {
                        CarPage.Playing -> if (track == null) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Rien en lecture", color = Onde.muted, fontSize = 22.sp) } else Playing(state, wide)
                        CarPage.Home -> Tiles(wide, searching, network.online, dictate, start, open)
                        CarPage.Playlists -> {
                            val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(emptyList())
                            val entries = playlists.filter { it.count > 0 && it.id != app.settings.mixId.value }.map { p ->
                                CarEntry(p.name, titles(p.count)) { scope.launch { start(app.library.playlistTracks(p.id).first(), true, "Cette playlist est vide") } }
                            }
                            PagedList(entries, wide, radioLoading)
                        }
                        // Les stations en direct enregistrées passent devant les radios par style.
                        CarPage.Radios -> PagedList(app.settings.stations.value.map { s -> CarEntry(s.name, "En direct") { app.player.play(s); page = CarPage.Playing } } + moods.map { m -> CarEntry(m.name, "Radio") { waiting = true; app.player.startRadio(m.name, m.seeds) } }, wide, radioLoading)
                    }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                body(Modifier.weight(1f).fillMaxHeight())
                // Téléphone couché : pas de titre, les trois boutons de navigation restent à droite, toujours à la même place.
                Column(Modifier.width(88.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigBtn(OndeIcons.close, "Quitter le mode voiture", Modifier.weight(1f).fillMaxWidth(), icon = 36.dp, onClick = onExit)
                    BigBtn(OndeIcons.bars, "Lecture en cours", Modifier.weight(1f).fillMaxWidth(), icon = 36.dp, lit = page == CarPage.Playing, enabled = track != null) { open(CarPage.Playing) }
                    BigBtn(OndeIcons.apps, "Menu du mode voiture", Modifier.weight(1f).fillMaxWidth(), icon = 36.dp, lit = page == CarPage.Home) { open(CarPage.Home) }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (page == CarPage.Home) BigBtn(OndeIcons.close, "Quitter le mode voiture", Modifier.size(76.dp), onClick = onExit)
                    else BigBtn(OndeIcons.apps, "Accueil du mode voiture", Modifier.size(76.dp)) { open(CarPage.Home) }
                    Text(
                        when (page) { CarPage.Home -> "Mode voiture"; CarPage.Playing -> radio ?: "Lecture"; CarPage.Playlists -> "Playlists"; CarPage.Radios -> "Radios" },
                        Modifier.weight(1f), fontSize = 26.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (track != null && page != CarPage.Playing) BigBtn(OndeIcons.bars, "Lecture en cours", Modifier.size(76.dp), lit = true) { open(CarPage.Playing) }
                }
                body(Modifier.weight(1f).fillMaxWidth())
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter)) { Toast(it.visuals.message, large = true) }
        }
    }
}

/** Gros bouton du mode voiture : 76 dp, coins de 24 dp. */
@Composable
private fun BigBtn(
    glyph: ImageVector, label: String, modifier: Modifier, icon: Dp = 32.dp, lit: Boolean = false, enabled: Boolean = true,
    color: Color = if (lit) Onde.container else Onde.surface2, tint: Color = if (lit) Onde.primary else Onde.text, shape: RoundedCornerShape = RowShape, onClick: () -> Unit,
) = Box(
    modifier.clip(shape).background(color).clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.4f), contentAlignment = Alignment.Center,
) { Icon(glyph, label, Modifier.size(icon), tint) }

@Composable
private fun Tiles(wide: Boolean, searching: Boolean, online: Boolean, dictate: () -> Unit, start: (List<Track>, Boolean, String) -> Unit, open: (CarPage) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val mixId by app.settings.mixId.flow.collectAsStateWithLifecycle()
    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> Tile(if (searching) "Je cherche…" else "Dire un titre", OndeIcons.mic, m, accent = true, busy = searching, enabled = online, onClick = dictate) },
        { m -> Tile("Mix du jour", OndeIcons.sparkle, m, enabled = mixId >= 0) { scope.launch { start(app.library.playlistTracks(mixId).first(), false, "Le mix du jour n'est pas encore prêt") } } },
        { m -> Tile("Favoris", OndeIcons.heart, m) { scope.launch { start(app.library.liked().first(), true, "Aucun favori pour l'instant") } } },
        { m -> Tile("Playlists", OndeIcons.queue, m) { open(CarPage.Playlists) } },
        { m -> Tile("Radios", OndeIcons.radio, m, enabled = online) { open(CarPage.Radios) } },
        { m -> Tile("Hors ligne", OndeIcons.downloaded, m) { scope.launch { start(app.library.tracks(app.cache.status.value.complete.toList()), true, "Aucun titre sur cet appareil") } } },
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(if (wide) 3 else 2).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        }
    }
}

@Composable
private fun Tile(label: String, icon: ImageVector, modifier: Modifier, accent: Boolean = false, busy: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val content = if (accent) Onde.onPrimary else Onde.text
    Column(
        modifier.clip(TileShape).background(if (accent) Onde.primary else Onde.surface2).clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .alpha(if (enabled && !busy) 1f else 0.4f),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (busy) Spinner(color = content, track = Color.Transparent) else Icon(icon, null, Modifier.size(44.dp), content)
        Text(label, color = content, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Playing(state: PlayerState, wide: Boolean) {
    val app = LocalApp.current
    val track = state.track ?: return
    val station = state.station
    val stations by app.settings.stations.flow.collectAsStateWithLifecycle()
    val liveTitle by app.liveTitle.collectAsStateWithLifecycle()
    val liked = if (station != null) stations.any { it.id == station.id } else track.id in LocalLiked.current
    val position by produceState(app.player.position, track.id, state.playing) {
        while (true) { value = app.player.position; delay(if (state.playing) 500 else 1000) }
    }
    var seeking by remember(track.id) { mutableStateOf<Float?>(null) }
    val duration = app.player.duration.coerceAtLeast(1)

    val side: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Column {
                Text(track.title, fontSize = 30.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (station != null) liveTitle ?: "En direct" else track.artist, color = Onde.muted, fontSize = 22.sp, lineHeight = 30.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Un direct ne se parcourt pas.
            if (station == null) Column {
                val at = seeking ?: position.toFloat().coerceIn(0f, duration.toFloat())
                Range(at, { seeking = it }, Modifier.fillMaxWidth(), 0f..duration.toFloat(), step = 1000f, trackHeight = 20.dp, thumb = 40.dp, height = 56.dp,
                    onDone = { seeking?.let { app.player.seek(it.toLong()) }; seeking = null })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(at.toLong()), color = Onde.muted, fontSize = 18.sp)
                    Text(formatTime(duration), color = Onde.muted, fontSize = 18.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), if (wide) Arrangement.spacedBy(12.dp) else Arrangement.SpaceBetween, Alignment.CenterVertically) {
                val small = if (wide) Modifier.weight(1f).height(76.dp) else Modifier.size(76.dp)
                BigBtn(OndeIcons.previous, "Titre précédent", small, icon = 52.dp, onClick = app.player::previous)
                Box(
                    (if (wide) Modifier.weight(1.5f).height(108.dp) else Modifier.size(108.dp)).clip(RoundedCornerShape(36.dp)).background(Onde.primary)
                        .clickable(role = Role.Button, onClick = app.player::toggle),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.loading) Spinner(color = Onde.onPrimary, track = Color.Transparent)
                    else Icon(if (state.playing) OndeIcons.pause else OndeIcons.play, if (state.playing) "Pause" else "Lecture", Modifier.size(60.dp), Onde.onPrimary)
                }
                BigBtn(OndeIcons.next, "Titre suivant", small, icon = 52.dp, onClick = app.player::next)
                BigBtn(if (liked) OndeIcons.heartFilled else OndeIcons.heart, if (liked) "Retirer des favoris" else "Ajouter aux favoris", small, icon = 40.dp,
                    tint = if (liked) Onde.primary else Onde.text) { if (station != null) toggleStation(app, station) else app.scope.launch { app.library.setLiked(track, !liked) } }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val shape = RoundedCornerShape(24.dp)
        val w = maxWidth
        val h = maxHeight
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(track.cover, Modifier.size(minOf(w * 0.4f, h * 0.62f)), fullSize = true, shape = shape)
            side(Modifier.weight(1f))
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
            Cover(track.cover, Modifier.align(Alignment.CenterHorizontally).size(minOf(w * 0.7f, h * 0.42f)), fullSize = true, shape = shape)
            side(Modifier.fillMaxWidth())
        }
    }
}

/** Liste sans défilement : autant de cases que l'écran en montre, et deux boutons pour changer de page. */
@Composable
private fun PagedList(entries: List<CarEntry>, wide: Boolean, busy: Boolean) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    // Connu une fois la place mesurée.
    var pageCount by remember { mutableIntStateOf(1) }
    val list: @Composable (Modifier) -> Unit = { m ->
        BoxWithConstraints(m) {
            // Une colonne par tranche de 280 dp, une ligne par tranche de 80 dp (12 dp d'écart) : un téléphone couché en a deux de quatre.
            val columns = ((maxWidth + 12.dp) / 292.dp).toInt().coerceAtLeast(1)
            val lines = ((maxHeight + 12.dp) / 92.dp).toInt().coerceAtLeast(1)
            val pages = entries.chunked(columns * lines)
            val current = index.coerceIn(0, maxOf(0, pages.lastIndex))
            SideEffect { pageCount = maxOf(1, pages.size); if (index != current) index = current }
            if (entries.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Rien à afficher", color = Onde.muted, fontSize = 22.sp) }
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val shown = pages[current].chunked(columns)
                repeat(lines) { line ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(columns) { column ->
                            val e = shown.getOrNull(line)?.getOrNull(column)
                            if (e == null) Spacer(Modifier.weight(1f))
                            else Line(e, wide, !busy, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }
    val count: @Composable () -> Unit = {
        Text("${index + 1} / $pageCount" + if (busy) " · recherche…" else "", color = Onde.muted, textAlign = TextAlign.Center)
    }
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        list(Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.width(88.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BigBtn(OndeIcons.up, "Page précédente", Modifier.weight(1f).fillMaxWidth(), icon = 36.dp, enabled = index > 0) { index-- }
            count()
            BigBtn(OndeIcons.down, "Page suivante", Modifier.weight(1f).fillMaxWidth(), icon = 36.dp, enabled = index < pageCount - 1) { index++ }
        }
    } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        list(Modifier.weight(1f).fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            BigBtn(OndeIcons.up, "Page précédente", Modifier.size(120.dp, 76.dp), icon = 36.dp, enabled = index > 0) { index-- }
            count()
            BigBtn(OndeIcons.down, "Page suivante", Modifier.size(120.dp, 76.dp), icon = 36.dp, enabled = index < pageCount - 1) { index++ }
        }
    }
}

@Composable
private fun Line(e: CarEntry, wide: Boolean, enabled: Boolean, modifier: Modifier) {
    val box = modifier.clip(RowShape).background(Onde.surface2).clickable(enabled = enabled, role = Role.Button, onClick = e.play).alpha(if (enabled) 1f else 0.4f)
    val name: @Composable (Modifier) -> Unit = { Text(e.title, it, fontSize = 24.sp, lineHeight = 33.6.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val detail: @Composable () -> Unit = { Text(e.subtitle, color = Onde.muted, fontSize = 18.sp, lineHeight = 25.2.sp, maxLines = 1) }
    // Téléphone couché : le nom garde toute la largeur de sa case, le détail passe dessous.
    if (wide) Column(box.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) { name(Modifier); detail() }
    else Row(box.padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { name(Modifier.weight(1f)); detail() }
}
