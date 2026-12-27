package app.onde.ui

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import app.onde.data.sourceName
import app.onde.data.TrackSort
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.Track
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size

val CoverShape = RoundedCornerShape(12.dp)
val Gutter = 24.dp

/** Place réservée en bas des listes : mini-lecteur et barre d'onglets quand ils sont là, et barre système (gestes ou trois boutons). */
val BottomSpace: Dp
    @Composable get() {
        val layout = LocalLayout.current
        return (if (layout.panel) 0.dp else 64.dp) + (if (layout.rail) 0.dp else 64.dp) + 24.dp +
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    }

fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun countLabel(tracks: List<Track>): String {
    val minutes = tracks.sumOf { it.duration } / 60
    val length = if (minutes >= 60) "${minutes / 60} h ${"%02d".format(minutes % 60)}" else "$minutes min"
    return "${titles(tracks.size)} · $length"
}

fun titles(n: Int) = if (n > 1) "$n titres" else "$n titre"

@Composable
fun Cover(
    url: String?, modifier: Modifier = Modifier, fallback: ImageVector = Icons.Rounded.MusicNote,
    /** Charge l'image en pleine définition, pour une pochette affichée petite puis agrandie. */
    fullSize: Boolean = false,
) {
    val context = LocalContext.current
    Box(
        modifier.clip(CoverShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(fallback, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
        if (!url.isNullOrEmpty())
            AsyncImage(
                remember(url, fullSize) {
                    ImageRequest.Builder(context).data(url).apply { if (fullSize) size(Size.ORIGINAL) }.build()
                },
                null,
                // Les miniatures « hqdefault » (4:3) ont des bandes noires en haut et en bas : on zoome pour les sortir du cadre.
                Modifier.matchParentSize().scale(if ("hqdefault" in url) 1.35f else 1f),
                contentScale = ContentScale.Crop,
            )
    }
}

/** Pochette « empilée » pour les playlists et albums. */
@Composable
fun StackedCover(url: String?, size: Dp, modifier: Modifier = Modifier) {
    val edge = MaterialTheme.colorScheme.onSurface
    Box(modifier.width(size).padding(top = size * 0.07f), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.offset(y = -size * 0.07f).size(size * 0.82f, size / 2).clip(CoverShape).background(edge.copy(alpha = 0.15f)))
        Box(Modifier.offset(y = -size * 0.035f).size(size * 0.92f, size / 2).clip(CoverShape).background(edge.copy(alpha = 0.25f)))
        Cover(url, Modifier.size(size), Icons.AutoMirrored.Rounded.QueueMusic)
    }
}

@Composable
fun ShelfHeader(title: String, subtitle: String? = null, onShuffle: (() -> Unit)? = null, onMore: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onMore != null) Modifier.clickable(onClick = onMore) else Modifier)
            .heightIn(min = 56.dp).padding(start = Gutter, end = 12.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium)
        }
        if (onShuffle != null) FilledTonalIconButton(onShuffle) { Icon(Icons.Rounded.Shuffle, "Lecture aléatoire") }
        if (onMore != null) Icon(Icons.Rounded.ChevronRight, "Tout voir", Modifier.padding(12.dp))
    }
}

