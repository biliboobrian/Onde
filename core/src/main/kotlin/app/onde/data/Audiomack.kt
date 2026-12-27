package app.onde.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val PREFIX = "am:"
private const val SITE = "https://audiomack.com"
private const val API = "https://api.audiomack.com/v1"

/** Les titres Audiomack ont pour identifiant « am:numéro:artiste:titre » : le numéro sert à la lecture, le reste à l'adresse publique. */
fun isAudiomack(id: String) = id.startsWith(PREFIX)

/** Adresse publique d'un titre Audiomack. */
fun audiomackUrl(id: String) = id.split(':').let { "$SITE/${it.getOrElse(2) { "" }}/song/${it.getOrElse(3) { "" }}" }

private val listLink = Regex("audiomack\\.com/([\\w-]+)/(album|playlist)/([\\w-]+)")
private val scriptLink = Regex("/_next/static/chunks/[^\"'\\\\]+\\.js")
private val keyInScript = Regex("API_CONSUMER_KEY:\"([^\"]+)\"")
private val secretInScript = Regex("API_CONSUMER_SECRET:\"([^\"]+)\"")
private val expiry = Regex("[?&]Expires=(\\d+)")

/**
 * Tout ce qui parle à Audiomack passe par ici. Le site n'a pas de pages lisibles telles quelles : on interroge
 * la même API que lui, avec la clé d'application qu'il publie dans ses scripts. Elle est lue sur le site, puis
 * gardée par [save] ; [saved] la redonne au lancement suivant.
 */
