package app.onde.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder

/** Titre décrit par un autre service, à retrouver sur YouTube. [duration] en secondes, 0 si inconnue. */
data class SongRef(val title: String, val artist: String, val duration: Int)

/** Playlist lue ailleurs : [tracks] si elle vient de YouTube, de SoundCloud, d'Audiomack, de Bandcamp ou de hearthis.at, [songs] sinon. */
data class ImportedList(
    val name: String, val songs: List<SongRef> = emptyList(), val tracks: List<Track> = emptyList(), val truncated: Boolean = false,
)

/** Erreur dont le message est destiné à l'utilisateur. */
class ImportException(message: String) : IOException(message)

/** Lit une playlist d'un autre service, à partir de son lien ou d'un fichier CSV. */
class Imports(private val http: OkHttpClient, private val youtube: YouTube, private val soundcloud: SoundCloud, private val audiomack: Audiomack, private val bandcamp: Bandcamp, private val hearthis: Hearthis) {
    suspend fun fromLink(text: String): ImportedList {
        val link = findLink(text) ?: throw ImportException("Colle le lien d'une playlist Deezer, Spotify, YouTube, SoundCloud, Audiomack, Bandcamp ou hearthis.at")
        val list = when (link) {
            is Link.YouTube -> youtube.playlist("https://www.youtube.com/playlist?list=${link.id}").let { (info, tracks) -> ImportedList(info.name, tracks = tracks) }
            is Link.SoundCloud -> soundcloud.playlist(link.url).let { (info, tracks) -> ImportedList(info.name, tracks = tracks) }
            is Link.Audiomack -> audiomack.playlist(link.url).let { (info, tracks) -> ImportedList(info.name, tracks = tracks) }
            is Link.Bandcamp -> bandcamp.playlist(link.url).let { (info, tracks) -> ImportedList(info.name, tracks = tracks) }
            is Link.Hearthis -> hearthis.playlist(link.url).let { (info, tracks) -> ImportedList(info.name, tracks = tracks) }
            is Link.Short -> when (val target = expand(link.url)) {
                is Link.Deezer -> deezer(target)
                is Link.Spotify -> spotify(target)
                else -> throw ImportException("Ce lien ne mène pas à une playlist")
            }
            is Link.Deezer -> deezer(link)
            is Link.Spotify -> spotify(link)
            Link.NotAPlaylist -> throw ImportException("Ce lien mène à un titre ou à une page, pas à une playlist")
        }
        if (list.songs.isEmpty() && list.tracks.isEmpty()) throw ImportException("Cette playlist est vide ou privée")
        return list
    }

    private suspend fun deezer(link: Link.Deezer): ImportedList {
        fun check(json: JSONObject) = json.also { if (it.has("error")) throw ImportException("Playlist introuvable sur Deezer. Vérifie qu'elle est publique.") }
        val base = "https://api.deezer.com/${link.kind}/${link.id}"
        val name = check(JSONObject(get(base).second)).getString("title")
        val songs = mutableListOf<SongRef>()
        while (songs.size < MAX) {
            val page = check(JSONObject(get("$base/tracks?limit=100&index=${songs.size}").second))
            val found = deezerSongs(page.getJSONArray("data"))
            songs += found
            if (found.isEmpty() || songs.size >= page.optInt("total")) break
        }
        return ImportedList(name, songs)
    }

    /** Spotify n'ouvre son interface officielle qu'aux développeurs : on lit la page prévue pour l'intégration dans un site. */
    private suspend fun spotify(link: Link.Spotify) =
        spotifyList(get("https://open.spotify.com/embed/${link.kind}/${link.id}").second)

    /** Suit un lien de partage court ; Spotify y répond par une page et non par une redirection. */
    private suspend fun expand(url: String): Link? {
        val (final, body) = get(url)
        return listOf(final, URLDecoder.decode(final, "UTF-8"), body).firstNotNullOfOrNull { text -> findLink(text)?.takeIf { it is Link.Deezer || it is Link.Spotify } }
    }

    private suspend fun get(url: String): Pair<String, String> = runInterruptible(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (r.code == 404) throw ImportException("Playlist introuvable. Vérifie qu'elle est publique.")
            if (!r.isSuccessful) throw ImportException("Le service a répondu par une erreur (${r.code}), réessaie plus tard")
            r.request.url.toString() to r.body.string()
        }
    }

    companion object {
        private const val MAX = 3000
        const val SPOTIFY_LIMIT = 100
    }
}

sealed interface Link {
    data class Deezer(val kind: String, val id: String) : Link
    data class Spotify(val kind: String, val id: String) : Link
    data class YouTube(val id: String) : Link
    data class SoundCloud(val url: String) : Link
    data class Audiomack(val url: String) : Link
    data class Bandcamp(val url: String) : Link
    data class Hearthis(val url: String) : Link
    data class Short(val url: String) : Link
    data object NotAPlaylist : Link
}

private val deezerLink = Regex("https?://(?:www\\.)?deezer\\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?(playlist|album)/(\\d+)", RegexOption.IGNORE_CASE)
private val spotifyLink = Regex("https?://open\\.spotify\\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]{22})")
private val youtubeLink = Regex("https?://(?:www\\.|m\\.|music\\.)?(?:youtube\\.com|youtu\\.be)/[^\\s\"]*?[?&]list=([\\w-]+)")
private val soundcloudLink = Regex("https?://(?:www\\.|m\\.)?soundcloud\\.com/[\\w-]+/sets/[\\w-]+")
private val audiomackLink = Regex("https?://(?:www\\.)?audiomack\\.com/[\\w-]+/(?:album|playlist)/[\\w-]+")
private val bandcampLink = Regex("https?://[\\w-]+\\.bandcamp\\.com/album/[\\w-]+")
private val hearthisLink = Regex("https?://(?:www\\.)?hearthis\\.at/(?:[\\w.-]+/)?set/[\\w.-]+")
private val shortLink = Regex("https?://(?:link\\.deezer\\.com|deezer\\.page\\.link|spotify\\.link|spotify\\.app\\.link)/[\\w/?=&%.-]+")
private val knownSite = Regex("https?://(?:[a-z]+\\.)?(?:deezer\\.com|spotify\\.com|youtube\\.com|youtu\\.be|soundcloud\\.com|audiomack\\.com|bandcamp\\.com|hearthis\\.at)/", RegexOption.IGNORE_CASE)

