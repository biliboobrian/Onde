package app.onde.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val PREFIX = "ha:"
private const val SITE = "https://hearthis.at"
private const val API = "https://api-v2.hearthis.at"

/** Les titres hearthis.at ont pour identifiant « ha:artiste:titre », d'après leur adresse hearthis.at/artiste/titre. */
fun isHearthis(id: String) = id.startsWith(PREFIX)

/** Adresse publique d'un titre hearthis.at. */
fun hearthisUrl(id: String) = "$SITE/${path(id)}/"

private fun path(id: String) = id.split(':').let { "${it.getOrElse(1) { "" }}/${it.getOrElse(2) { "" }}" }

/** Une playlist s'écrit hearthis.at/set/numéro ou hearthis.at/artiste/set/nom. */
private val setLink = Regex("hearthis\\.at/((?:[\\w.-]+/)?set/[\\w.-]+)")
private val pageTitle = Regex("<title>([^<]*)</title>")
private val pageName = Regex("property=\"og:title\" content=\"([^\"]*)\"")
private val pageImage = Regex("property=\"og:image\" content=\"([^\"]*)\"")
private val entity = Regex("&(amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);")

/** Débit unique : hearthis.at sert un seul MP3 par titre. */
private const val QUALITY = 1

/**
 * Tout ce qui parle à hearthis.at passe par ici, par l'API publique du site. On y trouve surtout des sets de DJ,
 * des remix et des artistes indépendants.
 */
class Hearthis(private val http: OkHttpClient) {
    private val sources = ConcurrentHashMap<String, AudioSource>()

    /**
     * Titres ou playlists : hearthis.at n'a ni vidéos ni albums. Les sets de DJ et les mix, qui durent souvent
     * plus d'une heure et pèsent des dizaines de Mo dans le cache, sont écartés : seuls les titres de la durée
     * d'un morceau sont proposés. Une playlist ouverte par son adresse garde tous ses titres.
     */
    suspend fun search(query: String, filter: SearchFilter): SearchResults = io {
        when (filter) {
            SearchFilter.Songs -> SearchResults(tracks = find(query, "tracks", 40).mapNotNull { track(it) }.filter { it.isSong() }.distinctBy { it.id }.take(20))
            SearchFilter.Playlists -> SearchResults(playlists = find(query, "playlists").mapNotNull { list(it) })
            else -> SearchResults()
        }
    }

    /** Photo du compte de l'artiste [name], s'il existe. */
    suspend fun picture(name: String): String? = io {
        find(name, "user").firstOrNull { artistKey(it.text("username")) == artistKey(name) }?.text("avatar_url")?.ifEmpty { null }
    }

    /** Playlist, à partir de son adresse. L'API ne donne que ses titres : son nom se lit sur sa page. */
    suspend fun playlist(url: String): Pair<RemotePlaylist, List<Track>> = io {
        val set = setLink.find(url)?.groupValues?.get(1) ?: throw IOException("Lien hearthis.at inconnu")
        val tracks = array(get("$API/$set/")).mapNotNull { track(it) }.distinctBy { it.id }
        val page = runCatching { get("$SITE/$set/") }.getOrDefault("")
        val name = pageName.find(page)?.groupValues?.get(1)?.let(::plainText).orEmpty()
        val author = pageTitle.find(page)?.groupValues?.get(1)?.let(::plainText)?.substringBeforeLast(" | ")
            ?.takeIf { " by " in it }?.substringAfterLast(" by ").orEmpty()
        val cover = pageImage.find(page)?.groupValues?.get(1)?.let(::plainText).orEmpty().ifEmpty { tracks.firstOrNull()?.cover.orEmpty() }
        RemotePlaylist("$SITE/$set/", name.ifEmpty { "Playlist hearthis.at" }, author, cover) to tracks
    }

    /** Titres similaires à [id], sans [id] lui-même. */
    suspend fun radio(id: String): List<Track> = io {
        array(get("$API/${path(id)}/related/?count=40")).mapNotNull { track(it) }.filter { it.id != id && it.isSong() }.distinctBy { it.id }
    }

    /**
     * URL du flux audio (bloquant) : un MP3. L'adresse donnée par l'API passe par deux redirections ; on garde
     * celle où elles mènent, pour ne pas les refaire à chaque morceau lu.
     */
    fun audio(id: String, itag: Int?): AudioSource {
        if (itag != null && itag != QUALITY) throw FormatGoneException()
        sources[id]?.let { if (it.expiresAt > System.currentTimeMillis()) return it }
        val stream = JSONObject(get("$API/${path(id)}/")).text("stream_url")
        if (stream.isEmpty()) throw IOException("Aucun flux audio pour ce titre")
        val request = Request.Builder().url(stream).header("User-Agent", USER_AGENT).header("Range", "bytes=0-0").build()
        val direct = http.newCall(request).execute().use { if (it.isSuccessful) it.request.url.toString() else stream }
        return AudioSource(direct, QUALITY, System.currentTimeMillis() + 10 * 60_000).also { sources[id] = it }
    }

    fun forgetAudio(id: String) { sources.remove(id) }

    private fun find(query: String, type: String, count: Int = 20): List<JSONObject> {
        val url = "$API/search".toHttpUrl().newBuilder().addQueryParameter("t", query).addQueryParameter("type", type)
            .addQueryParameter("page", "1").addQueryParameter("count", count.toString()).build()
        return array(get(url.toString()))
    }

    private fun track(json: JSONObject): Track? {
        val user = json.optJSONObject("user") ?: return null
        val who = user.text("permalink")
        val slug = json.text("permalink")
        if (who.isEmpty() || slug.isEmpty() || ':' in who || ':' in slug || json.text("private") == "1") return null
        return Track(
            id = "$PREFIX$who:$slug",
            title = json.text("title"),
            artist = user.text("username"),
            duration = json.text("duration").toIntOrNull()?.coerceAtLeast(0) ?: 0,
            cover = json.text("artwork_url").ifEmpty { json.text("thumb") },
        )
    }

    private fun list(json: JSONObject): RemotePlaylist? {
        val set = setLink.find(json.text("permalink_url"))?.groupValues?.get(1) ?: return null
        if (json.optInt("track_count", 1) == 0) return null
        return RemotePlaylist("$SITE/$set/", json.text("title"), json.optJSONObject("user")?.text("username").orEmpty(), json.text("artwork_url").ifEmpty { json.text("thumb") })
    }

    /** Sans résultat, l'API répond par un objet au lieu d'une liste. */
    private fun array(text: String): List<JSONObject> =
        if (!text.trimStart().startsWith("[")) emptyList() else JSONArray(text).let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }

    /** Champ de texte, sans le « null » d'org.json et avec ses entités HTML décodées. */
    private fun JSONObject.text(key: String) = if (isNull(key)) "" else plainText(optString(key))

    private fun get(url: String): String =
        http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (r.code == 429) throw RateLimitedException()
            if (r.code == 404) throw IOException("Introuvable sur hearthis.at")
            if (!r.isSuccessful) throw IOException("hearthis.at a répondu ${r.code}")
            r.body.string()
        }

    private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO) { block() }
}

/** hearthis.at écrit ses noms comme dans une page web : « Drum &amp; Bass ». */
private fun plainText(s: String) = entity.replace(s) { m ->
    when (val code = m.groupValues[1]) {
        "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
        else -> (if (code.startsWith("#x")) code.drop(2).toIntOrNull(16) else code.drop(1).toIntOrNull())
            ?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: m.value
    }
}.trim()
