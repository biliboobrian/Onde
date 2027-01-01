package app.onde.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.onde.OndeApp
import app.onde.data.Settings
import app.onde.data.Station
import app.onde.data.Track
import app.onde.data.isStation
import app.onde.data.sourceName
import app.onde.playback.PlayerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hauteur du mini-lecteur, comme sur le site. */
private val Mini = 72.dp
private val MiniCover = 48.dp

/**
 * Lecteur qui se déploie depuis le mini-lecteur : la pochette grandit en continu jusqu'à sa taille pleine.
 * [progress] va de 0 (réduit) à 1 (plein écran). Les deux états sont ceux du site.
 */
@Composable
fun PlayerSheet(progress: Animatable<Float, AnimationVector1D>, bottomBar: Dp) {
    val app = LocalApp.current
    val state by app.player.state.collectAsStateWithLifecycle()
    val track = state.track ?: return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val p = progress.value
    var showQueue by remember { mutableStateOf(false) }
    val animate = { target: Float -> scope.launch { progress.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow)) }; Unit }
    BackHandler(p > 0.5f) { animate(0f) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val collapsedTop = maxHeight - bottomBar - Mini - 8.dp
        val travel = with(density) { collapsedTop.toPx() }
        val screenWidth = maxWidth
        val margin = lerp(8.dp, 0.dp, p)
        val height = lerp(Mini, maxHeight, p)
        val width = maxWidth - margin * 2
        val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // Comme sur le site : au plus 46 % de la hauteur, et ce que laissent les commandes.
        val bigCover = minOf(maxWidth - 48.dp, maxHeight * 0.46f, (maxHeight - top - bottom - 440.dp).coerceAtLeast(120.dp))
        val corner = lerp(16.dp, 0.dp, p)

        Box(
            Modifier.offset(margin, collapsedTop * (1 - p)).size(width, height)
                .shadow(lerp(8.dp, 0.dp, p), RoundedCornerShape(corner))
                .clip(RoundedCornerShape(corner))
                .background(Onde.container)
                .draggable(
                    rememberDraggableState { delta -> scope.launch { progress.snapTo((progress.value - delta / travel).coerceIn(0f, 1f)) } },
                    Orientation.Vertical,
                    onDragStopped = { v -> animate(if (v < -800) 1f else if (v > 800) 0f else if (progress.value > 0.5f) 1f else 0f) },
                )
                .clickable(remember { MutableInteractionSource() }, null, enabled = p < 0.5f, onClickLabel = "Ouvrir le lecteur") { animate(1f) },
        ) {
            if (p > 0f) Box(Modifier.matchParentSize().alpha(p).background(Brush.verticalGradient(0f to Onde.container, 0.7f to Onde.bg)))

            if (p > 0.5f) TopBar(track, Modifier.padding(top = top + 12.dp, start = 12.dp, end = 12.dp).alpha((p - 0.5f) * 2)) { animate(0f) }

            // Pochette, commune aux deux états. Un glissement horizontal change de titre.
            val coverSize = lerp(MiniCover, bigCover, p)
            val expandedTop = top + 12.dp + 44.dp + 16.dp
            var swipe by remember { mutableFloatStateOf(0f) }
            val shape = RoundedCornerShape(lerp(12.dp, 20.dp, p))
            Cover(
                track.cover,
                Modifier.offset(lerp(12.dp, (screenWidth - bigCover) / 2, p), lerp((Mini - MiniCover) / 2, expandedTop, p)).size(coverSize)
                    .graphicsLayer { translationX = swipe }
                    .shadow(lerp(0.dp, 16.dp, p), shape)
                    .draggable(
                        rememberDraggableState { swipe += it }, Orientation.Horizontal, enabled = p > 0.9f,
                        onDragStopped = {
                            val limit = with(density) { bigCover.toPx() } / 4
                            if (swipe < -limit) app.player.next() else if (swipe > limit) app.player.previous()
                            Animatable(swipe).animateTo(0f) { swipe = value }
                        },
                    ),
                fullSize = true, shape = shape,
            )

            if (p < 0.5f) MiniControls(state, Modifier.alpha(1 - p * 2))
            if (p > 0.4f) Box(
                Modifier.fillMaxSize().padding(top = expandedTop + bigCover + 16.dp, bottom = bottom + 24.dp).alpha(((p - 0.4f) / 0.6f).coerceIn(0f, 1f)),
                contentAlignment = Alignment.TopCenter,
            ) {
                // Sur une tablette tenue droite, les commandes ne s'étirent pas d'un bord à l'autre.
                Controls(state, Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 24.dp), Arrangement.SpaceBetween) { showQueue = true }
            }
        }
    }
    if (showQueue) QueueSheet(state) { showQueue = false }
}

