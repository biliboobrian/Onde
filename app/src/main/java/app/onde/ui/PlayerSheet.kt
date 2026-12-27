package app.onde.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.onde.data.Track
import app.onde.playback.PlayerState
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private val Mini = 64.dp

/**
 * Lecteur qui se déploie depuis une pilule flottante : la pochette grandit en continu
 * de 64 dp jusqu'à sa taille pleine. [progress] va de 0 (réduit) à 1 (plein écran).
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
        // Les commandes occupent environ 330 dp ; la pochette prend le reste.
        val bigCover = minOf(maxWidth - 48.dp, 384.dp, (maxHeight - top - bottom - 400.dp).coerceAtLeast(120.dp))

        Box(
            Modifier.offset(margin, collapsedTop * (1 - p)).size(width, height)
                .clip(RoundedCornerShape(lerp(12.dp, 0.dp, p)))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .draggable(
                    rememberDraggableState { delta -> scope.launch { progress.snapTo((progress.value - delta / travel).coerceIn(0f, 1f)) } },
                    Orientation.Vertical,
                    onDragStopped = { v -> animate(if (v < -800) 1f else if (v > 800) 0f else if (progress.value > 0.5f) 1f else 0f) },
                )
                .clickable(remember { MutableInteractionSource() }, null, enabled = p < 0.5f) { animate(1f) },
        ) {
            if (p > 0f) Backdrop(track.cover, Modifier.matchParentSize().alpha(p))

            // Barre du haut
            if (p > 0.5f) TopBar(track, Modifier.padding(top = top).alpha((p - 0.5f) * 2)) { animate(0f) }

            // Pochette, commune aux deux états. Un glissement horizontal change de titre.
            val coverSize = lerp(Mini, bigCover, p)
            val expandedTop = top + 72.dp
            var swipe by remember { mutableFloatStateOf(0f) }
            Cover(
                track.cover,
                Modifier.offset(lerp(0.dp, (screenWidth - bigCover) / 2, p), lerp(0.dp, expandedTop, p)).size(coverSize)
                    .graphicsLayer { translationX = swipe }
                    .draggable(
                        rememberDraggableState { swipe += it }, Orientation.Horizontal, enabled = p > 0.9f,
                        onDragStopped = {
                            val limit = size(bigCover, density) / 4
                            if (swipe < -limit) app.player.next() else if (swipe > limit) app.player.previous()
                            Animatable(swipe).animateTo(0f) { swipe = value }
                        },
                    ),
                fullSize = true,
            )

            if (p < 0.5f) MiniControls(state, Modifier.alpha(1 - p * 2))
            if (p > 0.4f) Column(
                Modifier.fillMaxSize().padding(top = expandedTop + bigCover, bottom = bottom).alpha(((p - 0.4f) / 0.6f).coerceIn(0f, 1f)),
                verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Sur une tablette tenue droite, les commandes ne s'étirent pas d'un bord à l'autre.
                Box(Modifier.widthIn(max = 560.dp)) { FullControls(state) }
                Box(Modifier.widthIn(max = 560.dp)) { BottomActions { showQueue = true } }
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
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Backdrop(track.cover, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            TopBar(track, Modifier, null)
            // La pochette prend la place que laissent les commandes.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Cover(track.cover, Modifier.size(minOf(maxWidth - 48.dp, maxHeight - 16.dp).coerceAtLeast(0.dp)), fullSize = true)
            }
            FullControls(state)
            BottomActions { showQueue = true }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (showQueue) QueueSheet(state) { showQueue = false }
}

@Composable
private fun TopBar(track: Track, modifier: Modifier, onCollapse: (() -> Unit)?) {
    val radio by LocalApp.current.radio.collectAsStateWithLifecycle()
    val sheets = LocalSheets.current
    Row(modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onCollapse != null) IconButton(onCollapse) { Icon(Icons.Rounded.KeyboardArrowDown, "Réduire") }
        IconButton({ sheets.equalizer = true }) { Icon(Icons.Rounded.Tune, "Égaliseur") }
        Text(
            radio ?: "En cours de lecture", Modifier.weight(1f).wrapContentWidth().basicMarquee(), maxLines = 1,
            style = MaterialTheme.typography.titleSmall,
        )
        SleepButton()
        IconButton({ sheets.open(track) }) { Icon(Icons.Rounded.MoreHoriz, "Options") }
    }
}

private fun size(dp: Dp, density: androidx.compose.ui.unit.Density) = with(density) { dp.toPx() }

/** Pochette floutée en mouvement lent, fondue vers la couleur du thème. */
@Composable
private fun Backdrop(cover: String, modifier: Modifier) {
    val context = LocalContext.current
    val motion = rememberInfiniteTransition(label = "fond")
    val t by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(24_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "t")
    val tint = MaterialTheme.colorScheme.background
    Box(modifier.background(tint)) {
        // Chargée en tout petit : floue même avant Android 12, où Modifier.blur est sans effet.
        AsyncImage(
            remember(cover) { ImageRequest.Builder(context).data(cover).size(32).build() }, null,
            Modifier.matchParentSize().graphicsLayer {
                scaleX = 1.3f + 0.3f * t; scaleY = scaleX
                translationX = size.width * 0.1f * (t - 0.5f); translationY = size.height * 0.08f * (0.5f - t)
            }.blur(32.dp),
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.matchParentSize().background(tint.copy(alpha = 0.25f)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.2f to Color.Transparent, 0.75f to tint.copy(alpha = 0.85f), 1f to tint)))
    }
}