/** Trouve le lien dans un texte collé ou partagé, qui contient souvent une phrase autour. */
fun findLink(text: String): Link? {
    deezerLink.find(text)?.let { return Link.Deezer(it.groupValues[1].lowercase(), it.groupValues[2]) }
    spotifyLink.find(text)?.let { return Link.Spotify(it.groupValues[1], it.groupValues[2]) }
    youtubeLink.find(text)?.let { return Link.YouTube(it.groupValues[1]) }
    soundcloudLink.find(text)?.let { return Link.SoundCloud(it.value) }
    audiomackLink.find(text)?.let { return Link.Audiomack(it.value) }
    bandcampLink.find(text)?.let { return Link.Bandcamp(it.value) }
    hearthisLink.find(text)?.let { return Link.Hearthis(it.value) }
    shortLink.find(text)?.let { return Link.Short(it.value) }
    return if (knownSite.containsMatchIn(text)) Link.NotAPlaylist else null
}

fun deezerSongs(data: JSONArray) = (0 until data.length()).map(data::getJSONObject).map {
    SongRef(it.getString("title"), it.getJSONObject("artist").getString("name"), it.optInt("duration"))
}

fun spotifyList(page: String): ImportedList {
    val json = Regex("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL).find(page)?.groupValues?.get(1)
        ?: throw ImportException("Spotify a changé son site. Passe par un fichier CSV en attendant une mise à jour.")
    val entity = JSONObject(json).optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")?.optJSONObject("data")?.optJSONObject("entity")
        ?: throw ImportException("Playlist introuvable sur Spotify. Vérifie qu'elle est publique.")
    val list = entity.optJSONArray("trackList") ?: JSONArray()
    val songs = (0 until list.length()).map(list::getJSONObject).map {
        // Les artistes sont séparés par une virgule et une espace insécable.
        SongRef(it.getString("title"), it.optString("subtitle").replace('\u00a0', ' '), it.optInt("duration") / 1000)
    }
    return ImportedList(entity.optString("name").ifBlank { "Playlist Spotify" }, songs, truncated = songs.size >= Imports.SPOTIFY_LIMIT)
}

/** Lit l'export CSV d'Exportify, TuneMyMusic ou équivalent. Une colonne « Playlist name » donne plusieurs playlists. */
fun csvLists(text: String, fileName: String): List<ImportedList> {
    val content = text.removePrefix("\uFEFF")
    val header = content.lineSequence().firstOrNull().orEmpty()
    val rows = csvRows(content, listOf(',', ';', '\t').maxBy { sep -> header.count { it == sep } })
    val names = rows.firstOrNull().orEmpty().map { it.trim().lowercase() }
    fun column(vararg options: String) = options.firstNotNullOfOrNull { o -> names.indexOf(o).takeIf { it >= 0 } }
    val title = column("track name", "title", "titre", "song", "song name", "track", "name", "nom")
    val artist = column("artist name(s)", "artist name", "artist", "artists", "artiste", "artistes")
    if (title == null || artist == null) throw ImportException("Ce fichier n'a pas de colonnes « titre » et « artiste » reconnues")
    val duration = column("duration (ms)", "track duration (ms)", "duration", "durée", "time", "total time")
    val playlist = column("playlist name", "playlist")
    val lists = LinkedHashMap<String, MutableList<SongRef>>()
    for (row in rows.drop(1)) {
        val name = row.getOrNull(title)?.trim().orEmpty()
        if (name.isEmpty()) continue
        val list = playlist?.let(row::getOrNull)?.trim().orEmpty().ifEmpty { fileName }
        lists.getOrPut(list) { mutableListOf() } +=
            SongRef(name, row.getOrNull(artist)?.trim().orEmpty(), csvSeconds(duration?.let(row::getOrNull).orEmpty(), duration?.let(names::get).orEmpty()))
    }
    if (lists.isEmpty()) throw ImportException("Ce fichier ne contient aucun titre")
    return lists.map { (name, songs) -> ImportedList(name, songs) }
}

private fun csvSeconds(value: String, column: String): Int {
    val text = value.trim()
    if (':' in text) return text.split(':').fold(0) { total, part -> total * 60 + (part.trim().toDoubleOrNull()?.toInt() ?: return 0) }
    val number = text.toDoubleOrNull() ?: return 0
    return (if ("ms" in column || number > 20_000) number / 1000 else number).toInt()
}

/** Découpe un CSV en respectant les guillemets, qui peuvent contenir séparateurs et retours à la ligne. */
private fun csvRows(text: String, separator: Char): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endCell() { row += cell.toString(); cell.clear() }
    fun endRow() { endCell(); if (row.any { it.isNotBlank() }) rows += row; row = mutableListOf() }
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
            quoted -> cell.append(c)
            c == separator -> endCell()
            c == '\n' -> endRow()
            c != '\r' -> cell.append(c)
        }
        i++
    }
    endRow()
    return rows
}
