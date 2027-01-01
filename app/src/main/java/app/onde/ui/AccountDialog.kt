package app.onde.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.AccountException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Relie l'app à un compte Onde, celui du site, ou montre le compte auquel elle est reliée. */
@Composable
fun AccountDialog(onDismiss: () -> Unit) {
    val app = LocalApp.current
    val account by app.account.state.collectAsStateWithLifecycle()
    val syncing by app.account.syncing.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(account?.server.orEmpty()) }
    var name by remember { mutableStateOf(account?.name.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val current = account
    // Session expirée : le même formulaire, déjà rempli, la rouvre.
    val form = current == null || current.error != null

    val ready = !busy && server.isNotBlank() && name.isNotBlank() && password.isNotEmpty()

    fun connect() {
        busy = true; error = null
        scope.launch {
            try {
                app.account.connect(server, name, password)
                password = ""
                app.messages.emit("Compte relié : ta bibliothèque suit maintenant le site")
                onDismiss()
            } catch (e: AccountException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    Sheet({ if (!busy) onDismiss() }, if (form) "Compte Onde" else "Compte ${current?.name}") {
        Column(Modifier.padding(horizontal = Gutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (form) {
                Text(
                    current?.error ?: "Relie l'app au compte que tu utilises sur le site : favoris, playlists, écoutes et réglages deviennent communs. " +
                        "La première fois, la bibliothèque de l'app s'ajoute à celle du compte. L'app continue de télécharger seule.",
                    color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp,
                )
                Field(server, { server = it }, "Adresse du serveur (onde.exemple.fr)", Modifier.fillMaxWidth(), enabled = !busy, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Field(name, { name = it }, "Identifiant", Modifier.fillMaxWidth(), enabled = !busy)
                Field(password, { password = it }, "Mot de passe", Modifier.fillMaxWidth(), enabled = !busy, password = true,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Password), onDone = { if (ready) connect() })
                error?.let { Text(it, color = Onde.danger, fontSize = 14.sp, lineHeight = 19.6.sp) }
            } else {
                Text("Relié à ${current?.server}. Favoris, playlists, écoutes et réglages sont communs avec le site ; les téléchargements et le choix « hors-ligne » restent ceux de cet appareil.", color = Onde.muted)
                Text(
                    when {
                        syncing -> "Synchronisation en cours…"
                        current != null && current.syncedAt > 0 -> "Dernière synchronisation : ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(current.syncedAt))}"
                        else -> "Pas encore synchronisé"
                    },
                    color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp,
                )
            }
        }
        SheetButtons {
            if (current != null) Btn("Se déconnecter", {
                app.scope.launch { app.account.disconnect(); app.messages.emit("Compte délié : la bibliothèque reste sur cet appareil") }; onDismiss()
            }, style = BtnStyle.Text, enabled = !busy)
            if (form) Btn(if (busy) "Connexion…" else "Se connecter", ::connect, enabled = ready)
            else Btn("Synchroniser", { app.account.sync() }, enabled = !syncing)
        }
    }
}
