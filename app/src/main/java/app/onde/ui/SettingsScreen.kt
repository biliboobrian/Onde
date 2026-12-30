package app.onde.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.BuildConfig
import app.onde.data.Backup
import app.onde.data.Pref
import app.onde.data.ThemeMode
import app.onde.data.UpdateState
import app.onde.playback.EqPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private fun size(mb: Long) = if (mb >= 1024) "%.1f Go".format(mb / 1024f) else "$mb Mo"

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val s = app.settings
    val sheets = LocalSheets.current
    val scope = rememberCoroutineScope()
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val blocked by remember { app.library.blocked() }.collectAsStateWithLifecycle(emptyList())
    val limit by s.cacheLimitMb.flow.collectAsStateWithLifecycle()
    val auto = (cache.bytes - cache.pinnedBytes) / (1024 * 1024)
    val tv = LocalLayout.current.tv
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item { ScreenTitle("Réglages", onBack) }

        item { Section("Fournisseurs") }
        item { Provider("YouTube", "Titres, clips, albums et playlists", s.youtube, s.soundcloud, s.audiomack, s.bandcamp, s.hearthis) }
        item { Provider("SoundCloud", "Remix, sets et artistes indépendants", s.soundcloud, s.youtube, s.audiomack, s.bandcamp, s.hearthis) }
        item { Provider("Audiomack", "Afrobeats, hip-hop et mixtapes", s.audiomack, s.youtube, s.soundcloud, s.bandcamp, s.hearthis) }
        item { Provider("Bandcamp", "Albums d'artistes et de labels indépendants", s.bandcamp, s.youtube, s.soundcloud, s.audiomack, s.hearthis) }
        item { Provider("hearthis.at", "Sets de DJ, remix et artistes indépendants", s.hearthis, s.youtube, s.soundcloud, s.audiomack, s.bandcamp) }

        item { Section("Cache et trajets sans réseau") }
        item {
            Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
                Text("${titles(cache.complete.size)} lisibles sans réseau", fontSize = 16.sp)
                LinearProgressIndicator({ (auto.toFloat() / limit).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 10.dp))
                Text(
                    "Cache automatique : ${size(auto)} sur ${size(limit.toLong())}\nTitres gardés hors-ligne : ${size(cache.pinnedBytes / (1024 * 1024))}",
                    Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item { Choice("Taille du cache automatique", "Les titres les plus anciens sont remplacés", s.cacheLimitMb, listOf(512, 1024, 2048, 5120, 10240)) { size(it.toLong()) } }
        item { Choice("Titres préchargés", "Téléchargés à l'avance pendant l'écoute", s.prefetchCount, listOf(0, 3, 5, 10, 20, 30)) { if (it == 0) "Aucun" else "$it" } }
        item { Toggle("Précharger en données mobiles", "Indispensable en voiture ; environ 4 Mo par titre", s.prefetchOnMobile) }
        item { Toggle("Continuer avec le cache", "Sans réseau, passe aux titres disponibles au lieu de s'arrêter", s.offlineFallback) }
        item { Toggle("Garder les favoris hors-ligne", "Télécharge automatiquement tous tes favoris", s.keepLikedOffline) }
        item { Toggle("Mix du jour", "2 h de musique d'après tes écoutes, téléchargées chaque nuit en Wi-Fi et en charge (environ 150 Mo, remplacés chaque jour)", s.dailyMix) }
        item {
            TextButton({ scope.launch { app.cache.clear(app.player.state.value.track?.id); app.messages.emit("Cache vidé, titres hors-ligne conservés") } },
                Modifier.padding(horizontal = 12.dp)) { Text("Vider le cache automatique") }
        }

        item { Section("Lecture") }
        item { Toggle("Enchaîner avec des titres similaires", "Quand la file d'attente se termine", s.autoplay) }
        item { Toggle("Fondu entre les titres", "La fin d'un titre se mêle au début du suivant pendant 6 secondes", s.crossfade) }
        item { Toggle("Volume homogène", "Tous les titres sonnent au même niveau ; monte un peu le son général", s.evenVolume) }
        item {
            val on by s.equalizer.flow.collectAsStateWithLifecycle()
            val gains by s.eqGains.flow.collectAsStateWithLifecycle()
            Labels("Égaliseur", if (!on) "Désactivé" else EqPreset.entries.find { it.gains == gains }?.label ?: "Personnalisé",
                Modifier.fillMaxWidth().clickable { sheets.equalizer = true }.padding(horizontal = Gutter, vertical = 10.dp))
        }
        item { Toggle("Haute qualité", "Environ 160 kbit/s au lieu de 70 ; s'applique aux nouveaux titres", s.highQuality) }

        item { Section("Apparence") }
        item { Choice("Thème", null, s.theme, ThemeMode.entries) { it.label } }
        item { Toggle("Noir pur", "Pour les écrans AMOLED, en thème sombre", s.amoled) }
        item { Toggle("Couleurs de la pochette", "Teinte toute l'app selon le titre en cours", s.coverColors) }

        item { Section("Mises à jour") }
        item { Updates() }
        item { Toggle("Vérifier automatiquement", "À chaque ouverture de l'app, avec le résumé des nouveautés", s.autoUpdate) }

        if (blocked.isNotEmpty()) {
            item { Section("Titres et artistes écartés des radios") }
            items(blocked, { it.key }) { b ->
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(b.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ scope.launch { app.library.unblock(b.key) } }) { Text("Rétablir") }
                }
            }
        }

        item { Section("Données") }
        // Une télévision n'a pas de sélecteur de fichiers.
        if (!tv) {
            item { BackupButtons() }
            item { AutoBackupRow() }
        }
        item {
            TextButton({ scope.launch { app.library.clearHistory(); s.searches.value = emptyList(); app.messages.emit("Historique effacé") } },
                Modifier.padding(horizontal = 12.dp)) { Text("Effacer l'historique") }
        }
    }
}

