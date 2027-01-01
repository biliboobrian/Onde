package app.onde.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private const val PREFIX = "live:"

/** Miroirs de l'annuaire, essayés dans l'ordre. */
private val SERVERS = listOf("de1", "de2", "fi1")
private val FORMATS = setOf("hls", "m3u8", "aac", "aac+", "mp3", "ogg", "opus", "flac", "stream", "streaming")

/** Une station de radio en direct : un flux continu, sans début ni fin. [hls] : flux découpé en segments (m3u8). */
data class Station(val id: String, val name: String, val url: String, val logo: String, val detail: String, val hls: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("logo", logo).put("detail", detail).put("hls", hls)

    companion object {
        fun of(json: JSONObject): Station? {
            val id = json.optString("id"); val url = json.optString("url")
            if (!isStation(id) || !(url.startsWith("http://") || url.startsWith("https://"))) return null
            return Station(id, json.optString("name").take(120), url.take(400), json.optString("logo").take(300), json.optString("detail").take(120), json.optBoolean("hls"))
        }

        fun list(array: JSONArray): List<Station> = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::of) }
    }
}

/** Les stations ont pour identifiant « live:numéro », d'après leur numéro dans l'annuaire : ce ne sont pas des titres. */
fun isStation(id: String) = id.startsWith(PREFIX)

/** Annuaire des radios en direct : radio-browser.info, un annuaire libre tenu par ses utilisateurs. */
class Stations(private val http: OkHttpClient) {
    suspend fun search(query: String) = list("name" to query.trim())

    /** Stations les plus écoutées du pays [country] (code à deux lettres). */
    suspend fun popular(country: String) = list("countrycode" to country.uppercase())

    private suspend fun list(filter: Pair<String, String>): List<Station> = runInterruptible(Dispatchers.IO) {
        var failure: IOException? = null
        for (server in SERVERS) {
            try { return@runInterruptible read(server, filter) } catch (e: IOException) { failure = e }
        }
        throw failure!!
    }

    private fun read(server: String, filter: Pair<String, String>): List<Station> {
        val url = "https://$server.api.radio-browser.info/json/stations/search".toHttpUrl().newBuilder()
            .addQueryParameter(filter.first, filter.second).addQueryParameter("hidebroken", "true")
            .addQueryParameter("order", "clickcount").addQueryParameter("reverse", "true").addQueryParameter("limit", "60").build()
        val text = http.newCall(Request.Builder().url(url).header("User-Agent", "Onde/1.0").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("L'annuaire des radios a répondu ${r.code}")
            r.body.string()
        }
        val found = try { JSONArray(text) } catch (e: Exception) { throw IOException("Réponse illisible de l'annuaire des radios", e) }
        return (0 until found.length()).mapNotNull { i ->
            val s = found.getJSONObject(i)
            val name = s.optString("name").trim()
            val stream = s.optString("url_resolved").ifEmpty { s.optString("url") }
            if (name.isEmpty() || s.optString("stationuuid").isEmpty()) return@mapNotNull null
            // Les étiquettes décrivent le genre ; celles qui ne parlent que du format n'apprennent rien.
            val tags = s.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() && it.length <= 20 && it.lowercase() !in FORMATS }.take(2)
            val detail = (tags + s.optString("country").trim().removePrefix("The ")).filter { it.isNotEmpty() }.joinToString(" · ")
            Station.of(Station(PREFIX + s.getString("stationuuid"), name, stream, s.optString("favicon"), detail, s.optInt("hls") == 1).json())
                ?.let { (name.lowercase() + "|" + s.optString("countrycode")) to it }
        // L'annuaire liste souvent plusieurs flux d'une même station : on garde le plus écouté.
        }.distinctBy { it.first }.map { it.second }
    }
}
