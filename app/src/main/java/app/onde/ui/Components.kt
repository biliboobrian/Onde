package app.onde.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
        return (if (layout.panel) 0.dp else 72.dp) + (if (layout.rail) 0.dp else 64.dp) + 32.dp +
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

val LocalLiked = compositionLocalOf<Set<String>> { emptySet() }

/** Pochette carrée aux coins arrondis. [playing] non nul : c'est le titre en cours, voilé, avec trois barres qui dansent pendant la lecture. */
@Composable
fun Cover(
    url: String?, modifier: Modifier = Modifier, fallback: ImageVector = OndeIcons.note,
    /** Charge l'image en pleine définition, pour une pochette affichée petite puis agrandie. */
    fullSize: Boolean = false,
    playing: Boolean? = null,
    shape: Shape = CoverShape,
) {
    val context = LocalContext.current
    Box(modifier.clip(shape).background(Onde.surface2), contentAlignment = Alignment.Center) {
        Icon(fallback, null, tint = Onde.muted)
        if (!url.isNullOrEmpty())
            AsyncImage(
                remember(url, fullSize) {
                    ImageRequest.Builder(context).data(url).apply { if (fullSize) size(Size.ORIGINAL) }.build()
                },
                null,
                // Les miniatures « hqdefault » (4:3) ont des bandes noires en haut et en bas : on zoome pour les sortir du cadre.
                Modifier.matchParentSize().scale(if ("hqdefault" in url || "sddefault" in url) 1.35f else 1f),
                contentScale = ContentScale.Crop,
            )
        if (playing != null) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) { Bars(playing) }
    }
}

/** Trois barres blanches qui montent et descendent tant que la musique joue. */
@Composable
private fun Bars(moving: Boolean) {
    val time = rememberInfiniteTransition(label = "barres")
    Row(Modifier.height(18.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        repeat(3) { i ->
            val height = if (moving) time.animateFloat(
                5f, 18f, infiniteRepeatable(tween(450, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(i * 300)), label = "barre",
            ).value else listOf(9f, 18f, 12f)[i]
            Box(Modifier.width(4.dp).height(height.dp).background(Color.White, RoundedCornerShape(2.dp)))
        }
    }
}

/** Pochette « empilée » pour les playlists et albums : deux bords dépassent au-dessus. */
@Composable
fun StackedCover(url: String?, size: Dp, modifier: Modifier = Modifier) {
    val near = lerp(Onde.bg, Onde.text, 0.25f)
    val far = lerp(Onde.bg, Onde.text, 0.15f)
    Box(modifier.width(size).padding(top = 10.dp), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.offset(y = (-10).dp).size(size - 6.dp, size / 2).clip(CoverShape).background(far))
        Box(Modifier.offset(y = (-5).dp).size(size - 2.dp, size / 2).clip(CoverShape).background(near))
        Cover(url, Modifier.size(size), OndeIcons.queue)
    }
}

/** Titre de rubrique, avec à droite un lien ([action]) ou un contenu libre. */
@Composable
fun ShelfHeader(title: String, subtitle: String? = null, onShuffle: (() -> Unit)? = null, action: String = "Tout voir", onMore: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Gutter, end = 12.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Onde.muted, fontSize = 14.sp)
        }
        if (onShuffle != null) IconBtn(OndeIcons.shuffle, "Lecture aléatoire", onShuffle)
        if (onMore != null) Btn(action, onMore, style = BtnStyle.Text)
    }
}

/** Bouton rond de 44 dp autour d'une icône. [lit] : la fonction est active. */
@Composable
fun IconBtn(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 44.dp, iconSize: Dp = 24.dp, filled: Boolean = false, tonal: Boolean = false, lit: Boolean = false, enabled: Boolean = true,
    tint: Color = Color.Unspecified,
) {
    val background = when { filled -> Onde.primary; tonal || lit -> Onde.container; else -> Color.Transparent }
    val color = when { tint != Color.Unspecified -> tint; filled -> Onde.onPrimary; lit -> Onde.primary; else -> LocalContentColor.current }
    Box(
        modifier.size(size).clip(CircleShape).background(background).clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(iconSize), tint = color) }
}