/** Ligne d'un titre : pochette 64 dp, titre, artiste, durée, fournisseur, état du cache. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMenu: (() -> Unit)? = null,
    current: Boolean? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val player = app.player.state.collectAsStateWithLifecycle()
    val cache = app.cache.status.collectAsStateWithLifecycle()
    val pinned by app.cache.pinned.collectAsStateWithLifecycle()
    val network by app.network.flow.collectAsStateWithLifecycle()
    // L'état du lecteur et du cache change sans cesse : la ligne ne se redessine que si sa propre réponse change.
    val active by remember(track.id, current) { derivedStateOf { current ?: (player.value.track?.id == track.id) } }
    val cached by remember(track.id) { derivedStateOf { track.id in cache.value.complete } }
    Row(
        modifier.fillMaxWidth()
            // À la télécommande : un appui long sur OK, ou la touche Menu, ouvre les options.
            .onKeyEvent { event -> (event.key == Key.Menu && onMenu != null).also { if (it && event.type == KeyEventType.KeyUp) onMenu?.invoke() } }
            // Toucher le titre en cours mène à l'écran de lecture au lieu de le recommencer ; la file d'attente décide elle-même.
            .combinedClickable(onClick = { if (active && current == null) sheets.openPlayer() else onClick() }, onLongClick = onMenu)
            .alpha(if (network.online || cached) 1f else 0.4f)
            .padding(start = Gutter, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(64.dp)) {
            Cover(track.cover, Modifier.fillMaxSize())
            if (active) Box(
                Modifier.align(Alignment.Center).size(32.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.GraphicEq, "En cours", Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                track.title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (active) FontWeight.Bold else null,
                color = if (active) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val state = when {
                    cached && track.id in pinned.orEmpty() -> Icons.Rounded.DownloadDone to "Hors-ligne"
                    track.id in pinned.orEmpty() -> Icons.Rounded.Downloading to "Téléchargement en attente"
                    cached -> Icons.Rounded.OfflineBolt to "En cache"
                    else -> null
                }
                if (state != null)
                    Icon(state.first, state.second, Modifier.size(16.dp).padding(end = 2.dp), MaterialTheme.colorScheme.primary)
                val length = if (track.duration > 0) " · ${formatTime(track.duration * 1000L)}" else ""
                Text(
                    track.artist + length + " · " + sourceName(track.id), Modifier.alpha(0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        trailing()
        if (onMenu != null) IconButton(onMenu) { Icon(Icons.Rounded.MoreHoriz, "Options") }
    }
}

/** Grande carte verticale des étagères horizontales. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaCard(
    title: String, subtitle: String, cover: String?, onClick: () -> Unit,
    stacked: Boolean = false, onMenu: (() -> Unit)? = null, badge: ImageVector? = null,
) {
    Column(Modifier.clip(CoverShape).combinedClickable(onClick = onClick, onLongClick = onMenu).padding(4.dp).width(144.dp)) {
        Box {
            if (stacked) StackedCover(cover, 144.dp) else Cover(cover, Modifier.padding(top = 10.dp).size(144.dp))
            if (badge != null) Box(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).size(32.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(badge, null, Modifier.size(18.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(subtitle, Modifier.alpha(0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
    }
}

/** Onglets en pilules. */
@Composable
fun <T> PillTabs(tabs: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(tabs) { tab ->
            val on = tab == selected
            Surface(
                onClick = { onSelect(tab) },
                shape = if (on) CoverShape else CircleShape,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
            ) { Text(label(tab), Modifier.padding(horizontal = 18.dp, vertical = 12.dp), style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
fun ScreenTitle(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.Rounded.ArrowBackIosNew, "Retour", Modifier.size(20.dp)) }
        Text(
            title, Modifier.weight(1f).padding(horizontal = 12.dp).basicMarquee(), maxLines = 1,
            fontSize = 22.sp, fontWeight = FontWeight.Bold,
        )
        actions()
    }
}

@Composable
fun Message(icon: ImageVector, title: String, text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(56.dp), MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(text, Modifier.padding(top = 4.dp).alpha(0.66f), textAlign = TextAlign.Center)
        if (action != null) Button(onAction, Modifier.padding(top = 16.dp)) { Text(action) }
    }
}

/** Sur une télévision, haut et bas quittent un champ de saisie au lieu d'y rester bloqués. */
fun Modifier.leaveWithArrows() = composed {
    if (!LocalLayout.current.tv) return@composed this
    val focus = LocalFocusManager.current
    onPreviewKeyEvent { event ->
        val direction = when (event.key) { Key.DirectionDown -> FocusDirection.Down; Key.DirectionUp -> FocusDirection.Up; else -> null }
        if (direction != null && event.type == KeyEventType.KeyDown) focus.moveFocus(direction)
        direction != null
    }
}

fun Modifier.verticalScrollable() = composed { verticalScroll(rememberScrollState()) }

@Composable
fun Loading() = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true) },
        confirmButton = { TextButton({ onConfirm(name.trim()); onDismiss() }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Annuler") } },
    )
}

/** Champ de recherche dans une liste ; la croix ou le bouton retour l'effacent. */
@Composable
fun FilterField(query: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BackHandler(query.isNotEmpty()) { onChange(""); focus.clearFocus() }
    TextField(
        query, onChange, modifier.leaveWithArrows(), singleLine = true, shape = CircleShape,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton({ onChange(""); focus.clearFocus() }) { Icon(Icons.Rounded.Close, "Effacer") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
    )
}

@Composable
fun SortButton(sort: TrackSort, onSort: (TrackSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) {
            Icon(Icons.AutoMirrored.Rounded.Sort, "Trier", tint = if (sort == TrackSort.Default) LocalContentColor.current else MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(open, { open = false }) {
            TrackSort.entries.forEach { s ->
                DropdownMenuItem({ Text(s.label) }, { onSort(s); open = false }, trailingIcon = { if (s == sort) Icon(Icons.Rounded.Check, "Choisi") })
            }
        }
    }
}
