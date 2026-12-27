package app.onde.data

import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** Un identifiant de titre lisible : les 11 caractères d'une vidéo YouTube, « sc:artiste:titre » pour SoundCloud, « bc:artiste:titre » pour Bandcamp, ou « am:numéro:artiste:titre » pour Audiomack. */
internal fun isTrackId(id: String) =
    Regex("[\\w-]{11}").matches(id) || Regex("(sc|bc):[^:\\s]+:[^:\\s]+").matches(id) || Regex("am:\\d+:[^:\\s]+:[^:\\s]+").matches(id)

/** Export et import de la bibliothèque dans un fichier JSON. Le mix du jour, [mixId], n'est pas exporté : il est refait chaque nuit. */
class Backup(private val library: LibraryDao, private val mixId: Long) {
    data class Summary(val playlists: Int, val liked: Int)

    private suspend fun saved() = library.playlists().first().filter { it.id != mixId }

    suspend fun isEmpty() = saved().isEmpty() && library.liked().first().isEmpty()

    suspend fun export(): String {
        val playlists = saved().reversed().map { p ->
            JSONObject().put("name", p.name).put("offline", p.offline).put("tracks", write(library.playlistTracks(p.id).first()))
        }
        val blocked = library.blocked().first().map { JSONObject().put("key", it.key).put("label", it.label) }
        return JSONObject().put("app", "onde").put("version", 1)
            .put("playlists", JSONArray(playlists))
            .put("liked", write(library.liked().first()))
            .put("blocked", JSONArray(blocked))
            .toString(1)
    }

    /** Ajoute le contenu du fichier à l'existant, sans rien supprimer. Une playlist du même nom est complétée. */
    suspend fun import(text: String): Summary {
        val root = JSONObject(text)
        require(root.optString("app") == "onde") { "Ce fichier n'est pas une sauvegarde d'Onde" }
        val playlists = root.optJSONArray("playlists").objects()
        val existing = library.playlists().first().associate { it.name to it.id }.toMutableMap()
        for (p in playlists) {
            val name = p.getString("name")
            val id = existing.getOrPut(name) { library.createPlaylist(name) }
            library.addToPlaylist(id, read(p.optJSONArray("tracks")))
            if (p.optBoolean("offline")) library.setPlaylistOffline(id, true)
        }
        val liked = read(root.optJSONArray("liked"))
        val already = library.liked().first().mapTo(HashSet()) { it.id }
        // Le plus récent est en tête : on ajoute à rebours pour garder l'ordre.
        liked.reversed().filter { it.id !in already }.forEach { library.setLiked(it, true) }
        root.optJSONArray("blocked").objects().forEach { library.block(Blocked(it.getString("key"), it.getString("label"))) }
        return Summary(playlists.size, liked.size)
    }

    private fun write(tracks: List<Track>) = JSONArray(tracks.map {
        JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("duration", it.duration).put("cover", it.cover)
    })

    private fun read(array: JSONArray?) = array.objects().mapNotNull {
        val id = it.optString("id")
        if (!isTrackId(id)) null
        else Track(id, it.optString("title"), it.optString("artist"), it.optInt("duration"), it.optString("cover"))
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map(::getJSONObject)
}
