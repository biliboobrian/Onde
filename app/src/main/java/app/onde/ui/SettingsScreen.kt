package app.onde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.BuildConfig
import app.onde.data.Pref
import app.onde.data.ThemeMode
import app.onde.data.UpdateState
import kotlinx.coroutines.launch

private fun size(mb: Long) = if (mb >= 1024) "%.1f Go".format(mb / 1024f) else "$mb Mo"

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val s = app.settings
    val scope = rememberCoroutineScope()
    val cache by app.cache.status.collectAsStateWithLifecycle()
    val limit by s.cacheLimitMb.flow.collectAsStateWithLifecycle()
    val auto = (cache.bytes - cache.pinnedBytes) / (1024 * 1024)
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item { ScreenTitle("Réglages", onBack) }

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
        item {
            TextButton({ scope.launch { app.cache.clear(app.player.state.value.track?.id); app.messages.emit("Cache vidé, titres hors-ligne conservés") } },
                Modifier.padding(horizontal = 12.dp)) { Text("Vider le cache automatique") }
        }

        item { Section("Lecture") }
        item { Toggle("Enchaîner avec des titres similaires", "Quand la file d'attente se termine", s.autoplay) }
        item { Toggle("Haute qualité", "Environ 160 kbit/s au lieu de 70 ; s'applique aux nouveaux titres", s.highQuality) }

        item { Section("Apparence") }
        item { Choice("Thème", null, s.theme, ThemeMode.entries) { it.label } }
        item { Toggle("Noir pur", "Pour les écrans AMOLED, en thème sombre", s.amoled) }
        item { Toggle("Couleurs de la pochette", "Teinte toute l'app selon le titre en cours", s.coverColors) }

        item { Section("Mises à jour") }
        item { Updates() }
        item { Toggle("Vérifier automatiquement", "À l'ouverture de l'app, au plus deux fois par jour", s.autoUpdate) }

        item { Section("Données") }
        item {
            TextButton({ scope.launch { app.library.clearHistory(); s.searches.value = emptyList(); app.messages.emit("Historique effacé") } },
                Modifier.padding(horizontal = 12.dp)) { Text("Effacer l'historique") }
        }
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

@Composable
private fun <T> Choice(title: String, subtitle: String?, pref: Pref<T>, options: List<T>, label: (T) -> String) {
    val value by pref.flow.collectAsStateWithLifecycle()
    Labels(title, subtitle, Modifier.padding(horizontal = Gutter, vertical = 8.dp))
    PillTabs(options, value, label) { pref.value = it }
    Spacer(Modifier.height(8.dp))
}
