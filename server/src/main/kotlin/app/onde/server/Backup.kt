package app.onde.server

import app.onde.data.Track
import app.onde.data.isTrackId
import io.ktor.http.HttpStatusCode
import org.json.JSONArray
import org.json.JSONObject

/**
 * Export et import de la bibliothèque d'un compte, dans le même fichier JSON que l'app Android : une sauvegarde
 * de l'une se relit dans l'autre. Le mix du jour n'est pas exporté : il est refait chaque nuit.
 */
class Backup(private val db: Db, private val user: Long) {
    private fun saved(): List<PlaylistSummary> {
        val mix = db.query("SELECT mix_id FROM users WHERE id = ?", user) { it.getLong(1) }.first()
        return db.playlists(user).filter { it.id != mix }
    }

    fun export(): String {
        val playlists = saved().reversed().map { p ->
            JSONObject().put("name", p.name).put("offline", p.offline).put("tracks", write(db.playlistTracks(user, p.id)))
        }
        val blocked = db.blocked(user).map { JSONObject().put("key", it.key).put("label", it.label) }
        return JSONObject().put("app", "onde").put("version", 1)
            .put("playlists", JSONArray(playlists)).put("liked", write(db.liked(user))).put("blocked", JSONArray(blocked))
            .toString(1)
    }

    /** Ajoute le contenu du fichier à l'existant, sans rien supprimer. Une playlist du même nom est complétée. Renvoie le nombre de playlists et de favoris lus. */
    fun import(text: String): Pair<Int, Int> = db.tx {
        val root = JSONObject(text)
        if (root.optString("app") != "onde") throw Fail(HttpStatusCode.BadRequest, "Ce fichier n'est pas une sauvegarde d'Onde")
        val playlists = root.optJSONArray("playlists").objects()
        val existing = db.playlists(user).associate { it.name to it.id }.toMutableMap()
        for (p in playlists) {
            val name = p.getString("name")
            val id = existing.getOrPut(name) { db.createPlaylist(user, name) }
            db.addToPlaylist(id, read(p.optJSONArray("tracks")))
            if (p.optBoolean("offline")) db.setPlaylistOffline(id, true)
        }
        val liked = read(root.optJSONArray("liked"))
        val already = db.likedIds(user).toHashSet()
        // Le plus récent est en tête : on ajoute à rebours pour garder l'ordre.
        liked.reversed().filter { it.id !in already }.forEachIndexed { i, t ->
            db.setLiked(user, t, true)
            // Tous ajoutés dans la même milliseconde : un écart artificiel conserve leur ordre.
            db.update("UPDATE user_tracks SET liked_at = liked_at + ? WHERE user = ? AND track = ?", i, user, t.id)
        }
        root.optJSONArray("blocked").objects().forEach { db.block(user, it.getString("key"), it.getString("label")) }
        playlists.size to liked.size
    }

    private fun write(tracks: List<Track>) = JSONArray(tracks.map {
        JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("duration", it.duration).put("cover", it.cover)
    })

    private fun read(array: JSONArray?) = array.objects().mapNotNull {
        val id = it.optString("id")
        if (!isTrackId(id)) null else Track(id, it.optString("title"), it.optString("artist"), it.optInt("duration"), it.optString("cover"))
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map(::getJSONObject)
}
