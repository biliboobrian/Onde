package app.onde.server

import app.onde.data.Track
import app.onde.data.isTrackId
import app.onde.data.sourceName
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Synchronisation d'un compte avec l'app Android, qui garde sa propre copie de la bibliothèque et fonctionne sans
 * réseau. L'app envoie ce qu'elle a fait depuis sa dernière visite, opération par opération et dans l'ordre, puis
 * reçoit l'état du compte, qu'elle recopie. À sa première connexion, sa bibliothèque est fusionnée avec celle du compte.
 */
class Sync(private val app: Onde, private val user: User) {
    private val db = app.db

    private fun JSONObject.track(): Track? {
        val id = optString("id")
        if (!isTrackId(id)) return null
        val cover = optString("cover").take(600).takeIf { it.startsWith("https://") }.orEmpty()
        return Track(id, optString("title").take(300), optString("artist").take(300), optInt("duration").coerceIn(0, 86_400), cover)
    }
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map(::getJSONObject)
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map(::getString)
    private fun meta(key: String) = db.query("SELECT value FROM meta WHERE key = ?", key) { it.getString(1) }.firstOrNull()
    private fun setMeta(key: String, value: String) = db.update("INSERT OR REPLACE INTO meta(key, value) VALUES (?, ?)", key, value)
    private fun mine(track: Track) {
        db.remember(listOf(track))
        db.update("INSERT OR IGNORE INTO user_tracks(user, track) VALUES (?, ?)", user.id, track.id)
    }
    private fun mixId() = db.query("SELECT mix_id FROM users WHERE id = ?", user.id) { it.getLong(1) }.first()

    /** État complet du compte. [known] est l'empreinte du dernier état reçu par l'app : s'il n'a pas changé, rien n'est renvoyé. */
    fun state(known: String?): JSONObject {
        val tracks = db.libraryTracks(user.id).map {
            JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("duration", it.duration).put("cover", it.cover)
                .put("likedAt", it.likedAt).put("offline", it.offline).put("playedAt", it.playedAt).put("plays", it.plays)
        }
        val playlists = db.query("SELECT id, name, offline, created, origin FROM playlists WHERE user = ? ORDER BY id", user.id) {
            JSONObject().put("id", it.getLong(1)).put("name", it.getString(2)).put("offline", it.getInt(3) != 0).put("created", it.getLong(4)).put("origin", it.getString(5) ?: "")
        }.onEach { p -> p.put("tracks", JSONArray(db.query("SELECT track FROM playlist_tracks WHERE playlist = ? ORDER BY position", p.getLong("id")) { it.getString(1) })) }
        val blocked = db.query("SELECT key, label, created FROM blocked WHERE user = ? ORDER BY created", user.id) {
            JSONObject().put("key", it.getString(1)).put("label", it.getString(2)).put("created", it.getLong(3))
        }
        val state = JSONObject().put("user", user.name).put("settings", app.settings(user.id)).put("mixId", mixId())
            .put("tracks", JSONArray(tracks)).put("playlists", JSONArray(playlists)).put("blocked", JSONArray(blocked))
        val rev = MessageDigest.getInstance("SHA-1").digest(state.toString().toByteArray()).joinToString("") { "%02x".format(it) }
        return if (rev == known) JSONObject().put("rev", rev).put("unchanged", true) else state.put("rev", rev)
    }

    /**
     * Applique les opérations de l'appareil [device], chacune numérotée : une opération déjà reçue (réponse perdue,
     * renvoi) est ignorée. Une opération illisible est passée, pour ne pas bloquer celles qui suivent.
     */
    fun push(device: String, ops: JSONArray) = db.tx {
        val key = "sync:${user.id}:$device"
        var last = meta(key)?.toLongOrNull() ?: 0
        for (op in ops.objects()) {
            val seq = op.optLong("seq")
            if (seq <= last) continue
            runCatching { apply(device, op) }
            last = seq
        }
        setMeta(key, last.toString())
        Unit
    }

    /** Playlist visée : celle du serveur si l'app la connaît, sinon celle que cet appareil a créée sous son numéro local. */
    private fun playlist(device: String, op: JSONObject): Long? =
        if (op.has("pl")) op.getLong("pl").takeIf { db.owns(user.id, it) }
        else db.query("SELECT id FROM playlists WHERE user = ? AND origin = ?", user.id, "$device:${op.getLong("local")}") { it.getLong(1) }.firstOrNull()