enum class BtnStyle { Filled, Tonal, Text }

/** Bouton du site : 44 dp de haut, coins ronds, texte demi-gras. */
@Composable
fun Btn(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, style: BtnStyle = BtnStyle.Filled,
    icon: ImageVector? = null, enabled: Boolean = true, danger: Boolean = false,
) {
    val background = when (style) { BtnStyle.Filled -> Onde.primary; BtnStyle.Tonal -> Onde.container; BtnStyle.Text -> Color.Transparent }
    val color = when { danger -> Onde.danger; style == BtnStyle.Filled -> Onde.onPrimary; style == BtnStyle.Tonal -> Onde.text; else -> Onde.primary }
    Row(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(background).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f).padding(horizontal = if (style == BtnStyle.Text) 12.dp else 22.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = color)
        Text(label, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Carte pleine largeur : une icône ou une pochette, un texte, parfois un bouton. [accent] : teintée. */
@Composable
fun Card(modifier: Modifier = Modifier, accent: Boolean = false, enabled: Boolean = true, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).clip(CoverShape).background(if (accent) Onde.container else Onde.surface2)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier).alpha(if (enabled) 1f else 0.4f).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), content = content,
    )
}

/** Intertitre coloré des listes de réglages. */
@Composable
fun Label(text: String) = Text(text, Modifier.padding(start = Gutter, end = Gutter, top = 20.dp, bottom = 4.dp), color = Onde.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)

/** Rond qui tourne pendant un chargement. */
@Composable
fun Spinner(modifier: Modifier = Modifier, color: Color = Onde.primary, track: Color = Onde.surface2) =
    CircularProgressIndicator(modifier.size(28.dp), color = color, trackColor = track, strokeWidth = 3.dp)

/** Ligne d'un titre : pochette, titre sur une ligne, puis favori, état hors-ligne, artiste et durée. */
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
    val playing by remember { derivedStateOf { player.value.playing } }
    val cached by remember(track.id) { derivedStateOf { track.id in cache.value.complete } }
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp)
            // À la télécommande : un appui long sur OK, ou la touche Menu, ouvre les options.
            .onKeyEvent { event -> (event.key == Key.Menu && onMenu != null).also { if (it && event.type == KeyEventType.KeyUp) onMenu?.invoke() } }
            // Toucher le titre en cours mène à l'écran de lecture au lieu de le recommencer ; la file d'attente décide elle-même.
            .combinedClickable(onClick = { if (active && current == null) sheets.openPlayer() else onClick() }, onLongClick = onMenu)
            .alpha(if (network.online || cached) 1f else 0.4f)
            .padding(start = Gutter, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(track.cover, Modifier.size(56.dp), playing = if (active) playing else null)
        Column(Modifier.weight(1f)) {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (active) FontWeight.Bold else null, color = if (active) Onde.primary else Color.Unspecified,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (track.id in LocalLiked.current) Icon(OndeIcons.heartFilled, "Favori", Modifier.size(14.dp), Onde.primary)
                val here = track.id in pinned.orEmpty()
                when {
                    here && cached -> Icon(OndeIcons.downloaded, "Gardé hors-ligne", Modifier.size(14.dp), Onde.primary)
                    here -> Icon(OndeIcons.download, "Hors-ligne, en attente de téléchargement", Modifier.size(14.dp), Onde.muted)
                    cached -> Icon(OndeIcons.bolt, "En cache", Modifier.size(14.dp), Onde.muted)
                }
                val length = if (track.duration > 0) " · ${formatTime(track.duration * 1000L)}" else ""
                Text(track.artist + length, color = Onde.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
        if (onMenu != null) IconBtn(OndeIcons.more, "Actions pour ${track.title}", onMenu)
    }
}

/** Case des étagères horizontales : pochette, titre sur deux lignes, sous-titre. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaCard(
    title: String, subtitle: String, cover: String?, onClick: () -> Unit,
    stacked: Boolean = false, onMenu: (() -> Unit)? = null, badge: ImageVector? = null, round: Boolean = false,
    /** Dans une grille : la pochette prend toute la largeur de la case. */
    modifier: Modifier = Modifier, fill: Boolean = false, icon: ImageVector = OndeIcons.note,
) {
    Column(
        modifier.clip(CoverShape).combinedClickable(onClick = onClick, onLongClick = onMenu).padding(4.dp).then(if (fill) Modifier.fillMaxWidth() else Modifier.width(144.dp)),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            if (stacked) StackedCover(cover, 144.dp)
            else Cover(cover, if (fill) Modifier.fillMaxWidth().aspectRatio(1f) else Modifier.size(144.dp), if (round) OndeIcons.person else icon, shape = if (round) CircleShape else CoverShape)
            if (badge != null) Box(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).size(30.dp).background(Onde.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(badge, null, Modifier.size(18.dp), Onde.onPrimary) }
        }
        Text(title, Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 19.6.sp, fontWeight = FontWeight.SemiBold,
            textAlign = if (round) TextAlign.Center else null)
        if (subtitle.isNotEmpty()) Text(subtitle, color = Onde.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 19.6.sp)
    }
}