/** Lecteur toujours affiché, à droite des écrans larges. */
@Composable
fun PlayerPanel(modifier: Modifier) {
    val state by LocalApp.current.player.state.collectAsStateWithLifecycle()
    val track = state.track ?: return
    var showQueue by remember { mutableStateOf(false) }
    Column(
        modifier.background(Onde.surface).systemBarsPadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TopBar(track, Modifier.offset(x = 0.dp), null)
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val shape = RoundedCornerShape(20.dp)
            Cover(track.cover, Modifier.size(minOf(maxWidth, 360.dp)).shadow(16.dp, shape), fullSize = true, shape = shape)
        }
        Controls(state, Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { showQueue = true }
    }
    if (showQueue) QueueSheet(state) { showQueue = false }
}

@Composable
private fun TopBar(track: Track, modifier: Modifier, onCollapse: (() -> Unit)?) {
    val radio by LocalApp.current.radio.collectAsStateWithLifecycle()
    val sheets = LocalSheets.current
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (onCollapse != null) IconBtn(OndeIcons.down, "Fermer le lecteur", onCollapse)
        Text(
            if (isStation(track.id)) "Radio en direct" else radio ?: "Lecture en cours", Modifier.weight(1f), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = if (onCollapse != null) TextAlign.Center else null,
        )
        // Le menu des titres (favoris, playlists, hors-ligne) ne vaut pas pour un flux en direct.
        if (isStation(track.id)) Spacer(Modifier.size(44.dp)) else IconBtn(OndeIcons.more, "Actions pour ce titre", { sheets.open(track) })
    }
}

/** Enregistre ou retire une station, et le dit. */
fun toggleStation(app: OndeApp, station: Station) {
    val saved = app.settings.stations.value.any { it.id == station.id }
    app.messages.tryEmit(
        if (!app.settings.toggleStation(station)) "${Settings.MAX_STATIONS} stations au plus : retires-en une d'abord"
        else if (saved) "« ${station.name} » retirée de tes stations" else "« ${station.name} » ajoutée à tes stations"
    )
}

/** Position lue régulièrement, seulement tant que l'élément est affiché. */
@Composable
private fun playbackProgress(state: PlayerState): State<Long> {
    val player = LocalApp.current.player
    return produceState(player.position, state.track?.id, state.playing) {
        while (true) { value = player.position; delay(if (state.playing) 250 else 1000) }
    }
}

@Composable
private fun MiniControls(state: PlayerState, modifier: Modifier) {
    val player = LocalApp.current.player
    val track = state.track!!
    val position by playbackProgress(state)
    val liveTitle by LocalApp.current.liveTitle.collectAsStateWithLifecycle()
    val live = state.station != null
    Box(modifier.fillMaxWidth().height(Mini)) {
        Row(
            Modifier.fillMaxSize().padding(start = 12.dp + MiniCover + 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(if (live) liveTitle ?: "En direct" else track.artist, color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = player::toggle), contentAlignment = Alignment.Center) {
                if (state.loading) Spinner() else Icon(if (state.playing) OndeIcons.pause else OndeIcons.play, if (state.playing) "Pause" else "Lecture", Modifier.size(30.dp))
            }
            IconBtn(OndeIcons.next, "Titre suivant", player::next, iconSize = 30.dp, enabled = !live || state.index < state.queue.size - 1)
        }
        if (!live) Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth((position.toFloat() / player.duration.coerceAtLeast(1)).coerceIn(0f, 1f)).height(3.dp).background(Onde.primary),
        )
    }
}

