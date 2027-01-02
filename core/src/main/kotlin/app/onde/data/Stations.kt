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
/** Pays proposés pour les stations les plus écoutées (codes à deux lettres) ; tous ceux que l'annuaire connaît. */
val STATION_COUNTRIES = ("FR BE CH LU MC CA US GB IE DE AT NL ES PT IT GR DK SE NO FI IS PL CZ SK HU RO BG HR RS SI BA UA RU EE LV LT TR IL LB " +
    "MA DZ TN EG SN CI CM ML BF CD MG RE GP MQ HT ZA NG GH KE ET BR AR CL CO MX PE UY VE CU DO JM AU NZ JP KR CN TW HK IN PK ID TH VN PH SG MY AE SA IR " +
    "EC GT UG BO KW PY HN NP MD SV CR PA LK AL CY AF PR NI MK ZM KZ AO TZ BY MW XK ME AZ GE TT BD IQ SY SR MT MZ CW JO ZW AW NA MO CV QA BJ BH AD BB OM TG KH GY BS AM UM SD MU MM FJ DM YE RW BI MN KG GD VA LY LC UZ PS GU FO " +
    "AS NC KY BQ BM VC TL GN BZ KP IM VI LR AQ KM GF BW AG SM PF GL GI CG AI TJ SC LI CF YT VG SL MV LA KN GW GA FK ER VU TM TD SX SO NE LS JE GG BN TO TF SS SH PM PG IO GQ GM CX BT WS WF TC ST PW NU MS MR MP MH MF KI FM CK CC").split(' ')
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

/**
 * Titre qu'une station annonce diffuser, nettoyé. Null quand l'annonce est vide (« - ») ou ne fait que répéter
 * le nom de la station [station] : mieux vaut alors ne rien afficher.
 */
fun liveTitle(raw: String?, station: String): String? {
    val title = raw.orEmpty().replace(Regex("\\s+"), " ").trim().trim('-', '–', '|', ' ')
    if (title.none { it.isLetterOrDigit() }) return null
    val fold = { text: String -> text.lowercase().filter { it.isLetterOrDigit() } }
    val t = fold(title); val s = fold(station)
    // « Artiste - Titre » est toujours gardé, même si le nom de la station s'y retrouve.
    if (" - " !in title && s.length >= 3 && (t in s || s in t)) return null
    return title.take(200)
}

/** Annuaire des radios en direct : radio-browser.info, un annuaire libre tenu par ses utilisateurs. */
class Stations(private val http: OkHttpClient) {
    /**
     * [secure] : seulement les flux en https, les seuls qu'une page en https peut lire. [hls] faux écarte les flux
     * découpés en segments, que tous les navigateurs ne lisent pas.
     */
    suspend fun search(query: String, secure: Boolean = false, hls: Boolean = true) = list("name" to query.trim(), secure, hls)

    /** Stations les plus écoutées du pays [country] (code à deux lettres). */
    suspend fun popular(country: String, secure: Boolean = false, hls: Boolean = true) = list("countrycode" to country.uppercase(), secure, hls)

    private suspend fun list(filter: Pair<String, String>, secure: Boolean, hls: Boolean): List<Station> = runInterruptible(Dispatchers.IO) {
        var failure: IOException? = null
        for (server in SERVERS) {
            try { return@runInterruptible read(server, filter, secure, hls) } catch (e: IOException) { failure = e }
        }
        throw failure!!
    }

    private fun read(server: String, filter: Pair<String, String>, secure: Boolean, hls: Boolean): List<Station> {
        val url = "https://$server.api.radio-browser.info/json/stations/search".toHttpUrl().newBuilder()
            .addQueryParameter(filter.first, filter.second).addQueryParameter("hidebroken", "true")
            .apply { if (secure) addQueryParameter("is_https", "true") }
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
            if ((secure && !stream.startsWith("https://")) || (!hls && s.optInt("hls") == 1)) return@mapNotNull null
            // Les étiquettes décrivent le genre ; celles qui ne parlent que du format n'apprennent rien.
            val tags = s.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() && it.length <= 20 && it.lowercase() !in FORMATS }.take(2)
            val detail = (tags + s.optString("country").trim().removePrefix("The ")).filter { it.isNotEmpty() }.joinToString(" · ")
            Station.of(Station(PREFIX + s.getString("stationuuid"), name, stream, s.optString("favicon"), detail, s.optInt("hls") == 1).json())
                ?.let { (name.lowercase() + "|" + s.optString("countrycode")) to it }
        // L'annuaire liste souvent plusieurs flux d'une même station : on garde le plus écouté.
        }.distinctBy { it.first }.map { it.second }
    }
}
