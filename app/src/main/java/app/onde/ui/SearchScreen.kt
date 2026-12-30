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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
        TextField(
            model.text, { editing = true; model.type(app, it) },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).leaveWithArrows(),
            interactionSource = touches,
            placeholder = { Text("Titres, artistes, albums…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (model.text.isNotEmpty()) IconButton({ model.type(app, ""); model.query = "" }) { Icon(Icons.Rounded.Close, "Effacer") }
                else IconButton(dictate) { Icon(Icons.Rounded.Mic, "Recherche vocale") }
            },
            singleLine = true, shape = CircleShape,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(model.text) }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        if (editing || model.query.isEmpty()) {
            val history = model.text.isBlank()
            LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = BottomSpace)) {
                if (history && recent.isEmpty()) item {
                    Message(Icons.Rounded.Search, "Que veux-tu écouter ?", "Une recherche peut aussi lancer une radio de titres similaires.")
                }
                items(if (history) recent else model.suggestions) { q ->
                    Row(
                        Modifier.fillMaxWidth().clickable { submit(q) }.padding(start = Gutter, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (history) Icons.Rounded.History else Icons.Rounded.Search, null, Modifier.alpha(0.66f))
                        Text(q, Modifier.weight(1f).padding(16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (history) IconButton({ app.settings.searches.value = recent - q }) { Icon(Icons.Rounded.Close, "Oublier") }
                        else IconButton({ model.type(app, q) }) { Icon(Icons.Rounded.NorthWest, "Compléter") }
                    }
                }
            }
            return@Column
        }

        val filters = remember(youtube, soundcloud, audiomack, bandcamp, hearthis) { Catalog.filters(youtube, soundcloud, audiomack, bandcamp, hearthis) }
        LaunchedEffect(filters) { if (model.filter !in filters) model.select(app, SearchFilter.Songs) }
        PillTabs(filters, model.filter, { it.label }) { model.select(app, it) }
        Spacer(Modifier.height(8.dp))
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            item {
                Surface(
                    { app.player.startRadio(model.query) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    enabled = !radioLoading, shape = CoverShape, color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (radioLoading) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                        else Icon(Icons.Rounded.Sensors, null, Modifier.size(28.dp))
                        Column(Modifier.padding(start = 16.dp)) {
                            Text("Radio « ${model.query} »", fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Lecture sans fin de titres similaires", Modifier.alpha(0.75f), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            when (val state = model.results[model.filter]) {
                null, Load.Pending -> item { Loading() }
                is Load.Failed -> item {
                    Message(Icons.Rounded.CloudOff, "Recherche impossible", state.message, "Réessayer") { model.load(app) }
                }
                is Load.Done -> {
                    val r = state.value
                    if (r.tracks.isEmpty() && r.playlists.isEmpty())
                        item { Message(Icons.Rounded.SearchOff, "Aucun résultat", "Essaie avec d'autres mots.") }
                    // Un titre lancé depuis la recherche est suivi de titres similaires.
                    items(r.tracks, { it.id }) { t ->
                        TrackRow(t, { app.player.play(listOf(t), radio = "Radio · ${t.title}") }, onMenu = { sheets.open(t) })
                    }
                    items(r.playlists, { it.url }) { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onRemote(p.url) }.padding(horizontal = Gutter, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StackedCover(p.cover, 64.dp)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(p.name, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(listOf(p.author, sourceName(p.url)).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.alpha(0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
