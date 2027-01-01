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

private fun size(mb: Long) = if (mb >= 1024) "%.1f Go".format(mb / 1024f).replace(",0 ", " ").replace(".0 ", " ").replace('.', ',') else "$mb Mo"

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val s = app.settings
    val sheets = LocalSheets.current
    val scope = rememberCoroutineScope()
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val blocked by remember { app.library.blocked() }.collectAsStateWithLifecycle(emptyList())
    val account by app.account.state.collectAsStateWithLifecycle()
    var signing by remember { mutableStateOf(false) }
    if (signing) AccountDialog { signing = false }
    val tv = LocalLayout.current.tv
    val mb = 1024 * 1024
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item { ScreenTitle("Réglages", onBack) }

        item { Label("Compte") }
        item {
            Setting(account?.name ?: "Aucun compte", if (account == null) "Connecte l'app à ton compte Onde pour retrouver ta bibliothèque partout" else account?.server, icon = OndeIcons.person) {
                Btn(if (account == null) "Se connecter" else "Gérer", { signing = true }, style = BtnStyle.Text)
            }
        }

        item { Label("Fournisseurs") }
        item { Provider("YouTube Music", s.youtube, s.soundcloud, s.audiomack, s.bandcamp, s.hearthis) }
        item { Provider("SoundCloud", s.soundcloud, s.youtube, s.audiomack, s.bandcamp, s.hearthis) }
        item { Provider("Audiomack", s.audiomack, s.youtube, s.soundcloud, s.bandcamp, s.hearthis) }
        item { Provider("Bandcamp", s.bandcamp, s.youtube, s.soundcloud, s.audiomack, s.hearthis) }
        item { Provider("hearthis.at", s.hearthis, s.youtube, s.soundcloud, s.audiomack, s.bandcamp) }

        item { Label("Lecture") }
        item { Toggle("Lecture automatique", "Quand la file se termine, elle continue avec des titres similaires", s.autoplay) }
        item { Toggle("Fondu enchaîné", "Les titres s'enchaînent sans silence", s.crossfade) }
        item { Toggle("Volume homogène", "Ramène tous les titres au même niveau sonore", s.evenVolume) }
        item {
            val on by s.equalizer.flow.collectAsStateWithLifecycle()
            SheetItem(OndeIcons.eq, "Égaliseur", text = if (on) "Activé" else "Désactivé") { sheets.equalizer = true }
        }
        item { Toggle("Mix du jour", "Une playlist renouvelée chaque nuit d'après tes écoutes", s.dailyMix) }
        item { Toggle("Haute qualité", "Environ 160 kbit/s au lieu de 70 ; s'applique aux nouveaux titres", s.highQuality) }

        item { Label("Hors-ligne et cache de cet appareil") }
        item { Toggle("Garder les favoris hors-ligne", "Chaque favori se télécharge sur tes appareils", s.keepLikedOffline) }
        item { Toggle("Sans réseau, passer aux titres disponibles", "La lecture saute ce qui n'est pas sur l'appareil au lieu de s'arrêter", s.offlineFallback) }
        item { Toggle("Précharger en données mobiles", "Indispensable en voiture ; environ 4 Mo par titre", s.prefetchOnMobile) }
        item { Choice("Taille du cache", "Quand il est plein, les titres écoutés il y a le plus longtemps partent en premier", s.cacheLimitMb, listOf(512, 1024, 2048, 5120, 10240)) { size(it.toLong()) } }
        item { Choice("Titres préchargés", "Nombre de titres à venir téléchargés d'avance", s.prefetchCount, listOf(0, 3, 5, 10, 20, 30)) { "$it" } }
        item {
            Setting("${size(cache.bytes / mb)} sur cet appareil", "dont ${size(cache.pinnedBytes / mb)} gardés hors-ligne · ${titles(cache.complete.size)} lisibles sans réseau") {
                Btn("Vider", { scope.launch { app.cache.clear(app.player.state.value.track?.id); app.messages.emit("Cache vidé : les titres hors-ligne sont restés") } }, style = BtnStyle.Text)
            }
        }

        item { Label("Apparence") }
        item { Choice("Thème", null, s.theme, ThemeMode.entries) { it.label } }
        item { Toggle("Noir profond", "Fond entièrement noir avec le thème sombre", s.amoled) }
        item { Toggle("Couleurs de la pochette", "L'interface prend la teinte du titre en cours", s.coverColors) }

        item { Label("Titres et artistes écartés des radios") }
        if (blocked.isEmpty()) item {
            Text("Aucun. « Ne plus proposer », dans le menu d'un titre, l'ajoute ici.", Modifier.padding(horizontal = Gutter), color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp)
        }
        items(blocked, { it.key }) { b ->
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(b.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Btn("Rétablir", { scope.launch { app.library.unblock(b.key) } }, style = BtnStyle.Text)
            }
        }

        item { Label("Données") }
        // Une télévision n'a pas de sélecteur de fichiers.
        if (!tv) {
            item { BackupButtons() }
            item { AutoBackupRow() }
        }
        item { SheetItem(OndeIcons.link, "Importer une playlist (lien ou CSV)") { app.importRequest.value = "" } }
        item { SheetItem(OndeIcons.trash, "Effacer l'historique d'écoute") { scope.launch { app.library.clearHistory(); s.searches.value = emptyList(); app.messages.emit("Historique effacé") } } }

        item { Label("À propos") }
        item { Updates() }
        item { Toggle("Vérifier les mises à jour", "À chaque ouverture de l'app, avec le résumé des nouveautés", s.autoUpdate) }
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
    SheetItem(OndeIcons.download, "Exporter une sauvegarde", text = "Favoris, playlists et titres écartés, au même format que le site") { export.launch("onde-sauvegarde.json") }
    SheetItem(OndeIcons.share, "Restaurer une sauvegarde", text = "Ajoute son contenu à ta bibliothèque") { import.launch(arrayOf("*/*")) }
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
    SwitchSetting("Sauvegarde automatique", status, folder.isNotEmpty()) { on -> if (on) pick.launch(null) else app.autoBackup.disable() }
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
    SheetItem(OndeIcons.note, "Onde ${BuildConfig.VERSION_NAME}", text = status) {
        val u = state
        if (u is UpdateState.Available || u is UpdateState.Downloading || u is UpdateState.Ready || (u is UpdateState.Failed && u.release != null))
            updater.prompt.value = true
        else updater.check()
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, pref: Pref<Boolean>) {
    val on by pref.flow.collectAsStateWithLifecycle()
    SwitchSetting(title, subtitle, on) { pref.value = it }
}

/** Fournisseur de musique. Le dernier actif ne peut pas être désactivé. */
@Composable
private fun Provider(title: String, pref: Pref<Boolean>, vararg others: Pref<Boolean>) {
    val app = LocalApp.current
    val on by pref.flow.collectAsStateWithLifecycle()
    SwitchSetting(title, null, on) {
        if (on && others.none { it.value }) app.messages.tryEmit("Il faut garder au moins un fournisseur") else pref.value = !on
    }
}

@Composable
private fun <T> Choice(title: String, subtitle: String?, pref: Pref<T>, options: List<T>, label: (T) -> String) {
    val value by pref.flow.collectAsStateWithLifecycle()
    Setting(title, subtitle) { Picker(options, value, label, description = title) { pref.value = it } }
}
