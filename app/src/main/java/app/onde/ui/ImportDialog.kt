package app.onde.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.OndeApp
import app.onde.data.ImportException
import app.onde.data.ImportedList
import app.onde.data.SongRef
import app.onde.data.csvLists
import app.onde.playback.ImportWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Import d'une playlist depuis un lien ou un fichier. S'ouvre depuis la bibliothèque ou le menu Partager d'une autre app. */
@Composable
fun ImportDialog(onImported: (Long) -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val request by app.importRequest.collectAsStateWithLifecycle()
    val initial = request ?: return
    val scope = rememberCoroutineScope()
    var link by remember(initial) { mutableStateOf(initial) }
    var error by remember(initial) { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val busy = job != null
    val close = { job?.cancel(); job = null; app.importRequest.value = null }

    fun load(read: suspend () -> List<ImportedList>) {
        error = null
        job = scope.launch {
            try {
                val lists = read()
                val id = app.saveImport(lists)
                app.importRequest.value = null
                onImported(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                error = e.message
            } catch (_: Exception) {
                error = "Lecture impossible. Vérifie le lien, ta connexion, et que la playlist est publique."
            } finally {
                job = null
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) load {
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringBeforeLast('.')?.replace('_', ' ') ?: "Playlist importée"
                csvLists(resolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }, name)
            }
        }
    }

    Sheet(close, "Importer une playlist") {
        Column(Modifier.padding(horizontal = Gutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Small("Colle le lien d'une playlist ou d'un album (Deezer, Spotify, YouTube, SoundCloud, Audiomack, Bandcamp ou hearthis.at) : Onde retrouve chaque titre chez tes fournisseurs. " +
                "La playlist doit être publique ; Spotify ne donne que les 100 premiers titres.")
            Field(link, { link = it; error = null }, "https://…", Modifier.fillMaxWidth(), enabled = !busy, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
            error?.let { Text(it, color = Onde.danger, fontSize = 14.sp, lineHeight = 19.6.sp) }
            Btn(if (busy) "Lecture de la liste…" else "Importer ce lien", { load { listOf(app.imports.fromLink(link)) } }, Modifier.fillMaxWidth(), enabled = !busy && link.isNotBlank())
            Small("Ou choisis un fichier CSV exporté d'un autre service (une ligne par titre), par exemple avec Exportify ou TuneMyMusic.", Modifier.padding(top = 8.dp))
            Btn("Choisir un fichier CSV", { picker.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), BtnStyle.Tonal, OndeIcons.share, enabled = !busy)
        }
    }
}

@Composable
private fun Small(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)

/** Crée les playlists et lance la recherche des titres. Renvoie la première. */
private suspend fun OndeApp.saveImport(lists: List<ImportedList>): Long {
    val ids = lists.map { list -> library.createImported(list.name, list.tracks, list.songs) }
    val songs = lists.sumOf { it.songs.size }
    if (songs > 0) ImportWorker.start(this)
    messages.tryEmit(
        when {
            lists.any { it.truncated } -> "Import lancé. Spotify limite aux 100 premiers titres."
            lists.size > 1 -> "${lists.size} playlists créées, ${titles(songs)} à chercher"
            songs > 0 -> "Import lancé : ${titles(songs)} à chercher"
            else -> "« ${lists.first().name} » importée"
        }
    )
    return ids.first()
}

/** Avancement de l'import d'une playlist, et titres qui n'ont pas été trouvés. */
@Composable
fun ImportStatus(playlistId: Long) {
    val app = LocalApp.current
    val wanted by remember(playlistId) { app.library.wanted(playlistId) }.collectAsStateWithLifecycle(emptyList())
    var open by remember { mutableStateOf(false) }
    val left = wanted.count { !it.missing }
    val missing = wanted.filter { it.missing }
    if (left > 0) Card { Spinner(track = Onde.bg); Text("Encore ${titles(left)} à retrouver : la playlist se complète toute seule.", Modifier.weight(1f)) }
    if (missing.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).clip(CoverShape).background(Onde.surface2).clickable { open = !open }.padding(16.dp)) {
        Text(if (missing.size > 1) "${missing.size} titres introuvables" else "1 titre introuvable")
        if (open) {
            missing.forEach { Small(it.let { w -> SongRef(w.title, w.artist, 0).label() }, Modifier.padding(top = 6.dp)) }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Btn("Réessayer", { open = false; app.scope.launch { app.library.retryMissing(playlistId); ImportWorker.start(app) } }, style = BtnStyle.Tonal)
                Btn("Oublier", { open = false; app.scope.launch { app.library.forgetMissing(playlistId) } }, style = BtnStyle.Text)
            }
        }
    }
}

private fun SongRef.label() = listOf(title, artist).filter { it.isNotEmpty() }.joinToString(" · ")