/** Onglets en pilules. */
@Composable
fun <T> PillTabs(tabs: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(tabs) { tab -> Pill(label(tab), tab == selected) { onSelect(tab) } }
    }
}

/** Pilule d'onglet ou de choix ; celle qui est choisie se colore et ses coins se resserrent. */
@Composable
fun Pill(label: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Text(
    label,
    Modifier.clip(if (on) CoverShape else RoundedCornerShape(22.dp)).background(if (on) Onde.primary else Onde.surface2)
        .clickable(enabled = enabled, role = Role.Tab, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(horizontal = 18.dp, vertical = 10.dp),
    color = if (on) Onde.onPrimary else Onde.text, fontSize = 14.sp, lineHeight = 19.6.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** Pilules qui passent à la ligne. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(content: @Composable FlowRowScope.() -> Unit) = FlowRow(
    Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
)

/** Barre de titre d'un écran : 64 dp, un retour éventuel, le titre, puis des boutons. */
@Composable
fun ScreenTitle(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) IconBtn(OndeIcons.back, "Retour", onBack)
        Text(
            title, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontSize = 22.sp, lineHeight = 30.8.sp, fontWeight = FontWeight.Bold,
        )
        actions()
    }
}

/** Écran vide ou erreur : une grande icône, un titre, une phrase, parfois un bouton. */
@Composable
fun Message(icon: ImageVector?, title: String, text: String, action: String? = null, actionIcon: ImageVector? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(48.dp), Onde.primary)
        if (title.isNotEmpty()) Text(title, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (text.isNotEmpty()) Text(text, color = Onde.muted, textAlign = TextAlign.Center)
        if (action != null) Btn(action, onAction, Modifier.padding(top = 12.dp), icon = actionIcon)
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
fun Loading() = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { Spinner() }

/** Champ de saisie du site : une pilule pleine, sans bordure. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, height: Dp = 52.dp,
    leading: ImageVector? = null, password: Boolean = false, keyboard: KeyboardOptions = KeyboardOptions.Default,
    onDone: (() -> Unit)? = null, enabled: Boolean = true, interaction: MutableInteractionSource? = null, trailing: @Composable (() -> Unit)? = null,
) {
    BasicTextField(
        value, onChange, modifier.height(height).clip(RoundedCornerShape(height / 2)).background(Onde.surface2).leaveWithArrows(),
        enabled = enabled, singleLine = true, textStyle = LocalTextStyle.current.copy(color = Onde.text), cursorBrush = SolidColor(Onde.primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = keyboard, keyboardActions = KeyboardActions { onDone?.invoke() }, interactionSource = interaction,
    ) { inner ->
        Row(Modifier.padding(start = if (leading != null) 14.dp else 20.dp, end = if (trailing != null) 4.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) Icon(leading, null, Modifier.padding(end = 10.dp).size(20.dp), Onde.muted)
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(hint, color = Onde.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
            trailing?.invoke()
        }
    }
}

/** Champ de recherche dans une liste ; la croix ou le bouton retour l'effacent. */
@Composable
fun FilterField(query: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BackHandler(query.isNotEmpty()) { onChange(""); focus.clearFocus() }
    Field(
        query, onChange, hint, modifier, height = 44.dp, keyboard = KeyboardOptions(imeAction = ImeAction.Search), onDone = { focus.clearFocus() },
        trailing = if (query.isEmpty()) null else ({ IconBtn(OndeIcons.close, "Effacer", { onChange(""); focus.clearFocus() }, size = 40.dp, iconSize = 20.dp) }),
    )
}

/** Liste déroulante en pilule, comme les `select` du site. */
@Composable
fun <T> Picker(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, description: String? = null, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(Onde.surface2).clickable(onClickLabel = description) { open = true }.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { Text(label(selected), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        DropdownMenu(open, { open = false }, containerColor = Onde.surface2, shape = CoverShape) {
            options.forEach { o ->
                DropdownMenuItem({ Text(label(o), color = if (o == selected) Onde.primary else Onde.text) }, { onPick(o); open = false })
            }
        }
    }
}

@Composable
fun SortButton(sort: TrackSort, onSort: (TrackSort) -> Unit) = Picker(TrackSort.entries, sort, { it.label }, description = "Trier", onPick = onSort)

/** Interrupteur du site : 52 × 32 dp, la pastille glisse. */
@Composable
fun Toggle(checked: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val at by animateFloatAsState(if (checked) 1f else 0f, tween(150), label = "interrupteur")
    Box(
        modifier.size(52.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(lerp(Onde.surface2, Onde.primary, at))
            .then(if (onChange != null) Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange) else Modifier)
            .alpha(if (enabled) 1f else 0.4f),
    ) { Box(Modifier.offset(x = (6 + 20 * at).dp, y = 6.dp).size(20.dp).background(lerp(Onde.muted, Onde.onPrimary, at), CircleShape)) }
}

/** Ligne de réglage : un titre, une explication, et à droite un interrupteur ou autre chose. */
@Composable
fun Setting(
    title: String, text: String? = null, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true,
    onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.4f).padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Icon(icon, null)
        Column(Modifier.weight(1f)) {
            Text(title)
            if (!text.isNullOrEmpty()) Text(text, color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
        }
        trailing()
    }
}

/** Réglage à interrupteur : toute la ligne le bascule. */
@Composable
fun SwitchSetting(title: String, text: String?, checked: Boolean, enabled: Boolean = true, icon: ImageVector? = null, onChange: (Boolean) -> Unit) =
    Setting(title, text, Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange), icon, enabled) { Toggle(checked, null) }

/** Curseur du site : piste de 6 dp, pastille de 16 dp. [step] arrondit la valeur. */
@Composable
fun Range(
    value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f, step: Float = 0f,
    enabled: Boolean = true, trackHeight: Dp = 6.dp, thumb: Dp = 16.dp, height: Dp = 24.dp, onDone: (() -> Unit)? = null,
) {
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    val fill = ((value - range.start) / span).coerceIn(0f, 1f)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    // Cerclé quand la télécommande ou le clavier est dessus : gauche et droite déplacent alors la valeur.
    var focused by remember { mutableStateOf(false) }
    fun at(x: Float, width: Int, pad: Float): Float {
        val raw = range.start + ((x - pad) / (width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f) * span
        return (if (step > 0f) range.start + Math.round((raw - range.start) / step) * step else raw).coerceIn(range.start, range.endInclusive)
    }
    BoxWithConstraints(
        modifier.height(height).alpha(if (enabled) 1f else 0.4f)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                if (enabled) setProgress { change(it.coerceIn(range.start, range.endInclusive)); done?.invoke(); true }
            }
            .onFocusChanged { focused = it.isFocused }.focusable(enabled)
            .onKeyEvent { event ->
                val by = when (event.key) { Key.DirectionRight -> 1; Key.DirectionLeft -> -1; else -> 0 }
                if (by != 0 && enabled && event.type == KeyEventType.KeyDown) { change((value + by * (if (step > 0f) step else span / 20)).coerceIn(range.start, range.endInclusive)); done?.invoke() }
                by != 0 && enabled
            }
            .then(if (!enabled) Modifier else Modifier.pointerInput(range, step) {
                val pad = thumb.toPx() / 2
                awaitEachGesture {
                    val down = awaitFirstDown()
                    change(at(down.position.x, size.width, pad))
                    horizontalDrag(down.id) { change(at(it.position.x, size.width, pad)); it.consume() }
                    done?.invoke()
                }
            }),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(trackHeight).clip(RoundedCornerShape(trackHeight / 2)).background(Onde.surface2)) {
            Box(Modifier.fillMaxWidth(fill).fillMaxHeight().background(Onde.primary))
        }
        Box(Modifier.offset(x = (maxWidth - thumb) * fill).size(thumb).background(Onde.primary, CircleShape).then(if (focused) Modifier.border(3.dp, Onde.text, CircleShape) else Modifier))
    }
}

