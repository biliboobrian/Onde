package app.onde.server

import app.onde.data.Catalog
import app.onde.data.ImportException
import app.onde.data.RemotePlaylist
import app.onde.data.SearchFilter
import app.onde.data.Track
import app.onde.data.blockedArtistKey
import app.onde.data.blockedTrackKey
import app.onde.data.csvLists
import app.onde.data.errorText
import app.onde.data.isTrackId
import app.onde.data.key
import app.onde.data.moods
import app.onde.data.sourceName
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.route
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

private val log = LoggerFactory.getLogger("api")

/** Réponse déjà envoyée par la route elle-même. */
private object Sent

private class Ctx(val call: ApplicationCall, val userOrNull: User?) {
    val user get() = userOrNull!!
    fun param(name: String) = call.request.queryParameters[name]?.trim()?.takeIf { it.isNotEmpty() } ?: throw Fail(HttpStatusCode.BadRequest, "Paramètre « $name » manquant")
    fun path(name: String) = call.parameters[name]!!
    suspend fun body() = JSONObject(call.receiveText())
    val ip get() = call.request.headers["X-Forwarded-For"]?.substringBefore(',')?.trim() ?: call.request.local.remoteAddress
}

private enum class Access { Open, Account, Admin }

private fun Route.on(method: HttpMethod, path: String, access: Access = Access.Account, handler: suspend Ctx.() -> Any?) = route(path, method) {
    handle {
        try {
            // Un en-tête que seul le site peut poser : un autre site ne peut pas agir au nom du compte.
            if (call.request.httpMethod != HttpMethod.Get && call.request.headers["X-Onde"] == null) throw Fail(HttpStatusCode.Forbidden, "Requête refusée")
            val result = withContext(Dispatchers.IO) {
                val user = app.auth.user(call)
                if (access != Access.Open && user == null) throw Fail(HttpStatusCode.Unauthorized, "Connexion requise")
                if (access == Access.Admin && user?.admin != true) throw Fail(HttpStatusCode.Forbidden, "Réservé à l'administrateur")
                Ctx(call, user).handler()
            }
            if (result !== Sent) call.respondText(if (result == null || result is Unit) "{}" else result.toString(), ContentType.Application.Json)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val (status, message) = when (e) {
                is Fail -> e.status to e.message
                is ImportException -> HttpStatusCode.BadRequest to e.message
                is JSONException, is NumberFormatException -> HttpStatusCode.BadRequest to "Requête illisible"
                else -> { log.warn("{} {} : {}", call.request.httpMethod.value, path, e.toString()); HttpStatusCode.BadGateway to errorText(e) }
            }
            runCatching { call.respondText(JSONObject().put("error", message).toString(), ContentType.Application.Json, status) }
        }
    }
}

// La route reçoit l'application par une variable du fichier : une seule instance par serveur.
private lateinit var app: Onde

private fun Track.json() = JSONObject().put("id", id).put("title", title).put("artist", artist).put("duration", duration).put("cover", cover)
    .put("key", key).put("likedAt", likedAt).put("offline", offline).put("playedAt", playedAt).put("plays", plays)

private fun List<Track>.json() = JSONArray(map { it.json() })

private fun RemotePlaylist.json() = JSONObject().put("url", url).put("name", name).put("author", author).put("cover", cover)

private fun JSONObject.toTrack(): Track {
    val id = optString("id")
    if (!isTrackId(id)) throw Fail(HttpStatusCode.BadRequest, "Titre inconnu")
    val cover = optString("cover").take(600).takeIf { it.startsWith("https://") }.orEmpty()
    return Track(id, optString("title").take(300), optString("artist").take(300), optInt("duration").coerceIn(0, 86_400), cover)
}

private fun JSONObject.tracks(name: String = "tracks") = optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getJSONObject(it).toTrack() } }.orEmpty()
private fun JSONObject.strings(name: String) = optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()

private fun Ctx.playlist(): Long = path("id").toLong().also { if (!app.db.owns(user.id, it)) throw Fail(HttpStatusCode.NotFound, "Playlist introuvable") }

private fun User.json() = JSONObject().put("id", id).put("name", name).put("admin", admin)

private val coverHosts = listOf("ytimg.com", "googleusercontent.com", "ggpht.com", "sndcdn.com", "audiomack.com", "bcbits.com", "hearthis.at")
private val playlistHosts = listOf("youtube.com", "soundcloud.com", "audiomack.com", "bandcamp.com", "hearthis.at")
private fun String.isUnder(hosts: List<String>) = hosts.any { this == it || endsWith(".$it") }