/** Position lue régulièrement, seulement tant que l'élément est affiché. */
@Composable
private fun playbackProgress(state: PlayerState): State<Pair<Long, Long>> {
    val player = LocalApp.current.player
    return produceState(player.position to player.buffered, state.track?.id, state.playing) {
        while (true) { value = player.position to player.buffered; delay(if (state.playing) 250 else 1000) }
    }
}

@Composable
private fun MiniControls(state: PlayerState, modifier: Modifier) {
    val player = LocalApp.current.player
    val track = state.track!!
    val progress by playbackProgress(state)
    Box(modifier.fillMaxWidth().height(Mini)) {
        Row(Modifier.fillMaxSize().padding(start = Mini + 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(track.title, Modifier.basicMarquee(), maxLines = 1, fontWeight = FontWeight.Bold)
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            PlayButton(state, 48.dp, 28.dp)
            IconButton(player::next) { Icon(Icons.Rounded.SkipNext, "Suivant") }
        }
        LinearProgressIndicator(
            { (progress.first.toFloat() / player.duration.coerceAtLeast(1)).coerceIn(0f, 1f) },
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp), trackColor = Color.Transparent, gapSize = 0.dp, drawStopIndicator = {},
        )
    }
}

@Composable
private fun PlayButton(state: PlayerState, box: Dp, icon: Dp) {
    val player = LocalApp.current.player
    Box(Modifier.size(box).clip(CircleShape).clickable(onClick = player::toggle), contentAlignment = Alignment.Center) {
        if (state.loading) CircularProgressIndicator(Modifier.size(box - 8.dp), strokeWidth = 3.dp)
        Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.playing) "Pause" else "Lire", Modifier.size(icon))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullControls(state: PlayerState) {
    val app = LocalApp.current
    val player = app.player
    val sheets = LocalSheets.current
    val track = state.track!!
    val saved by remember(track.id) { app.library.track(track.id) }.collectAsStateWithLifecycle(null)
    val liked = (saved?.likedAt ?: 0) > 0
    val progress by playbackProgress(state)
    var seeking by remember(track.id) { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    val duration = player.duration.coerceAtLeast(1)
    val accent = MaterialTheme.colorScheme.tertiary

    Column {
        Row(Modifier.padding(start = Gutter, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(track.title, Modifier.basicMarquee(), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(track.artist, Modifier.clickable(enabled = track.artist.isNotEmpty()) { sheets.openArtist(track.artist) },
                    fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ app.scope.launch { app.library.setLiked(track, !liked) } }, Modifier.size(56.dp)) {
                Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    if (liked) "Retirer des favoris" else "Ajouter aux favoris", Modifier.size(32.dp), if (liked) accent else LocalContentColor.current)
            }
        }

        val fraction = seeking ?: (progress.first.toFloat() / duration).coerceIn(0f, 1f)
        val slider = remember(track.id) { SliderState(fraction) }
        SideEffect { slider.value = fraction }
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Slider(
                slider, { seeking = it }, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                onValueChangeFinished = { seeking?.let { player.seek((it * duration).toLong()) }; seeking = null },
                // Cerclé quand la télécommande ou le clavier est dessus : gauche et droite déplacent alors la lecture.
                thumb = {
                    Box(Modifier.size(20.dp).background(accent, CircleShape)
                        .then(if (focused) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier))
                },
                track = {
                    // Trait fin à trois niveaux : total, mis en mémoire, joué.
                    val line = MaterialTheme.colorScheme.onSurface
                    val loaded = (progress.second.toFloat() / duration).coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(2.dp).background(line.copy(alpha = 0.25f))) {
                        Box(Modifier.fillMaxWidth(loaded).fillMaxHeight().background(accent.copy(alpha = 0.5f)))
                        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(accent))
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime((fraction * duration).toLong()), style = MaterialTheme.typography.bodyMedium)
            Text(formatTime(duration), Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium)
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton(player::toggleShuffle, Modifier.size(56.dp)) {
                Icon(Icons.Rounded.Shuffle, "Lecture aléatoire", tint = if (state.shuffled) accent else LocalContentColor.current)
            }
            IconButton(player::previous, Modifier.size(64.dp)) { Icon(Icons.Rounded.SkipPrevious, "Précédent", Modifier.size(40.dp)) }
            PlayButton(state, 72.dp, 56.dp)
            IconButton(player::next, Modifier.size(64.dp)) { Icon(Icons.Rounded.SkipNext, "Suivant", Modifier.size(40.dp)) }
            IconButton(player::cycleRepeat, Modifier.size(56.dp)) {
                Icon(if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Répéter",
                    tint = if (state.repeat != Player.REPEAT_MODE_OFF) accent else LocalContentColor.current)
            }
        }
    }
}