/** Tout ce qui se trouve sous la pochette : titre, position, commandes, raccourcis et titre suivant. */
@Composable
private fun Controls(state: PlayerState, modifier: Modifier, arrangement: Arrangement.Vertical, onQueue: () -> Unit) {
    val app = LocalApp.current
    val player = app.player
    val sheets = LocalSheets.current
    val track = state.track!!
    val station = state.station
    val stations by app.settings.stations.flow.collectAsStateWithLifecycle()
    val liveTitle by app.liveTitle.collectAsStateWithLifecycle()
    val liked = if (station != null) stations.any { it.id == station.id } else track.id in LocalLiked.current
    val position by playbackProgress(state)
    var seeking by remember(track.id) { mutableStateOf<Float?>(null) }
    val duration = player.duration.coerceAtLeast(1)
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val sleep by app.sleep.collectAsStateWithLifecycle()
    val equalizer by app.settings.equalizer.flow.collectAsStateWithLifecycle()
    val upcoming = state.queue.getOrNull(state.index + 1)?.track

    Column(modifier, arrangement) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(track.title, fontSize = 22.sp, lineHeight = 30.8.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (station != null) Text(liveTitle ?: track.artist, color = Onde.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else Text(track.artist, Modifier.clickable(enabled = track.artist.isNotEmpty()) { sheets.openArtist(track.artist) },
                    color = Onde.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (station != null) IconBtn(if (liked) OndeIcons.heartFilled else OndeIcons.heart, if (liked) "Retirer de mes stations" else "Ajouter à mes stations",
                { toggleStation(app, station) }, tint = if (liked) Onde.primary else Color.Unspecified)
            else IconBtn(if (liked) OndeIcons.heartFilled else OndeIcons.heart, if (liked) "Retirer des favoris" else "Ajouter aux favoris",
                { app.scope.launch { app.library.setLiked(track, !liked) } }, tint = if (liked) Onde.primary else Color.Unspecified)
        }

        // Un direct n'a ni durée ni position : rien à parcourir.
        if (station != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (state.playing && !state.loading) Onde.danger else Onde.muted))
            Text(if (state.loading) "Connexion…" else if (state.playing) "En direct" else "En pause", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
        }
        else Column {
            val at = seeking ?: position.toFloat().coerceIn(0f, duration.toFloat())
            Range(at, { seeking = it }, Modifier.fillMaxWidth(), 0f..duration.toFloat(), step = 1000f, onDone = { seeking?.let { player.seek(it.toLong()) }; seeking = null })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val small = @Composable { text: String -> Text(text, color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp) }
                small(formatTime(at.toLong()))
                small(sourceName(track.id) + if (track.id in cache.complete) " · sur l'appareil" else "")
                small(formatTime(duration))
            }
        }

        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val alone = station != null && state.queue.size < 2
            IconBtn(OndeIcons.shuffle, "Lecture aléatoire", player::toggleShuffle, lit = state.shuffled, enabled = !alone)
            IconBtn(OndeIcons.previous, "Titre précédent", player::previous, size = 56.dp, iconSize = 36.dp, enabled = !alone)
            Box(Modifier.size(72.dp).clip(CircleShape).background(Onde.primary).clickable(role = Role.Button, onClick = player::toggle), contentAlignment = Alignment.Center) {
                if (state.loading) Spinner(color = Onde.onPrimary, track = Color.Transparent)
                else Icon(if (state.playing) OndeIcons.pause else OndeIcons.play, if (state.playing) "Pause" else "Lecture", Modifier.size(36.dp), Onde.onPrimary)
            }
            IconBtn(OndeIcons.next, "Titre suivant", player::next, size = 56.dp, iconSize = 36.dp, enabled = !alone)
            IconBtn(if (state.repeat == Player.REPEAT_MODE_ONE) OndeIcons.repeatOne else OndeIcons.repeat, "Répétition", player::cycleRepeat, lit = state.repeat != Player.REPEAT_MODE_OFF, enabled = !alone)
        }

        VolumeRow()

        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconBtn(OndeIcons.timer, "Minuteur de sommeil", { sheets.sleep = true }, lit = sleep != null)
            IconBtn(OndeIcons.eq, "Égaliseur", { sheets.equalizer = true }, lit = equalizer)
            IconBtn(OndeIcons.radio, "Lancer une radio à partir de ce titre", { player.startRadio(track) }, enabled = station == null)
            IconBtn(OndeIcons.playlistAdd, "Ajouter à une playlist", { sheets.addToPlaylist = listOf(track) }, enabled = station == null)
            IconBtn(OndeIcons.queue, "File d'attente", onQueue)
        }

        if (upcoming != null) Row(
            Modifier.fillMaxWidth().clip(CoverShape).background(Onde.surface2).clickable(onClick = onQueue).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("À suivre", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
            Text("${upcoming.title} · ${upcoming.artist}", Modifier.weight(1f), fontSize = 14.sp, lineHeight = 19.6.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(OndeIcons.up, null, Modifier.size(18.dp))
        }
        // Garde la même répartition quand rien ne suit.
        else Spacer(Modifier.height(0.dp))
    }
}

@Composable
private fun QueueSheet(state: PlayerState, onClose: () -> Unit) {
    val app = LocalApp.current
    val radio by app.radio.collectAsStateWithLifecycle()
    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    var saving by remember { mutableStateOf(false) }
    Sheet(onClose, radio ?: "File d'attente", scroll = false) {
        Row(Modifier.padding(start = Gutter, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${titles((state.queue.size - state.index - 1).coerceAtLeast(0))} à venir" + if (radioLoading) " · recherche…" else "",
                Modifier.weight(1f), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp,
            )
            Btn("Enregistrer", { saving = true }, style = BtnStyle.Text)
        }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            itemsIndexed(state.queue.drop(state.index), { _, e -> e.uid }) { offset, entry ->
                val i = state.index + offset
                TrackRow(entry.track, { if (offset == 0) onClose() else app.player.jumpTo(i) }, Modifier.animateItem(), current = offset == 0) {
                    if (offset > 0) {
                        IconBtn(OndeIcons.up, "Monter", { app.player.move(i, i - 1) }, iconSize = 20.dp, enabled = offset > 1)
                        IconBtn(OndeIcons.down, "Descendre", { app.player.move(i, i + 1) }, iconSize = 20.dp, enabled = i < state.queue.size - 1)
                        IconBtn(OndeIcons.close, "Retirer de la file", { app.player.removeAt(i) }, iconSize = 20.dp)
                    }
                }
            }
        }
    }
    if (saving) NameDialog("Enregistrer la file", radio.orEmpty(), "Enregistrer", { saving = false }) { name ->
        val tracks = state.queue.map { it.track }.filterNot { isStation(it.id) }
        app.scope.launch { app.library.createPlaylist(name, tracks); app.messages.emit("File enregistrée comme playlist") }
    }
}
