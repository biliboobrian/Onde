package app.onde.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Importer une playlist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    link, { link = it; error = null }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text("Lien Deezer, Spotify, YouTube, SoundCloud ou Audiomack") }, singleLine = true, isError = error != null,
                )
                error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                Text(
                    "La playlist doit être publique. Spotify ne donne que les 100 premiers titres.",
                    Modifier.padding(top = 8.dp).alpha(0.66f), style = MaterialTheme.typography.bodyMedium,
                )
                FilledTonalButton({ picker.launch(arrayOf("*/*")) }, Modifier.padding(top = 16.dp), enabled = !busy) {
                    Icon(Icons.Rounded.UploadFile, null); Text("Choisir un fichier CSV", Modifier.padding(start = 8.dp))
                }
                Text(
                    "Pour les autres services, les listes privées ou plus longues : exporte-les en CSV avec Exportify ou TuneMyMusic.",
                    Modifier.padding(top = 4.dp).alpha(0.66f), style = MaterialTheme.typography.bodyMedium,
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
            }
        },
        confirmButton = { Button({ load { listOf(app.imports.fromLink(link)) } }, enabled = !busy && link.isNotBlank()) { Text("Importer") } },
        dismissButton = { TextButton(close) { Text("Annuler") } },
    )
}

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
    if (left > 0) Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
        Text("Import en cours : ${titles(left)} à chercher", style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    }
    if (missing.isNotEmpty()) TextButton({ open = true }, Modifier.padding(horizontal = 12.dp)) {
        Text(if (missing.size > 1) "${missing.size} titres introuvables" else "1 titre introuvable")
    }
    if (open && missing.isNotEmpty()) AlertDialog(
        { open = false },
        title = { Text("Titres introuvables") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Aucune version assez proche sur YouTube. Tu peux les chercher à la main.", Modifier.padding(bottom = 12.dp).alpha(0.66f))
                missing.forEach { Text("• ${SongRef(it.title, it.artist, 0).label()}", Modifier.padding(vertical = 2.dp)) }
            }
        },
        confirmButton = {
            TextButton({ open = false; app.scope.launch { app.library.retryMissing(playlistId); ImportWorker.start(app) } }) { Text("Réessayer") }
        },
        dismissButton = { TextButton({ open = false; app.scope.launch { app.library.forgetMissing(playlistId) } }) { Text("Oublier") } },
    )
}

private fun SongRef.label() = listOf(title, artist).filter { it.isNotEmpty() }.joinToString(" · ")