@Composable
private fun BottomActions(onQueue: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val track = app.player.state.collectAsStateWithLifecycle().value.track ?: return
    val saved by remember(track.id) { app.library.track(track.id) }.collectAsStateWithLifecycle(null)
    val offline = saved?.offline == true
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        TextButton(onQueue) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, null)
            Text("File d'attente", Modifier.padding(start = 8.dp))
        }
        Row {
            IconButton({ app.player.block(track, wholeArtist = false) }) { Icon(Icons.Rounded.ThumbDown, "Ne plus proposer ce titre") }
            IconButton({ app.player.startRadio(track) }) { Icon(Icons.Rounded.Sensors, "Radio similaire") }
            IconButton({ sheets.addToPlaylist = listOf(track) }) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Ajouter à une playlist") }
            IconButton({ app.scope.launch { app.library.setOffline(track, !offline) } }) {
                Icon(if (offline) Icons.Rounded.DownloadDone else Icons.Rounded.Download, if (offline) "Ne plus garder hors-ligne" else "Garder hors-ligne")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(state: PlayerState, onClose: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val tv = LocalLayout.current.tv
    var queue by remember(state.queue) { mutableStateOf(state.queue) }
    val list = rememberLazyListState(maxOf(0, state.index))
    var dragged by remember { mutableStateOf<Long?>(null) }
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        queue = queue.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = Gutter, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("File d'attente", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val upcoming = state.queue.drop(state.index + 1)
                Text("${titles(upcoming.size)} à venir · ${upcoming.count { it.track.id in cache.complete }} déjà en cache",
                    Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium)
            }
            IconButton({ sheets.addToPlaylist = state.queue.map { it.track }; onClose() }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Enregistrer la file dans une playlist")
            }
        }
        LazyColumn(Modifier.fillMaxHeight(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(queue, { _, e -> e.uid }) { i, entry ->
                ReorderableItem(reorder, entry.uid) { dragging ->
                    Surface(color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent) {
                        TrackRow(entry.track, { if (i == state.index) onClose() else app.player.jumpTo(i) }, current = i == state.index) {
                            IconButton({ app.player.removeAt(i) }) { Icon(Icons.Rounded.Close, "Retirer", Modifier.alpha(0.5f)) }
                            // Déplacer demande un glissement du doigt.
                            if (!tv) IconButton({}, Modifier.draggableHandle(
                                onDragStarted = { dragged = entry.uid },
                                onDragStopped = {
                                    val from = state.queue.indexOfFirst { it.uid == dragged }
                                    val to = queue.indexOfFirst { it.uid == dragged }
                                    if (from >= 0 && to >= 0 && from != to) app.player.move(from, to)
                                },
                            )) { Icon(Icons.Rounded.DragHandle, "Déplacer", Modifier.alpha(0.5f)) }
                        }
                    }
                }
            }
        }
    }
}
