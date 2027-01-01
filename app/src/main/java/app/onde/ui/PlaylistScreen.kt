package app.onde.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.RemotePlaylist
import app.onde.data.Track
import app.onde.data.TrackSort
import app.onde.data.errorText
import app.onde.data.matches
import app.onde.data.searchWords
import app.onde.data.sortedBy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** En-tête d'une playlist : la pochette à gauche ; à droite deux lignes de texte, puis les boutons. */
@Composable
private fun Header(cover: String?, icon: ImageVector, lines: @Composable ColumnScope.() -> Unit, buttons: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = Gutter, top = 8.dp, bottom = 16.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(cover, Modifier.size(132.dp), icon, fullSize = true)
        Column(Modifier.weight(1f)) {
            lines()
            Row(
                Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()).padding(end = Gutter),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons,
            )
        }
    }
}

@Composable
private fun Small(text: String, primary: Boolean = false) = Text(text, color = if (primary) Onde.primary else Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)

@Composable
fun PlaylistScreen(id: Long, onBack: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val playlist by remember(id) { app.library.playlist(id) }.collectAsStateWithLifecycle(null)
    val stored by remember(id) { app.library.playlistTracks(id) }.collectAsStateWithLifecycle(null)
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val mixId by app.settings.mixId.flow.collectAsStateWithLifecycle()
    // Copie locale pour que le déplacement soit immédiat.
    var tracks by remember(stored) { mutableStateOf(stored.orEmpty()) }
    val wanted by remember(id) { app.library.wanted(id) }.collectAsStateWithLifecycle(emptyList())
    val searching = wanted.count { !it.missing }
    var filter by rememberSaveable(id) { mutableStateOf("") }
    var sort by rememberSaveable(id) { mutableStateOf(TrackSort.Default) }
    var arranging by rememberSaveable(id) { mutableStateOf(false) }
    val sorted = remember(tracks, sort) { tracks.sortedBy(sort) }
    val shown = remember(sorted, filter) { searchWords(filter).let { words -> if (words.isEmpty()) sorted else sorted.filter { it.matches(words) } } }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    fun shift(i: Int, by: Int) {
        tracks = tracks.toMutableList().apply { add(i + by, removeAt(i)) }
        val order = tracks.map { it.id }
        app.scope.launch { app.library.reorder(id, order) }
    }
    val p = playlist
    Column {
        ScreenTitle(p?.name.orEmpty(), onBack) {
            if (p != null) {
                IconBtn(OndeIcons.edit, "Renommer", { renaming = true })
                IconBtn(OndeIcons.trash, "Supprimer la playlist", { deleting = true })
            }
        }
        if (p == null || stored == null) return@Column Loading()
        val isMix = id == mixId
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            item(key = "header") {
                Header(tracks.firstOrNull()?.cover, if (isMix) OndeIcons.sparkle else OndeIcons.queue, {
                    Small(if (isMix) "Renouvelé chaque nuit d'après tes écoutes" else "Playlist")
                    Text(countLabel(tracks), color = Onde.muted)
                    if (p.offline) Small("Hors-ligne : ${tracks.count { it.id in cache.complete }} / ${tracks.size} sur cet appareil", primary = true)
                }) {
                    Btn("Lire", { app.player.play(shown) }, icon = OndeIcons.play, enabled = tracks.isNotEmpty())
                    IconBtn(OndeIcons.shuffle, "Lecture aléatoire", { app.player.play(shown, shuffle = true) }, tonal = true, enabled = tracks.isNotEmpty())
                    IconBtn(
                        if (p.offline) OndeIcons.downloaded else OndeIcons.download, if (p.offline) "Ne plus garder hors-ligne" else "Garder hors-ligne",
                        { app.scope.launch { app.library.setPlaylistOffline(id, !p.offline) } }, tonal = true, lit = p.offline,
                    )
                    IconBtn(OndeIcons.queue, "Ajouter à la file d'attente", { app.player.enqueue(shown) }, tonal = true, enabled = tracks.isNotEmpty())
                }
                ImportStatus(id)
                if (tracks.size > 1) Row(
                    Modifier.padding(start = Gutter, end = Gutter, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterField(filter, "Filtrer", Modifier.weight(1f)) { if (!arranging) filter = it }
                    Picker(TrackSort.entries, sort, { if (it == TrackSort.Default) "Ordre de la playlist" else it.label }, description = "Tri") { if (!arranging) sort = it }
                    IconBtn(OndeIcons.sort, "Réorganiser", { arranging = !arranging }, tonal = arranging, enabled = sort == TrackSort.Default && filter.isBlank())
                }
            }
            itemsIndexed(shown, { _, t -> t.id }) { i, t ->
                if (arranging) TrackRow(t, { app.player.play(shown, i) }, Modifier.animateItem()) {
                    IconBtn(OndeIcons.up, "Monter", { shift(i, -1) }, enabled = i > 0)
                    IconBtn(OndeIcons.down, "Descendre", { shift(i, 1) }, enabled = i < shown.size - 1)
                }
                else TrackRow(t, { app.player.play(shown, i) }, onMenu = { sheets.open(t, id) })
            }
            if (shown.isEmpty()) item {
                Message(null, "", when {
                    filter.isNotBlank() -> "Aucun titre ne correspond."
                    searching > 0 -> "Les premiers titres arrivent…"
                    else -> "Cette playlist est vide : ajoute des titres depuis leur menu."
                })
            }
        }
    }
    if (renaming && p != null) NameDialog("Renommer la playlist", p.name, "Renommer", { renaming = false }) { app.scope.launch { app.library.rename(id, it) } }
    if (deleting && p != null) ConfirmSheet(
        "Supprimer « ${p.name} » ?", "Les titres restent disponibles dans tes autres playlists et tes favoris.", "Supprimer", { deleting = false },
    ) { onBack(); app.scope.launch { app.library.deletePlaylist(id) } }
}

