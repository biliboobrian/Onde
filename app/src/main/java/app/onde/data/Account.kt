package app.onde.data

import android.content.Context
import androidx.core.content.edit
import app.onde.OndeApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** Refus du serveur, ou serveur injoignable, avec un message à montrer tel quel. */
class AccountException(message: String, val status: Int = 0) : Exception(message)

/**
 * Compte Onde auquel l'app peut se relier, sur le serveur qui héberge aussi le site. L'app reste autonome : elle
 * garde sa bibliothèque, cherche et télécharge seule. Reliée, elle note chaque changement (écoute, favori,
 * playlist, réglage) et l'envoie au serveur dès que le réseau le permet, puis recopie l'état du compte : ce qui
 * est fait sur le site apparaît dans l'app, et l'inverse. Les fichiers audio ne passent jamais par le serveur.
 */
class Account(private val app: OndeApp) {
    /** [error] : dernière synchronisation échouée pour une raison que l'utilisateur doit connaître. */
    data class State(val server: String, val name: String, val syncedAt: Long, val error: String? = null)

    private val prefs = app.getSharedPreferences("account", Context.MODE_PRIVATE)
    /** Identifie cet appareil auprès du serveur, qui reconnaît ainsi ses envois et les playlists qu'il a créées. */
    private val device = prefs.getString("device", null) ?: UUID.randomUUID().toString().also { prefs.edit { putString("device", it) } }
    private val mutable = MutableStateFlow(
        prefs.getString("server", null)?.let { State(it, prefs.getString("name", "")!!, prefs.getLong("syncedAt", 0)) }
    )
    /** null tant que l'app n'est reliée à aucun compte. */
    val state: StateFlow<State?> = mutable
    val syncing = MutableStateFlow(false)
    private val lock = Mutex()

    @OptIn(FlowPreview::class)
    fun start() {
        app.library.recording = mutable.value != null
        app.settings.onShared = { key, value -> app.scope.launch { app.library.record("settings") { put("settings", JSONObject().put(key, value)) } } }
        // Chaque changement part peu après, regroupé avec ceux qui le suivent ; le retour du réseau relance l'envoi.
        app.scope.launch { app.library.opCount().debounce(1500).collect { if (it > 0) sync() } }
        app.scope.launch { app.network.flow.collect { if (it.online) sync() } }
    }