    private fun apply(device: String, op: JSONObject) {
        val track = op.optJSONObject("track")?.track()
        when (op.getString("t")) {
            "like" -> track?.let {
                mine(it)
                db.update("UPDATE user_tracks SET liked_at = ? WHERE user = ? AND track = ?", if (op.getBoolean("liked")) op.getLong("at") else 0, user.id, it.id)
            }
            "offline" -> track?.let { db.setOffline(user.id, it, op.getBoolean("offline")) }
            "played" -> track?.let {
                mine(it)
                db.update("UPDATE user_tracks SET played_at = MAX(played_at, ?), plays = plays + 1 WHERE user = ? AND track = ?", op.getLong("at"), user.id, it.id)
            }
            "history.clear" -> db.clearHistory(user.id)
            "block" -> db.block(user.id, op.getString("key").take(600), op.getString("label").take(600))
            "unblock" -> db.unblock(user.id, op.getString("key"))
            "settings" -> mergeSettings(op.getJSONObject("settings"), overwrite = true)
            // L'app télécharge ses titres elle-même : le serveur n'en garde que la trace, pour l'administrateur.
            "downloaded" -> track?.let { db.event("download", user.name, "${it.title} · ${it.artist} (${sourceName(it.id)}, ${megabytes(op.optLong("size"))}) — par l'app Android") }
            "pl.create" -> if (playlist(device, op) == null) {
                val id = db.createPlaylist(user.id, op.getString("name").trim().take(200).ifEmpty { "Playlist" }, offline = op.optBoolean("offline"))
                db.update("UPDATE playlists SET origin = ? WHERE id = ?", "$device:${op.getLong("local")}", id)
            }
            else -> {
                val id = playlist(device, op) ?: return
                when (op.getString("t")) {
                    "pl.rename" -> op.getString("name").trim().take(200).takeIf { it.isNotEmpty() }?.let { db.rename(id, it) }
                    "pl.offline" -> db.setPlaylistOffline(id, op.getBoolean("offline"))
                    "pl.delete" -> if (id != mixId()) db.deletePlaylist(id)
                    "pl.add" -> db.addToPlaylist(id, op.optJSONArray("tracks").objects().mapNotNull { it.track() })
                    "pl.remove" -> db.removeFromPlaylist(id, op.getString("id"))
                    "pl.order" -> db.reorder(id, op.optJSONArray("ids").strings())
                }
            }
        }
    }

    private fun mergeSettings(new: JSONObject, overwrite: Boolean) {
        val merged = app.settings(user.id)
        new.keys().forEach { if (overwrite || !merged.has(it)) merged.put(it, new.get(it)) }
        val text = merged.toString()
        if (text.length <= 20_000) db.update("UPDATE users SET settings = ? WHERE id = ?", text, user.id)
    }

    /**
     * Première connexion de l'appareil [device] à ce compte : sa bibliothèque s'ajoute à celle du compte, sans rien
     * retirer. Favoris, playlists (complétées si le nom existe déjà) et titres écartés sont réunis, les écoutes
     * s'additionnent. Les réglages du compte priment ; ceux de l'app ne comblent que les manques. Une reconnexion du même
     * appareil ne recompte pas ses écoutes : le compte garde le plus grand des deux nombres.
     */
    fun merge(device: String, body: JSONObject) = db.tx {
        val key = "merged:${user.id}:$device"
        val first = meta(key) == null
        val known = HashMap<String, Track>()
        for (t in body.optJSONArray("tracks").objects()) {
            val track = t.track() ?: continue
            known[track.id] = track
            val liked = t.optLong("likedAt"); val played = t.optLong("playedAt"); val plays = t.optInt("plays").coerceIn(0, 1_000_000)
            if (liked == 0L && played == 0L && plays == 0 && !t.optBoolean("offline")) { db.remember(listOf(track)); continue }
            mine(track)
            db.update(
                """UPDATE user_tracks SET liked_at = CASE WHEN liked_at > 0 THEN liked_at ELSE ? END, offline = MAX(offline, ?),
                   played_at = MAX(played_at, ?), plays = ${if (first) "plays + ?" else "MAX(plays, ?)"} WHERE user = ? AND track = ?""",
                liked, t.optBoolean("offline"), played, plays, user.id, track.id,
            )
        }
        val existing = db.playlists(user.id).associate { it.name to it.id }.toMutableMap()
        for (p in body.optJSONArray("playlists").objects()) {
            val name = p.getString("name").trim().take(200)
            if (name.isEmpty()) continue
            val id = existing.getOrPut(name) { db.createPlaylist(user.id, name) }
            db.addToPlaylist(id, p.optJSONArray("tracks").strings().mapNotNull(known::get))
            if (p.optBoolean("offline")) db.setPlaylistOffline(id, true)
        }
        body.optJSONArray("blocked").objects().forEach { db.block(user.id, it.getString("key").take(600), it.getString("label").take(600)) }
        body.optJSONObject("settings")?.let { mergeSettings(it, overwrite = false) }
        setMeta(key, System.currentTimeMillis().toString())
        db.event("login", user.name, if (first) "App Android reliée au compte : bibliothèques fusionnées" else "App Android reliée de nouveau au compte")
    }
}
