package app.onde.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    Sheet(hide, "Onde ${release.version} est disponible") {
        Text("Version installée : ${BuildConfig.VERSION_NAME} · ${"%.1f".format(release.size / 1048576f)} Mo", Modifier.padding(horizontal = Gutter), color = Onde.muted)
        Label("Nouveautés")
        Text(release.notes.ifEmpty { "Pas de résumé pour cette version." }, Modifier.padding(horizontal = Gutter), fontSize = 14.sp, lineHeight = 19.6.sp)
        when (val s = state) {
            is UpdateState.Downloading -> LinearProgressIndicator(
                { s.progress }, Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp).height(4.dp), color = Onde.primary, trackColor = Onde.surface2,
            )
            is UpdateState.Failed -> Text(s.message, Modifier.padding(start = Gutter, end = Gutter, top = 12.dp), color = Onde.danger)
            else -> {}
        }
        SheetButtons {
            if (state !is UpdateState.Downloading) Btn("Plus tard", { updater.postpone(release) }, style = BtnStyle.Text)
            when (val s = state) {
                is UpdateState.Downloading -> Btn("Continuer en arrière-plan", hide, style = BtnStyle.Text)
                is UpdateState.Ready -> Btn("Installer", { updater.install(s.apk) })
                is UpdateState.Failed -> Btn("Réessayer", { updater.download(release) })
                else -> Btn("Mettre à jour", { updater.download(release) })
            }
        }
    }
}