    private fun call(server: String, cookie: String?, method: String, path: String, body: JSONObject? = null): Pair<JSONObject, String?> {
        val request = Request.Builder().url(server + path).header("X-Onde", "1")
            .apply { if (cookie != null) header("Cookie", cookie) }
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType())).build()
        try {
            app.http.newCall(request).execute().use { r ->
                val json = runCatching { JSONObject(r.body.string()) }.getOrNull()
                if (!r.isSuccessful || json == null) throw AccountException(json?.optString("error")?.takeIf { it.isNotEmpty() } ?: "Ce serveur ne répond pas comme un serveur Onde", r.code)
                return json to r.headers("Set-Cookie").firstOrNull()?.substringBefore(';')
            }
        } catch (e: IOException) {
            throw AccountException("Serveur injoignable : vérifie l'adresse et ta connexion")
        } catch (e: IllegalArgumentException) {
            throw AccountException("Adresse de serveur illisible")
        }
    }

    private fun call(method: String, path: String, body: JSONObject? = null) =
        call(prefs.getString("server", null)!!, prefs.getString("cookie", null), method, path, body).first

    /** Envoi annexe au serveur du compte (erreurs de l'app) ; lève [AccountException] s'il échoue. */
    fun send(path: String, body: JSONObject) { call("POST", path, body) }

    /**
     * Relie l'app au compte [name] du serveur [address]. La première fois, la bibliothèque de l'app est fusionnée avec
     * celle du compte. Si l'app est déjà reliée à ce compte (session expirée), seule la session est rouverte.
     */
    suspend fun connect(address: String, name: String, password: String) = withContext(Dispatchers.IO) {
        val server = address.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
        val (user, cookie) = call(server, null, "POST", "/api/auth/login", JSONObject().put("name", name.trim()).put("password", password))
        if (cookie == null) throw AccountException("Ce serveur ne répond pas comme un serveur Onde")
        val current = mutable.value
        if (current != null && current.server == server && current.name.equals(user.getString("name"), true)) {
            prefs.edit { putString("cookie", cookie) }
            mutable.value = current.copy(error = null)
            sync()
            return@withContext
        }
        lock.withLock {
            if (current != null) app.library.detach()
            // Le mix du jour est refait par le serveur pour le compte : celui de l'app n'a pas à rejoindre ses playlists.
            val mix = app.settings.mixId.value
            val tracks = app.library.libraryTracks().first()
            val playlists = app.library.playlists().first().filter { it.id != mix }.reversed().map { p ->
                JSONObject().put("name", p.name).put("tracks", JSONArray(app.library.playlistTracks(p.id).first().map { it.id }))
            }
            val body = JSONObject().put("device", device).put("settings", app.settings.shared())
                .put("tracks", JSONArray(tracks.map { it.json().put("likedAt", it.likedAt).put("playedAt", it.playedAt).put("plays", it.plays) }))
                .put("playlists", JSONArray(playlists))
                .put("blocked", JSONArray(app.library.blocked().first().map { JSONObject().put("key", it.key).put("label", it.label) }))
            call(server, cookie, "POST", "/api/sync/merge", body)
            val state = call(server, cookie, "GET", "/api/sync").first
            useMix(app.library.applyState(state, device, byName = true) ?: throw AccountException("Synchronisation interrompue : réessaie"))
            app.settings.loadShared(state.getJSONObject("settings"))
            val now = System.currentTimeMillis()
            prefs.edit { putString("server", server); putString("name", user.getString("name")); putString("cookie", cookie); putString("rev", state.getString("rev")); putLong("syncedAt", now) }
            app.library.recording = true
            mutable.value = State(server, user.getString("name"), now)
        }
    }

    /** L'app redevient autonome : sa bibliothèque reste telle quelle sur l'appareil, le compte garde la sienne. */
    suspend fun disconnect() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (mutable.value == null) return@withLock
            runCatching { call("POST", "/api/auth/logout", JSONObject()) }
            app.library.detach()
            prefs.edit { remove("server"); remove("name"); remove("cookie"); remove("rev"); remove("syncedAt") }
            mutable.value = null
        }
    }

    /** Envoie ce qui attend puis recopie l'état du compte. Sans réseau, rien ne se perd : l'envoi reprendra. */
    fun sync() {
        if (mutable.value == null || !app.network.online) return
        app.scope.launch(Dispatchers.IO) {
            if (!lock.tryLock()) return@launch
            syncing.value = true
            try {
                if (mutable.value == null) return@launch
                // Un changement fait pendant la recopie la fait refuser : on renvoie, puis on recommence.
                for (attempt in 1..3) if (exchange()) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountException) {
                // Serveur injoignable : silencieux, l'envoi reprendra. Session refusée : l'utilisateur doit se reconnecter.
                if (e.status == 401) {
                    mutable.value = mutable.value?.copy(error = "Session expirée : reconnecte-toi")
                    app.errors.report("autorisation", "Session du compte expirée")
                } else if (e.status == 0) app.errors.report("connexion", "Serveur du compte injoignable")
                else app.errors.report("synchro", "Synchronisation refusée par le serveur (${e.status})", e.message.orEmpty())
            } catch (e: Exception) {
                app.errors.report("synchro", "Synchronisation échouée", e)
            } finally {
                syncing.value = false
                lock.unlock()
            }
        }
    }

    /** Le mix du jour devient celui du compte, [id]. Tant que le serveur n'en a pas préparé, celui de l'app reste en place. */
    private suspend fun useMix(id: Long) {
        val old = app.settings.mixId.value
        if (id == -1L || id == old) return
        app.library.discardPlaylist(old)
        app.settings.mixId.load(id)
    }

    /** Un aller-retour avec le serveur. Faux si l'état reçu n'a pas pu être recopié, des changements étant arrivés entre-temps. */
    private suspend fun exchange(): Boolean {
        while (true) {
            val ops = app.library.ops(200)
            if (ops.isEmpty()) break
            call("POST", "/api/sync", JSONObject().put("device", device).put("ops", JSONArray(ops.map { JSONObject(it.json).put("seq", it.seq) })))
            app.library.deleteOps(ops.last().seq)
        }
        val state = call("GET", "/api/sync?rev=${prefs.getString("rev", "")}")
        if (!state.optBoolean("unchanged")) {
            useMix(app.library.applyState(state, device, byName = false) ?: return false)
            app.settings.loadShared(state.getJSONObject("settings"))
            prefs.edit { putString("rev", state.getString("rev")) }
        }
        val now = System.currentTimeMillis()
        prefs.edit { putLong("syncedAt", now) }
        mutable.value = mutable.value?.copy(syncedAt = now, error = null)
        return true
    }

    /** Un titre vient d'être téléchargé par l'app : le serveur en garde la trace, pas le fichier. */
    fun downloaded(id: String, size: Long) {
        if (mutable.value == null) return
        app.scope.launch {
            val track = app.library.tracks(listOf(id)).firstOrNull() ?: return@launch
            app.library.record("downloaded") { put("track", track.json()).put("size", size) }
        }
    }
}