private const val REPOSITORY = "biliboobrian/Onde"
@Volatile private var apk: Pair<Long, String>? = null

/** Adresse de l'APK de la dernière version publiée, redemandée à GitHub au plus une fois par heure. */
private fun latestApk(): String? {
    apk?.takeIf { System.currentTimeMillis() - it.first < 3600_000 }?.let { return it.second }
    return runCatching {
        app.http.newCall(Request.Builder().url("https://api.github.com/repos/$REPOSITORY/releases/latest").header("Accept", "application/vnd.github+json").build()).execute().use { r ->
            val assets = JSONObject(r.body!!.string()).getJSONArray("assets")
            (0 until assets.length()).map { assets.getJSONObject(it).getString("browser_download_url") }.first { it.endsWith(".apk") }
        }
    }.getOrNull()?.also { apk = System.currentTimeMillis() to it } ?: apk?.second
}

fun Route.api(onde: Onde) {
    app = onde
    val db = onde.db

    // --- Comptes ---
    on(HttpMethod.Get, "/api/auth/me", Access.Open) { JSONObject().put("user", userOrNull?.json() ?: JSONObject.NULL) }
    on(HttpMethod.Post, "/api/auth/login", Access.Open) { body().let { app.auth.login(call, ip, it.getString("name"), it.getString("password")).json() } }
    on(HttpMethod.Post, "/api/auth/logout", Access.Open) { app.auth.logout(call) }
    on(HttpMethod.Get, "/api/auth/invites/{token}", Access.Open) { app.auth.invite(path("token")) }
    on(HttpMethod.Post, "/api/auth/register", Access.Open) { body().let { app.auth.register(call, it.getString("token"), it.getString("name"), it.getString("password")).json() } }
    on(HttpMethod.Post, "/api/auth/password") { body().let { app.auth.changePassword(user, it.getString("old"), it.getString("new")) } }
    on(HttpMethod.Get, "/api/invites") { app.auth.invites(user) }
    on(HttpMethod.Post, "/api/invites") { JSONObject().put("token", app.auth.newInvite(user)) }
    on(HttpMethod.Delete, "/api/invites/{id}") { app.auth.deleteInvite(user, path("id").toLong()) }
    // Dernier APK de l'app Android : le site y renvoie quand l'app n'est pas installée. Sans réponse de GitHub, la page des versions.
    on(HttpMethod.Get, "/api/android", Access.Open) { call.respondRedirect(latestApk() ?: "https://github.com/$REPOSITORY/releases/latest"); Sent }
    on(HttpMethod.Get, "/api/admin/users", Access.Admin) { app.auth.users() }
    on(HttpMethod.Patch, "/api/admin/users/{id}", Access.Admin) { app.auth.setAdmin(user, path("id").toLong(), body().getBoolean("admin")) }
    on(HttpMethod.Delete, "/api/admin/users/{id}", Access.Admin) { app.auth.delete(user, path("id").toLong()) }
    on(HttpMethod.Get, "/api/admin/invites", Access.Admin) { app.auth.invites(user, all = true) }
    on(HttpMethod.Post, "/api/admin/invites", Access.Admin) { JSONObject().put("token", app.auth.newInvite(user, admin = true)) }
    on(HttpMethod.Get, "/api/admin/cache", Access.Admin) { app.audio.stats().let { (count, bytes) -> JSONObject().put("tracks", count).put("bytes", bytes) } }
    on(HttpMethod.Put, "/api/admin/cache", Access.Admin) {
        val mb = body().getLong("limitMb")
        if (mb !in 100..100_000_000) throw Fail(HttpStatusCode.BadRequest, "Taille de cache hors limites")
        app.setCacheLimit(mb, user.name)
    }
    // Erreurs que le site et l'app Android rencontrent chez l'utilisateur (lecture, réseau, autorisations, plantages…).
    on(HttpMethod.Post, "/api/errors") {
        val b = body()
        val client = b.optString("client").takeIf { it == "web" || it == "android" } ?: throw Fail(HttpStatusCode.BadRequest, "Client inconnu")
        val version = b.optString("version").take(20); val device = b.optString("device").take(200)
        val now = System.currentTimeMillis()
        val errors = b.optJSONArray("errors") ?: JSONArray()
        for (i in 0 until minOf(errors.length(), 30)) {
            val e = errors.optJSONObject(i) ?: continue
            val kind = e.optString("kind").takeIf { it in ERROR_KINDS } ?: "autre"
            val message = e.optString("message").trim().take(200)
            if (message.isEmpty()) continue
            // L'horloge du client peut être fausse : jamais dans le futur.
            val at = e.optLong("at", now).let { if (it in 1..now) it else now }
            db.clientError(user.name, client, version, device, kind, message, e.optString("detail").take(600), at, e.optInt("count", 1).coerceIn(1, 1000))
        }
        JSONObject()
    }
    on(HttpMethod.Get, "/api/admin/errors", Access.Admin) {
        val kinds = call.request.queryParameters["kinds"]?.split(',')?.filter { it in ERROR_KINDS }.orEmpty()
        JSONArray(db.clientErrors(kinds).map {
            JSONObject().put("id", it.id).put("first", it.first).put("at", it.at).put("user", it.user).put("client", it.client).put("version", it.version)
                .put("device", it.device).put("kind", it.kind).put("message", it.message).put("detail", it.detail).put("count", it.count)
        })
    }
    on(HttpMethod.Delete, "/api/admin/errors", Access.Admin) { db.clearClientErrors(); JSONObject() }
    on(HttpMethod.Get, "/api/admin/events", Access.Admin) {
        val q = call.request.queryParameters
        val types = q["types"]?.split(',')?.filter { it.isNotBlank() }?.take(20).orEmpty()
        JSONArray(db.events(q["before"]?.toLong() ?: Long.MAX_VALUE, types, 100).map {
            JSONObject().put("id", it.id).put("at", it.at).put("type", it.type).put("user", it.user ?: JSONObject.NULL).put("detail", it.detail)
        })
    }
    on(HttpMethod.Get, "/api/admin/disk", Access.Admin) {
        fun item(type: String, label: String, bytes: Long, count: Int) = JSONObject().put("type", type).put("label", label).put("bytes", bytes).put("count", count)
        fun files(dir: File, keep: (File) -> Boolean = { true }) = dir.listFiles()?.filter { it.isFile && keep(it) }.orEmpty()
        val items = JSONArray()
        db.query("SELECT id, size FROM audio") { sourceName(it.getString(1)) to it.getLong(2) }.groupBy({ it.first }, { it.second })
            .entries.sortedByDescending { it.value.sum() }.forEach { (source, sizes) -> items.put(item("audio", "Audio · $source", sizes.sum(), sizes.size)) }
        files(app.covers).let { items.put(item("covers", "Pochettes", it.sumOf(File::length), it.size)) }
        files(app.data) { it.name.startsWith("onde.db") }.let { items.put(item("database", "Base de données", it.sumOf(File::length), it.size)) }
        // Le disque mesuré est celui de la musique, de loin ce qui pèse le plus ; c'est aussi celui des données, sauf dossier de musique déplacé.
        JSONObject().put("total", app.audioDir.totalSpace).put("free", app.audioDir.usableSpace).put("limit", app.cacheLimit).put("items", items)
    }

    // --- État du compte : tout ce que le site doit savoir pour afficher n'importe quel titre ---
    on(HttpMethod.Get, "/api/state") {
        val settings = app.settings(user.id)
        val p = app.providers(user.id)
        JSONObject().put("user", user.json()).put("settings", settings)
            .put("liked", JSONArray(db.likedIds(user.id)))
            .put("pinned", JSONArray(db.pinnedIds(user.id, settings.optBoolean("keepLikedOffline", false))))
            .put("blocked", JSONArray(db.blocked(user.id).map { JSONObject().put("key", it.key).put("label", it.label) }))
            .put("mixId", db.query("SELECT mix_id FROM users WHERE id = ?", user.id) { it.getLong(1) }.first())
            .put("importing", db.wantedCount(user.id)).put("preparing", user.id in app.jobs.preparing)
            .put("filters", JSONArray(Catalog.filters(p.youtube, p.soundcloud, p.audiomack, p.bandcamp, p.hearthis).map { JSONObject().put("id", it.name).put("label", it.label) }))
            .put("notices", JSONArray(app.takeNotices(user.id)))
    }
    on(HttpMethod.Put, "/api/settings") {
        val merged = app.settings(user.id)
        body().let { new -> new.keys().forEach { merged.put(it, new.get(it)) } }
        val text = merged.toString()
        if (text.length > 20_000) throw Fail(HttpStatusCode.BadRequest, "Réglages trop volumineux")
        db.update("UPDATE users SET settings = ? WHERE id = ?", text, user.id)
        merged
    }
    // --- App Android : elle garde sa copie de la bibliothèque, envoie ce qu'elle a fait et recopie l'état du compte ---
    fun device(b: JSONObject) = b.getString("device").takeIf { Regex("[\\w-]{8,64}").matches(it) } ?: throw Fail(HttpStatusCode.BadRequest, "Appareil inconnu")
    on(HttpMethod.Get, "/api/sync") { Sync(app, user).state(call.request.queryParameters["rev"]) }
    on(HttpMethod.Post, "/api/sync") { body().let { Sync(app, user).push(device(it), it.getJSONArray("ops")) } }
    on(HttpMethod.Post, "/api/sync/merge") { body().let { Sync(app, user).merge(device(it), it) } }
    // Annuaire des radios en direct, pour le site : le navigateur lit ensuite le flux de la station lui-même.
    on(HttpMethod.Get, "/api/stations") {
        val q = call.request.queryParameters
        val secure = q["secure"] == "1"; val hls = q["hls"] != "0"
        val query = q["q"]?.trim().orEmpty().take(80)
        val country = q["country"]?.takeIf { Regex("[A-Za-z]{2}").matches(it) } ?: "FR"
        val found = try { if (query.isNotEmpty()) app.stations.search(query, secure, hls) else app.stations.popular(country, secure, hls) }
        catch (e: java.io.IOException) { throw Fail(HttpStatusCode.BadGateway, "Annuaire des radios indisponible") }
        JSONArray(found.map { it.json() })
    }
    // Titre que la station annonce diffuser : le navigateur ne peut pas le lire dans le flux, le serveur le fait pour lui.
    on(HttpMethod.Get, "/api/stations/now") {
        val q = call.request.queryParameters
        val url = q["url"]?.takeIf { it.length <= 2_000 && (it.startsWith("https://") || it.startsWith("http://")) } ?: throw Fail(HttpStatusCode.BadRequest, "Adresse du flux manquante")
        JSONObject().put("title", app.nowPlaying.title(url, q["name"].orEmpty().take(200)).orEmpty())
    }
    on(HttpMethod.Get, "/api/moods") { JSONArray(moods.map { JSONObject().put("name", it.name).put("hue", it.hue).put("seeds", JSONArray(it.seeds)) }) }

    // --- Bibliothèque ---
    on(HttpMethod.Get, "/api/home") {
        JSONObject().put("history", db.history(user.id, 30).json()).put("most", db.mostPlayed(user.id, 18).json()).put("liked", db.liked(user.id).take(20).json())
    }
    on(HttpMethod.Get, "/api/liked") { db.liked(user.id).json() }
    on(HttpMethod.Get, "/api/library") { db.libraryTracks(user.id).json() }
    on(HttpMethod.Delete, "/api/history") { db.clearHistory(user.id) }
    on(HttpMethod.Post, "/api/like") { body().let { db.setLiked(user.id, it.getJSONObject("track").toTrack(), it.getBoolean("liked")) } }
    on(HttpMethod.Post, "/api/offline") { body().let { db.setOffline(user.id, it.getJSONObject("track").toTrack(), it.getBoolean("offline")) } }
    on(HttpMethod.Post, "/api/played") {
        val track = body().getJSONObject("track").toTrack()
        db.markPlayed(user.id, track)
        app.audio.touch(track.id)
    }
    on(HttpMethod.Post, "/api/blocked") {
        val b = body()
        val track = b.getJSONObject("track").toTrack()
        if (b.optBoolean("artist")) db.block(user.id, blockedArtistKey(track.artist), track.artist) else db.block(user.id, blockedTrackKey(track), "${track.title} · ${track.artist}")
    }
    on(HttpMethod.Delete, "/api/blocked") { db.unblock(user.id, param("key")) }

    fun playlists(user: Long) = JSONArray(db.playlists(user).map {
        JSONObject().put("id", it.id).put("name", it.name).put("offline", it.offline).put("count", it.count).put("cover", it.cover ?: "")
    })
    on(HttpMethod.Get, "/api/playlists") { playlists(user.id) }
    on(HttpMethod.Post, "/api/playlists") {
        val b = body()
        val name = b.getString("name").trim().take(200).ifEmpty { throw Fail(HttpStatusCode.BadRequest, "Donne un nom à la playlist") }
        JSONObject().put("id", db.createPlaylist(user.id, name, b.tracks()))
    }
    on(HttpMethod.Get, "/api/playlists/{id}") {
        val id = playlist()
        val summary = db.playlists(user.id).first { it.id == id }
        JSONObject().put("id", id).put("name", summary.name).put("offline", summary.offline).put("tracks", db.playlistTracks(user.id, id).json())
            .put("wanted", JSONArray(db.wantedOf(id).map { JSONObject().put("title", it.title).put("artist", it.artist).put("missing", it.missing) }))
    }
    on(HttpMethod.Patch, "/api/playlists/{id}") {
        val id = playlist()
        val b = body()
        b.optString("name").trim().take(200).takeIf { it.isNotEmpty() }?.let { db.rename(id, it) }
        if (b.has("offline")) db.setPlaylistOffline(id, b.getBoolean("offline"))
    }
    on(HttpMethod.Delete, "/api/playlists/{id}") { db.deletePlaylist(playlist()) }
    on(HttpMethod.Post, "/api/playlists/{id}/tracks") { JSONObject().put("added", db.addToPlaylist(playlist(), body().tracks())) }
    on(HttpMethod.Delete, "/api/playlists/{id}/tracks") { db.removeFromPlaylist(playlist(), param("track")) }
    on(HttpMethod.Put, "/api/playlists/{id}/order") { db.reorder(playlist(), body().strings("ids")) }
    on(HttpMethod.Post, "/api/playlists/{id}/wanted") {
        val id = playlist()
        if (body().getString("action") == "retry") { db.retryMissing(id); app.jobs.importsChanged() } else db.forgetMissing(id)
    }

    // --- Catalogue ---
    on(HttpMethod.Get, "/api/search") {
        val filter = SearchFilter.entries.find { it.name == call.request.queryParameters["filter"] } ?: SearchFilter.Songs
        val found = app.catalog(user.id).search(param("q"), filter)
        db.event("search", user.name, "« ${param("q")} » (${filter.label})")
        JSONObject().put("tracks", found.tracks.json()).put("playlists", JSONArray(found.playlists.map { it.json() }))
    }
    on(HttpMethod.Get, "/api/suggest") { JSONArray(runCatching { app.catalog(user.id).suggestions(param("q")) }.getOrDefault(emptyList())) }
    on(HttpMethod.Get, "/api/remote") {
        val url = param("url")
        if (url.toHttpUrlOrNull()?.host?.isUnder(playlistHosts) != true) throw Fail(HttpStatusCode.BadRequest, "Adresse de playlist inconnue")
        val (info, tracks) = app.catalog(user.id).playlist(url)
        info.json().put("tracks", tracks.json())
    }
    on(HttpMethod.Get, "/api/artist") {
        val a = app.catalog(user.id).artist(param("name"))
        JSONObject().put("name", a.name).put("picture", a.picture).put("songs", a.songs.json())
            .put("albums", JSONArray(a.albums.map { it.json() })).put("related", a.related.json())
    }
    on(HttpMethod.Post, "/api/radio/similar") { body().let { app.radios(user.id).similar(it.getJSONObject("track").toTrack(), it.strings("known").toHashSet()).json() } }
    on(HttpMethod.Get, "/api/radio/query") { app.radios(user.id).forQuery(param("q")).json() }
    on(HttpMethod.Post, "/api/radio/style") { app.radios(user.id).forStyle(body().strings("seeds")).json() }

    // --- Imports, sauvegarde, trajets ---
    on(HttpMethod.Post, "/api/import") {
        val list = app.imports.fromLink(body().getString("text"))
        val id = db.createImported(user.id, list.name, list.tracks, list.songs)
        app.jobs.importsChanged()
        db.event("import", user.name, "Playlist « ${list.name} » importée : ${list.songs.size + list.tracks.size} titres")
        JSONObject().put("id", id).put("songs", list.songs.size).put("tracks", list.tracks.size).put("truncated", list.truncated)
    }
    on(HttpMethod.Post, "/api/import/csv") {
        val b = body()
        val lists = csvLists(b.getString("text"), b.optString("fileName"))
        if (lists.isEmpty()) throw Fail(HttpStatusCode.BadRequest, "Aucun titre lisible dans ce fichier")
        val ids = lists.map { db.createImported(user.id, it.name, it.tracks, it.songs) }
        app.jobs.importsChanged()
        db.event("import", user.name, "Fichier CSV importé : ${lists.size} playlist${if (lists.size > 1) "s" else ""}, ${lists.sumOf { it.songs.size + it.tracks.size }} titres")
        JSONObject().put("ids", JSONArray(ids)).put("songs", lists.sumOf { it.songs.size })
    }
    on(HttpMethod.Get, "/api/backup") { Backup(db, user.id).export() }
    on(HttpMethod.Post, "/api/backup") { Backup(db, user.id).import(call.receiveText()).let { (playlists, liked) -> JSONObject().put("playlists", playlists).put("liked", liked) } }
    on(HttpMethod.Post, "/api/trip") {
        val b = body()
        app.jobs.trip(user.id, b.getString("name").take(60), b.getInt("hours").coerceIn(1, 8), b.optJSONArray("seeds")?.let { _ -> b.strings("seeds") })
    }

    // --- Audio et pochettes ---
    on(HttpMethod.Get, "/api/loudness") { JSONObject().put("lufs", app.audio.loudness(param("id")) ?: JSONObject.NULL) }
    on(HttpMethod.Get, "/api/audio") {
        val id = param("id")
        if (!isTrackId(id)) throw Fail(HttpStatusCode.BadRequest, "Titre inconnu")
        val audio = app.audio.open(id, user.name)
        var start = 0L
        var end = audio.size - 1
        val range = call.request.headers[HttpHeaders.Range]?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it.trim()) }
        if (range != null) {
            val (from, to) = range.destructured
            if (from.isEmpty()) start = maxOf(0, audio.size - to.toLong()) else { start = from.toLong(); if (to.isNotEmpty()) end = minOf(end, to.toLong()) }
            if (start > end) {
                call.response.header(HttpHeaders.ContentRange, "bytes */${audio.size}")
                throw Fail(HttpStatusCode.RequestedRangeNotSatisfiable, "Position hors du fichier")
            }
            call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/${audio.size}")
        }
        call.response.header(HttpHeaders.AcceptRanges, "bytes")
        call.response.header(HttpHeaders.CacheControl, "private, max-age=86400")
        app.audio.reading(id) {
            call.respondBytesWriter(ContentType.parse(audio.mime), if (range != null) HttpStatusCode.PartialContent else HttpStatusCode.OK, end - start + 1) {
                RandomAccessFile(audio.file, "r").use { file ->
                    val buffer = ByteArray(64 * 1024)
                    var position = start
                    while (position <= end) {
                        // Pendant le téléchargement, on attend que la suite soit écrite.
                        val n = minOf(buffer.size.toLong(), minOf(audio.available(position), end + 1) - position).toInt()
                        file.seek(position)
                        file.readFully(buffer, 0, n)
                        writeFully(buffer, 0, n)
                        position += n
                    }
                }
            }
        }
        Sent
    }
    on(HttpMethod.Get, "/api/cover") {
        val url = param("u").toHttpUrlOrNull()?.takeIf { it.isHttps && it.host.isUnder(coverHosts) } ?: throw Fail(HttpStatusCode.BadRequest, "Adresse d'image inconnue")
        val name = MessageDigest.getInstance("SHA-1").digest(url.toString().toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(app.covers, name)
        val bytes = if (file.isFile) file.readBytes() else {
            app.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw Fail(HttpStatusCode.NotFound, "Image introuvable")
                r.body.source().let { s -> s.request(MAX_COVER + 1); if (s.buffer.size > MAX_COVER) throw Fail(HttpStatusCode.BadGateway, "Image trop lourde"); s.readByteArray() }
            }.also { File(app.covers, "$name.tmp").apply { writeBytes(it) }.renameTo(file) }
        }
        val type = when {
            bytes.size > 3 && bytes[0] == 0x89.toByte() -> ContentType.Image.PNG
            bytes.size > 12 && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> ContentType("image", "webp")
            else -> ContentType.Image.JPEG
        }
        call.response.header(HttpHeaders.CacheControl, "private, max-age=31536000, immutable")
        call.respondBytes(bytes, type)
        Sent
    }
}

/** Sortes d'erreurs que les clients signalent. */
private val ERROR_KINDS = setOf("connexion", "son", "bluetooth", "autorisation", "stockage", "synchro", "plantage", "autre")
private const val MAX_COVER = 5L * 1024 * 1024