/** Panneau qui monte du bas, comme les `sheet` du site. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, title: String? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Onde.surface, contentColor = Onde.text,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), dragHandle = null, tonalElevation = 0.dp, sheetMaxWidth = 520.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
            if (title != null) SheetTitle(title)
            content()
        }
    }
}

@Composable
fun SheetTitle(title: String) = Text(title, Modifier.padding(horizontal = Gutter, vertical = 8.dp), fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)

/** Ligne d'un panneau : une icône et un libellé. */
@Composable
fun SheetItem(icon: ImageVector?, label: String, modifier: Modifier = Modifier, text: String? = null, danger: Boolean = false, enabled: Boolean = true, lit: Boolean = false,
              trailing: @Composable RowScope.() -> Unit = {}, onClick: () -> Unit) {
    val color = when { danger -> Onde.danger; lit -> Onde.primary; else -> Onde.text }
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(horizontal = Gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = color)
        Column(Modifier.weight(1f)) {
            Text(label, color = color)
            if (text != null) Text(text, color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
        }
        trailing()
    }
}

/** Rangée de boutons au bas d'un panneau. */
@Composable
fun SheetButtons(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = content)

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    Sheet(onDismiss, title) {
        Field(name, { name = it }, "Nom", Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp),
            onDone = { if (name.isNotBlank()) { onConfirm(name.trim()); onDismiss() } })
        SheetButtons {
            Btn("Annuler", onDismiss, style = BtnStyle.Text)
            Btn(confirm, { onConfirm(name.trim()); onDismiss() }, enabled = name.isNotBlank())
        }
    }
}

/** Question avant un geste sans retour. */
@Composable
fun ConfirmSheet(title: String, text: String, action: String, onDismiss: () -> Unit, cancel: String = "Annuler", onConfirm: () -> Unit) {
    Sheet(onDismiss, title) {
        Text(text, Modifier.padding(horizontal = Gutter), color = Onde.muted)
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            Btn(cancel, onDismiss, style = BtnStyle.Text)
            Btn(action, { onDismiss(); onConfirm() })
        }
    }
}

/** Message bref en bas d'écran, comme les `toast` du site. */
@Composable
fun Toast(text: String, large: Boolean = false) = Text(
    text, Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).shadow(8.dp, RoundedCornerShape(10.dp)).background(Onde.text, RoundedCornerShape(10.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
    color = Onde.bg, fontSize = if (large) 20.sp else 16.sp, lineHeight = if (large) 26.sp else 22.4.sp,
)