@Composable
private fun BackupButtons() {
    val app = LocalApp.current
    val resolver = LocalContext.current.contentResolver
    // Tout tourne dans la portée de l'app : quitter l'écran n'interrompt pas l'opération.
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) app.scope.launch(Dispatchers.IO) {
            val done = runCatching {
                val text = Backup(app.library, app.settings.mixId.value).export()
                resolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            }
            app.messages.emit(if (done.isSuccess) "Bibliothèque exportée" else "Export impossible")
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch(Dispatchers.IO) {
            val result = runCatching { Backup(app.library, app.settings.mixId.value).import(resolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) }
            app.messages.emit(result.fold({ "Importé : ${it.playlists} playlists et ${it.liked} favoris" }, { "Ce fichier n'est pas une sauvegarde d'Onde valide" }))
        }
    }
    Labels("Sauvegarde", "Playlists, favoris et titres écartés, dans un fichier", Modifier.padding(horizontal = Gutter, vertical = 8.dp))
    Row(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ export.launch("onde-sauvegarde.json") }) { Text("Exporter") }
        FilledTonalButton({ import.launch(arrayOf("*/*")) }) { Text("Importer") }
    }
}

@Composable
private fun AutoBackupRow() {
    val app = LocalApp.current
    val folder by app.settings.backupFolder.flow.collectAsStateWithLifecycle()
    val at by app.settings.backupAt.flow.collectAsStateWithLifecycle()
    val failed by app.settings.backupFailed.flow.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch { app.autoBackup.choose(uri) }
    }
    val status = when {
        folder.isEmpty() -> "Choisis un dossier : une copie par semaine, les 4 dernières sont gardées"
        failed -> "Dossier inaccessible, touche pour en choisir un autre"
        else -> "Chaque semaine dans « ${Uri.decode(folder).substringAfterLast(':').ifEmpty { "stockage" }} »" +
            if (at > 0) ", dernière le ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))}" else ""
    }
    Row(Modifier.fillMaxWidth().clickable { pick.launch(null) }.padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Labels("Sauvegarde automatique", status, Modifier.weight(1f).padding(end = 16.dp))
        Switch(folder.isNotEmpty(), { on -> if (on) pick.launch(null) else app.autoBackup.disable() })
    }
}

@Composable
private fun Updates() {
    val updater = LocalApp.current.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val status = when (val u = state) {
        UpdateState.Idle -> "Touche pour chercher une nouvelle version"
        UpdateState.Checking -> "Recherche en cours…"
        UpdateState.UpToDate -> "L'app est à jour"
        is UpdateState.Available -> "Version ${u.release.version} disponible"
        is UpdateState.Downloading -> "Téléchargement : ${(u.progress * 100).toInt()} %"
        is UpdateState.Ready -> "Version ${u.release.version} prête à installer"
        is UpdateState.Failed -> u.message
    }
    val open = {
        val u = state
        if (u is UpdateState.Available || u is UpdateState.Downloading || u is UpdateState.Ready || (u is UpdateState.Failed && u.release != null))
            updater.prompt.value = true
        else updater.check()
    }
    Labels("Onde ${BuildConfig.VERSION_NAME}", status, Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = Gutter, vertical = 10.dp))
}

@Composable
private fun Section(title: String) = Text(
    title, Modifier.padding(start = Gutter, top = 24.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
)

@Composable
private fun Labels(title: String, subtitle: String?, modifier: Modifier) = Column(modifier) {
    Text(title, fontSize = 16.sp)
    if (subtitle != null) Text(subtitle, Modifier.alpha(0.66f), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Toggle(title: String, subtitle: String, pref: Pref<Boolean>) {
    val on by pref.flow.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().clickable { pref.value = !on }.padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Labels(title, subtitle, Modifier.weight(1f).padding(end = 16.dp))
        Switch(on, null)
    }
}

/** Fournisseur de musique. Le dernier actif ne peut pas être désactivé. */
@Composable
private fun Provider(title: String, subtitle: String, pref: Pref<Boolean>, vararg others: Pref<Boolean>) {
    val app = LocalApp.current
    val on by pref.flow.collectAsStateWithLifecycle()
    val toggle: () -> Unit = {
        if (on && others.none { it.value }) app.messages.tryEmit("Il faut garder au moins un fournisseur") else pref.value = !on
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Labels(title, subtitle, Modifier.weight(1f).padding(end = 16.dp))
        Switch(on, null)
    }
}

@Composable
private fun <T> Choice(title: String, subtitle: String?, pref: Pref<T>, options: List<T>, label: (T) -> String) {
    val value by pref.flow.collectAsStateWithLifecycle()
    Labels(title, subtitle, Modifier.padding(horizontal = Gutter, vertical = 8.dp))
    PillTabs(options, value, label) { pref.value = it }
    Spacer(Modifier.height(8.dp))
}