/** Album ou playlist d'un fournisseur, enregistrable dans la bibliothèque. */
@Composable
fun RemotePlaylistScreen(url: String, onBack: () -> Unit, onSaved: (Long) -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<Load<Pair<RemotePlaylist, List<Track>>>>(Load.Pending, url, attempt) {
        value = Load.Pending
        value = try { Load.Done(app.catalog.playlist(url)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Failed(errorText(e)) }
    }
    Column {
        ScreenTitle((state as? Load.Done)?.value?.first?.name.orEmpty(), onBack)
        when (val s = state) {
            Load.Pending -> Loading()
            is Load.Failed -> Message(OndeIcons.offline, "Chargement impossible", s.message, "Réessayer") { attempt++ }
            is Load.Done -> {
                val (info, tracks) = s.value
                LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                    item {
                        Header(info.cover.ifEmpty { tracks.firstOrNull()?.cover }, OndeIcons.queue, {
                            if (info.author.isNotEmpty()) Text(info.author)
                            Text(countLabel(tracks), color = Onde.muted)
                        }) {
                            Btn("Lire", { app.player.play(tracks) }, icon = OndeIcons.play, enabled = tracks.isNotEmpty())
                            IconBtn(OndeIcons.shuffle, "Lecture aléatoire", { app.player.play(tracks, shuffle = true) }, tonal = true, enabled = tracks.isNotEmpty())
                            Btn("Enregistrer", {
                                scope.launch {
                                    val id = app.library.createPlaylist(info.name, tracks)
                                    app.messages.emit("« ${info.name} » enregistrée")
                                    onSaved(id)
                                }
                            }, style = BtnStyle.Tonal, icon = OndeIcons.add, enabled = tracks.isNotEmpty())
                        }
                    }
                    itemsIndexed(tracks, { _, t -> t.id }) { i, t -> TrackRow(t, { app.player.play(tracks, i) }, onMenu = { sheets.open(t) }) }
                }
            }
        }
    }
}