class Audiomack(
    private val http: OkHttpClient,
    private val saved: () -> Pair<String, String>? = { null },
    private val save: (Pair<String, String>?) -> Unit = {},
) {
    private val sources = ConcurrentHashMap<String, AudioSource>()
    private var keys: Pair<String, String>? = null
    private val random = SecureRandom()

    /** Titres, albums ou playlists ; rien pour les vidéos. Les titres indisponibles dans le pays sont écartés. */
    suspend fun search(query: String, filter: SearchFilter): SearchResults = io {
        fun find(show: String) = get("search", "q" to query, "show" to show, "limit" to "20").optJSONArray("results").objects()
        when (filter) {
            SearchFilter.Songs -> SearchResults(tracks = find("songs").mapNotNull { track(it) }.distinctBy { it.id })
            SearchFilter.Albums -> SearchResults(playlists = find("albums").mapNotNull { list(it, "album") })
            SearchFilter.Playlists -> SearchResults(playlists = find("playlists").mapNotNull { list(it, "playlist") })
            else -> SearchResults()
        }
    }

    /** Photo du compte de l'artiste [name], s'il existe. */
    suspend fun picture(name: String): String? = io {
        get("search", "q" to name, "show" to "artists", "limit" to "5").optJSONArray("results").objects()
            .firstOrNull { artistKey(it.optString("name")) == artistKey(name) }?.optString("image")?.ifEmpty { null }
    }

    suspend fun playlist(url: String): Pair<RemotePlaylist, List<Track>> = io {
        val (owner, kind, slug) = listLink.find(url)?.destructured ?: throw IOException("Lien Audiomack inconnu")
        val info = get(if (kind == "album") "music/album/$owner/$slug" else "playlist/$owner/$slug").getJSONObject("results")
        val cover = info.optString("image")
        val tracks = info.optJSONArray("tracks").objects().mapNotNull { track(it, cover, owner) }.distinctBy { it.id }
        RemotePlaylist(url, info.optString("title"), authorOf(info), cover) to tracks
    }

    /**
     * Titres similaires à [id], sans [id] lui-même. Audiomack ne propose de titres similaires qu'aux comptes
     * connectés : ce sont ici les autres titres du même artiste.
     */
    suspend fun radio(id: String): List<Track> = io {
        val owner = id.split(':').getOrNull(2) ?: return@io emptyList()
        get("artist/$owner/uploads", "limit" to "40").optJSONArray("results").objects()
            .mapNotNull { track(it) }.filter { it.id != id && it.isSong() }.distinctBy { it.id }
    }

    /** URL du flux audio (bloquant). [itag] impose la qualité déjà entamée dans le cache : 2 pour la haute, 1 sinon. */
    fun audio(id: String, itag: Int?, highQuality: Boolean): AudioSource {
        sources[id]?.let {
            if (it.expiresAt > System.currentTimeMillis() && (itag == null || it.itag == itag)) return it
        }
        val number = id.split(':').getOrNull(1) ?: throw IOException("Identifiant Audiomack inconnu")
        fun ask(high: Boolean): AudioSource {
            val url = get("music/play/$number", "environment" to "desktop-web", "hq" to high.toString()).optString("signedUrl")
            if (url.isEmpty()) throw IOException("Aucun flux audio pour ce titre")
            val expire = expiry.find(url)?.groupValues?.get(1)?.toLongOrNull()
            val expiresAt = expire?.let { it * 1000 - 2 * 60_000 } ?: (System.currentTimeMillis() + 10 * 60_000)
            return AudioSource(url, if ("/hq/" in url) 2 else 1, expiresAt)
        }
        var source = ask(if (itag != null) itag == 2 else highQuality)
        if (itag != null && source.itag != itag) source = ask(itag != 2)
        if (itag != null && source.itag != itag) throw FormatGoneException()
        return source.also { sources[id] = it }
    }

    fun forgetAudio(id: String) { sources.remove(id) }

    private fun authorOf(json: JSONObject): String =
        json.optJSONObject("artist")?.optString("name") ?: json.optJSONObject("uploader")?.optString("name")?.ifEmpty { null } ?: json.optString("artist")

    /** [cover] et [owner] complètent les titres d'un album, qui ne les répètent pas. */
    private fun track(json: JSONObject, cover: String = "", owner: String = ""): Track? {
        if (json.optString("type", "song") != "song" || json.optBoolean("geo_restricted")) return null
        val number = json.optString("id").ifEmpty { json.optString("song_id") }.takeIf { it.toLongOrNull() != null } ?: return null
        val who = json.optJSONObject("uploader")?.optString("url_slug").orEmpty().ifEmpty { json.optString("uploader_url_slug") }.clean().ifEmpty { owner }
        val slug = json.optString("url_slug").clean()
        if (who.isEmpty() || slug.isEmpty()) return null
        return Track(
            id = "$PREFIX$number:$who:$slug",
            title = json.optString("title"),
            artist = json.optString("artist").ifEmpty { json.optJSONObject("uploader")?.optString("name").orEmpty() },
            duration = json.optString("duration").toIntOrNull()?.coerceAtLeast(0) ?: 0,
            cover = json.optString("image").clean().ifEmpty { cover },
        )
    }

    private fun list(json: JSONObject, kind: String): RemotePlaylist? {
        if (json.optBoolean("geo_restricted")) return null
        val owner = (json.optJSONObject("uploader") ?: json.optJSONObject("artist"))?.optString("url_slug").orEmpty()
        val slug = json.optString("url_slug")
        if (owner.isEmpty() || slug.isEmpty()) return null
        return RemotePlaylist("$SITE/$owner/$kind/$slug", json.optString("title"), authorOf(json), json.optString("image").clean())
    }

    /** org.json rend « null » pour une valeur nulle. */
    private fun String.clean() = if (this == "null") "" else this

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

    /** Appel signé comme le fait le site (OAuth 1.0, HMAC-SHA1). Une clé refusée est relue une fois sur le site. */
    private fun get(path: String, vararg params: Pair<String, String>): JSONObject {
        repeat(2) { attempt ->
            val (key, secret) = credentials()
            val url = "$API/$path"
            val all = params.toMap() + mapOf(
                "oauth_consumer_key" to key, "oauth_signature_method" to "HMAC-SHA1", "oauth_version" to "1.0",
                "oauth_timestamp" to (System.currentTimeMillis() / 1000).toString(),
                "oauth_nonce" to (1..32).map { NONCE[random.nextInt(NONCE.length)] }.joinToString(""),
            )
            val query = all.toSortedMap().map { "${encode(it.key)}=${encode(it.value)}" }.joinToString("&")
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec("${encode(secret)}&".toByteArray(), "HmacSHA1")) }
            val signature = Base64.getEncoder().encodeToString(mac.doFinal("GET&${encode(url)}&${encode(query)}".toByteArray()))
            val request = Request.Builder().url("$url?$query&oauth_signature=${encode(signature)}")
                .header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
            http.newCall(request).execute().use { r ->
                val text = r.body.string()
                if (r.isSuccessful) return JSONObject(text)
                if (r.code == 429) throw RateLimitedException()
                if (r.code == 401 && attempt == 0) { forgetKeys(); return@repeat }
                throw IOException(if (r.code == 403) "Ce titre n'est pas disponible sur Audiomack dans ton pays" else "Audiomack a répondu ${r.code}")
            }
        }
        throw IOException("Audiomack refuse la clé de son propre site")
    }

    @Synchronized private fun forgetKeys() { keys = null; save(null) }

    /** Clé et secret de l'application web, cherchés dans les scripts de la page d'accueil. */
    @Synchronized private fun credentials(): Pair<String, String> {
        (keys ?: saved())?.let { keys = it; return it }
        val scripts = scriptLink.findAll(text(SITE)).map { it.value }.distinct().toList()
        val pool = Executors.newFixedThreadPool(6)
        try {
            val found = pool.invokeAll(scripts.map { script ->
                Callable {
                    runCatching { text(SITE + script) }.getOrNull()?.let { js ->
                        val key = keyInScript.find(js)?.groupValues?.get(1)
                        val secret = secretInScript.find(js)?.groupValues?.get(1)
                        if (key != null && secret != null) key to secret else null
                    }
                }
            }).firstNotNullOfOrNull { it.get() } ?: throw IOException("Clé Audiomack introuvable : le site a changé")
            keys = found
            save(found)
            return found
        } finally {
            pool.shutdownNow()
        }
    }

    private fun text(url: String): String = http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use {
        if (!it.isSuccessful) throw IOException("Audiomack a répondu ${it.code}")
        it.body.string()
    }

    /** Encodage RFC 3986, exigé par la signature. */
    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

    private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO) { block() }

    private companion object { const val NONCE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" }
}
