package app.onde.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.onde.OndeApp
import app.onde.data.Catalog
import app.onde.data.SearchFilter
import app.onde.data.SearchResults
import app.onde.data.errorText
import app.onde.data.sourceName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface Load<out T> {
    data object Pending : Load<Nothing>
    data class Failed(val message: String) : Load<Nothing>
    data class Done<T>(val value: T) : Load<T>
}

class SearchModel : ViewModel() {
    var text by mutableStateOf("")
    var query by mutableStateOf("")
    var filter by mutableStateOf(SearchFilter.Songs)
    var suggestions by mutableStateOf<List<String>>(emptyList())
    val results = mutableStateMapOf<SearchFilter, Load<SearchResults>>()
    private var suggestJob: Job? = null
    private var searchJob: Job? = null

    fun type(app: OndeApp, value: String) {
        text = value
        suggestJob?.cancel()
        if (value.isBlank()) { suggestions = emptyList(); return }
        suggestJob = viewModelScope.launch {
            delay(250)
            suggestions = try { app.catalog.suggestions(value) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        }
    }

    fun submit(app: OndeApp, value: String) {
        if (value.isBlank()) return
        suggestJob?.cancel()
        text = value.trim(); query = text; suggestions = emptyList()
        app.settings.addSearch(query)
        results.clear()
        load(app)
    }

    fun select(app: OndeApp, f: SearchFilter) { filter = f; if (results[f] !is Load.Done) load(app) }

    fun load(app: OndeApp) {
        val f = filter
        searchJob?.cancel()
        results[f] = Load.Pending
        searchJob = viewModelScope.launch {
            results[f] = try { Load.Done(app.catalog.search(query, f)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Load.Failed(errorText(e)) }
        }
    }
}

@Composable
fun SearchScreen(onRemote: (String) -> Unit, model: SearchModel = viewModel()) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Distinct du focus, que le système peut rendre au champ juste après la validation.
    var editing by remember { mutableStateOf(false) }
    val touches = remember { MutableInteractionSource() }
    LaunchedEffect(touches) { touches.interactions.collect { if (it is PressInteraction.Release) editing = true } }
    val recent by app.settings.searches.flow.collectAsStateWithLifecycle()
    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    val youtube by app.settings.youtube.flow.collectAsStateWithLifecycle()
    val audiomack by app.settings.audiomack.flow.collectAsStateWithLifecycle()
    val soundcloud by app.settings.soundcloud.flow.collectAsStateWithLifecycle()
    val bandcamp by app.settings.bandcamp.flow.collectAsStateWithLifecycle()
    val hearthis by app.settings.hearthis.flow.collectAsStateWithLifecycle()
    val tv = LocalLayout.current.tv
    // À la télécommande, la sélection reste sur le champ : l'effacer la ferait sauter ailleurs.
    val stopEditing = { editing = false; keyboard?.hide(); if (!tv) focus.clearFocus() }
    val submit = { q: String -> if (q.isNotBlank()) { stopEditing(); model.submit(app, q) } }
    BackHandler(editing) { stopEditing() }
    // Dicter lance la recherche directement : plus rapide que le clavier, surtout à la télécommande.
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(submit)
    }
    val dictate = {
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Que veux-tu écouter ?")
        try { voice.launch(ask) } catch (_: ActivityNotFoundException) { app.messages.tryEmit("Recherche vocale indisponible sur cet appareil") }
        Unit
    }

