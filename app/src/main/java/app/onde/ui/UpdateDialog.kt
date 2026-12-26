package app.onde.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.BuildConfig
import app.onde.data.UpdateState

@Composable
fun UpdateDialog() {
    val updater = LocalApp.current.updater
    val visible by updater.prompt.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    if (!visible) return
    val release = when (val s = state) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Ready -> s.release
        is UpdateState.Failed -> s.release
        else -> null
    } ?: return
    val hide = { updater.prompt.value = false }
    AlertDialog(
        onDismissRequest = hide,
        icon = { Icon(Icons.Rounded.SystemUpdate, null) },
        title = { Text("Onde ${release.version} est disponible") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                Text("Version installée : ${BuildConfig.VERSION_NAME} · ${"%.1f".format(release.size / 1048576f)} Mo")
                Text("Nouveautés", Modifier.padding(top = 16.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary)
                Text(release.notes.ifEmpty { "Pas de résumé pour cette version." })
                when (val s = state) {
                    is UpdateState.Downloading -> LinearProgressIndicator({ s.progress }, Modifier.fillMaxWidth().padding(top = 16.dp))
                    is UpdateState.Failed -> Text(s.message, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
                    else -> {}
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                is UpdateState.Downloading -> TextButton(hide) { Text("Continuer en arrière-plan") }
                is UpdateState.Ready -> Button({ updater.install(s.apk) }) { Text("Installer") }
                is UpdateState.Failed -> Button({ updater.download(release) }) { Text("Réessayer") }
                else -> Button({ updater.download(release) }) { Text("Mettre à jour") }
            }
        },
        dismissButton = { if (state !is UpdateState.Downloading) TextButton({ updater.postpone(release) }) { Text("Plus tard") } },
    )
}
