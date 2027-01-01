package app.onde.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.onde.playback.EQ_BANDS
import app.onde.playback.EqPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class ThemeMode(val label: String) { System("Système"), Dark("Sombre"), Light("Clair") }

/** Réglage persistant, observable depuis l'interface comme depuis le service. */
class Pref<T>(private val prefs: SharedPreferences, private val write: SharedPreferences.Editor.(T) -> Unit, initial: T) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<T> = state
    /** Appelé quand l'utilisateur change le réglage, pas quand sa valeur arrive du compte. */
    var onSet: ((T) -> Unit)? = null
    var value: T
        get() = state.value
        set(v) { load(v); onSet?.invoke(v) }

    /** Prend la valeur venue du compte, sans la lui renvoyer. */
    fun load(v: T) { if (state.value != v) { state.value = v; prefs.edit { write(v) } } }
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun bool(key: String, default: Boolean) = Pref(prefs, { putBoolean(key, it) }, prefs.getBoolean(key, default))

    /**
     * Réglages qui suivent le compte, sous le même nom et la même forme que sur le site. Ceux de l'appareil n'en font
     * pas partie : taille du cache, titres préchargés, qualité, mises à jour, sauvegardes.
     */
    private class Shared(val key: String, val read: () -> Any, val load: (JSONObject) -> Unit)
    private val sharedPrefs = ArrayList<Shared>()
    /** Reçoit chaque réglage partagé que l'utilisateur change. */
    var onShared: ((String, Any) -> Unit)? = null
    private fun <T> Pref<T>.share(key: String, write: (T) -> Any, read: (JSONObject) -> T?) = also { p ->
        sharedPrefs += Shared(key, { write(p.value) }) { json -> if (json.has(key)) runCatching { read(json) }.getOrNull()?.let(p::load) }
        p.onSet = { onShared?.invoke(key, write(it)) }
    }
    private fun shared(key: String, default: Boolean) = bool(key, default).share(key, { it }) { it.getBoolean(key) }

    /** Valeur actuelle de tous les réglages partagés. */
    fun shared() = JSONObject().also { json -> sharedPrefs.forEach { json.put(it.key, it.read()) } }
    /** Applique les réglages du compte. */
    fun loadShared(json: JSONObject) = sharedPrefs.forEach { it.load(json) }
    private fun int(key: String, default: Int) = Pref(prefs, { putInt(key, it) }, prefs.getInt(key, default))

    val cacheLimitMb = int("cacheLimitMb", 2048)
    val prefetchCount = int("prefetchCount", 10)
    val prefetchOnMobile = bool("prefetchOnMobile", true)
    val offlineFallback = shared("offlineFallback", true)
    /** Propre à l'appareil, comme tout ce qui décide des téléchargements. */
    val keepLikedOffline = bool("keepLikedOffline", false)
    val autoplay = shared("autoplay", true)
    val evenVolume = shared("evenVolume", true)
    val crossfade = shared("crossfade", true)
    val equalizer = shared("equalizer", false)
    /** Gain de chaque bande, en décibels. */
    val eqGains = Pref<List<Int>>(prefs, { putString("eqGains", it.joinToString(",")) },
        prefs.getString("eqGains", "")!!.split(",").mapNotNull { it.toIntOrNull() }.takeIf { it.size == EQ_BANDS.size } ?: EqPreset.Flat.gains)
        .share("eqGains", { JSONArray(it) }) { json -> json.getJSONArray("eqGains").let { a -> List(a.length()) { i -> Math.round(a.getDouble(i)).toInt() } }.takeIf { it.size == EQ_BANDS.size } }
    val highQuality = bool("highQuality", true)
    /** Fournisseurs interrogés par les recherches et les radios ; au moins un reste actif. */
    val youtube = shared("youtube", true)
    val soundcloud = shared("soundcloud", true)
    val audiomack = shared("audiomack", true)
    val bandcamp = shared("bandcamp", true)
    val hearthis = shared("hearthis", true)
    val providers = object : Providers {
        override val youtube get() = this@Settings.youtube.value
        override val soundcloud get() = this@Settings.soundcloud.value
        override val audiomack get() = this@Settings.audiomack.value
        override val bandcamp get() = this@Settings.bandcamp.value
        override val hearthis get() = this@Settings.hearthis.value
    }
    /** Clé et secret que le site d'Audiomack publie dans ses scripts, relus s'ils sont refusés. */
    var audiomackKeys: Pair<String, String>?
        get() = prefs.getString("audiomackKey", null)?.let { key -> prefs.getString("audiomackSecret", null)?.let { key to it } }
        set(v) = prefs.edit { putString("audiomackKey", v?.first); putString("audiomackSecret", v?.second) }
    val amoled = shared("amoled", false)
    val coverColors = shared("coverColors", true)
    val autoUpdate = bool("autoUpdate", true)
    private fun long(key: String, default: Long) = Pref(prefs, { putLong(key, it) }, prefs.getLong(key, default))
    val dailyMix = shared("dailyMix", true)
    /** Playlist du mix du jour, et date de sa dernière préparation. */
    val mixId = long("mixId", -1)
    val mixAt = long("mixAt", 0)
    /** Dossier des sauvegardes automatiques, vide si elles sont désactivées. */
    val backupFolder = Pref<String>(prefs, { putString("backupFolder", it) }, prefs.getString("backupFolder", "")!!)
    val backupAt = long("backupAt", 0)
    val backupFailed = bool("backupFailed", false)
    val theme = Pref<ThemeMode>(prefs, { putInt("theme", it.ordinal) }, ThemeMode.entries[prefs.getInt("theme", 1)])
        .share("theme", { it.name.lowercase() }) { json -> ThemeMode.entries.find { it.name.equals(json.getString("theme"), true) } }
    val searches = Pref<List<String>>(prefs, { putString("searches", it.joinToString("\n")) },
        prefs.getString("searches", "")!!.split("\n").filter { it.isNotBlank() })
        .share("searches", { JSONArray(it) }) { json -> json.getJSONArray("searches").let { a -> List(a.length()) { i -> a.getString(i) } } }

    /** Radios en direct enregistrées. Elles suivent le compte avec les réglages, dont le serveur limite la taille. */
    val stations = Pref<List<Station>>(prefs, { putString("stations", JSONArray(it.map(Station::json)).toString()) },
        runCatching { Station.list(JSONArray(prefs.getString("stations", "[]"))) }.getOrDefault(emptyList()))
        .share("stations", { JSONArray(it.map(Station::json)) }) { json -> Station.list(json.getJSONArray("stations")).take(MAX_STATIONS) }

    /** Pays des stations proposées (code à deux lettres) ; vide : celui de l'appareil. Propre à l'appareil. */
    val stationCountry = Pref<String>(prefs, { putString("stationCountry", it) }, prefs.getString("stationCountry", "")!!)

    /** Enregistre ou retire [station]. Faux si la liste est pleine. */
    fun toggleStation(station: Station): Boolean {
        val saved = stations.value
        if (saved.any { it.id == station.id }) stations.value = saved.filter { it.id != station.id }
        else if (saved.size >= MAX_STATIONS) return false
        else stations.value = saved + station
        return true
    }

    fun addSearch(q: String) { searches.value = (listOf(q) + searches.value.filter { !it.equals(q, true) }).take(12) }

    companion object { const val MAX_STATIONS = 30 }

    data class SavedQueue(val ids: List<String>, val index: Int, val position: Long, val radio: String?)

    var queue: SavedQueue
        get() = SavedQueue(
            prefs.getString("queue", "")!!.split(",").filter { it.isNotEmpty() },
            prefs.getInt("queueIndex", 0), prefs.getLong("queuePosition", 0), prefs.getString("queueRadio", null),
        )
        set(q) = prefs.edit {
            putString("queue", q.ids.joinToString(",")); putInt("queueIndex", q.index)
            putLong("queuePosition", q.position); putString("queueRadio", q.radio)
        }
}