    Column(Modifier.statusBarsPadding()) {
        Row(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(
                model.text, { editing = true; model.type(app, it) }, "Titre, artiste, album ou lien de playlist", Modifier.weight(1f),
                keyboard = KeyboardOptions(imeAction = ImeAction.Search), onDone = { submit(model.text) }, interaction = touches,
                trailing = if (model.text.isEmpty()) null else ({ IconBtn(OndeIcons.close, "Effacer", { model.type(app, ""); model.query = "" }, iconSize = 20.dp) }),
            )
            IconBtn(OndeIcons.mic, "Dicter la recherche", dictate, tonal = true)
        }
        if (editing && model.text.isNotBlank() && model.suggestions.isNotEmpty()) {
            LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = BottomSpace)) {
                items(model.suggestions) { q ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { submit(q) }.padding(horizontal = Gutter, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Icon(OndeIcons.search, null, Modifier.size(20.dp))
                        Text(q, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            return@Column
        }

        val filters = remember(youtube, soundcloud, audiomack, bandcamp, hearthis) { Catalog.filters(youtube, soundcloud, audiomack, bandcamp, hearthis) }
        LaunchedEffect(filters) { if (model.filter !in filters) model.select(app, SearchFilter.Songs) }
        PillTabs(filters, model.filter, { it.label }) { model.filter = it; if (model.query.isNotEmpty()) model.select(app, it) }
        val state = if (model.query.isEmpty()) null else model.results[model.filter]
        // Toujours présente, pour que rien ne bouge quand la recherche démarre.
        Box(Modifier.fillMaxWidth().padding(horizontal = Gutter).height(4.dp)) {
            if (model.query.isNotEmpty() && (state == null || state == Load.Pending))
                LinearProgressIndicator(Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp)), color = Onde.primary, trackColor = Onde.surface2)
        }
        val columns = ((LocalLayout.current.width - Gutter * 2 + 8.dp) / 158.dp).toInt().coerceAtLeast(2)
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            if (model.query.isEmpty()) {
                if (recent.isEmpty()) item { Message(OndeIcons.search, "", "Cherche chez tous tes fournisseurs à la fois.") }
                else item {
                    ShelfHeader("Recherches récentes", action = "Effacer", onMore = { app.settings.searches.value = emptyList() })
                    Chips { recent.forEach { q -> Pill(q) { submit(q) } } }
                }
                return@LazyColumn
            }
            item {
                Card(accent = true, enabled = !radioLoading, onClick = { app.player.startRadio(model.query) }) {
                    if (radioLoading) Spinner(track = Onde.bg) else Icon(OndeIcons.radio, null)
                    Text("Lancer une radio « ${model.query} »", Modifier.weight(1f))
                }
            }
            when (state) {
                null, Load.Pending -> {}
                is Load.Failed -> item { Message(OndeIcons.offline, "Recherche impossible", state.message, "Réessayer") { model.load(app) } }
                is Load.Done -> {
                    val r = state.value
                    // L'artiste que la recherche nomme, s'il signe l'un des premiers titres trouvés.
                    val wanted = model.query.trim().lowercase()
                    val artist = r.tracks.take(8).find { it.artist.removeSuffix(" - Topic").trim().lowercase() == wanted }
                    if (artist != null) item {
                        val name = artist.artist.removeSuffix(" - Topic")
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { sheets.openArtist(name) }.padding(start = Gutter, end = 12.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Cover(artist.cover, Modifier.size(56.dp), OndeIcons.person, shape = CircleShape)
                            Column(Modifier.weight(1f)) {
                                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Artiste · titres et albums", color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
                            }
                            Icon(OndeIcons.right, null, Modifier.size(20.dp))
                        }
                    }
                    items(r.playlists.chunked(columns)) { row ->
                        Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { p ->
                                MediaCard(p.name, listOf(p.author, sourceName(p.url)).filter { it.isNotEmpty() }.joinToString(" · "), p.cover, { onRemote(p.url) },
                                    modifier = Modifier.weight(1f), fill = true, icon = OndeIcons.queue)
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    // Un titre lancé depuis la recherche est suivi de titres similaires.
                    items(r.tracks, { it.id }) { t ->
                        TrackRow(t, { app.player.play(listOf(t), radio = "Radio · ${t.title}") }, onMenu = { sheets.open(t) })
                    }
                    if (r.tracks.isEmpty() && r.playlists.isEmpty()) item { Message(null, "", "Rien trouvé pour « ${model.query} ».") }
                }
            }
        }
    }
}
