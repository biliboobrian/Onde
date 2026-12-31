package app.onde.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.onde.playback.EQ_BANDS
import app.onde.playback.EqPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode(val label: String) { System("Système"), Dark("Sombre"), Light("Clair") }

/** Réglage persistant, observable depuis l'interface comme depuis le service. */
class Pref<T>(private val prefs: SharedPreferences, private val write: SharedPreferences.Editor.(T) -> Unit, initial: T) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<T> = state
    var value: T
        get() = state.value
        set(v) { state.value = v; prefs.edit { write(v) } }
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun bool(key: String, default: Boolean) = Pref(prefs, { putBoolean(key, it) }, prefs.getBoolean(key, default))
    private fun int(key: String, default: Int) = Pref(prefs, { putInt(key, it) }, prefs.getInt(key, default))

    val cacheLimitMb = int("cacheLimitMb", 2048)
    val prefetchCount = int("prefetchCount", 10)
    val prefetchOnMobile = bool("prefetchOnMobile", true)
    val offlineFallback = bool("offlineFallback", true)
    val keepLikedOffline = bool("keepLikedOffline", false)
    val autoplay = bool("autoplay", true)
    val evenVolume = bool("evenVolume", true)
    val crossfade = bool("crossfade", true)
    val equalizer = bool("equalizer", false)
    /** Gain de chaque bande, en décibels. */
    val eqGains = Pref<List<Int>>(prefs, { putString("eqGains", it.joinToString(",")) },
        prefs.getString("eqGains", "")!!.split(",").mapNotNull { it.toIntOrNull() }.takeIf { it.size == EQ_BANDS.size } ?: EqPreset.Flat.gains)
    val highQuality = bool("highQuality", true)
    /** Fournisseurs interrogés par les recherches et les radios ; au moins un reste actif. */
    val youtube = bool("youtube", true)
    val soundcloud = bool("soundcloud", true)
    val audiomack = bool("audiomack", true)
    val bandcamp = bool("bandcamp", true)
    val hearthis = bool("hearthis", true)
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
    val amoled = bool("amoled", false)
    val coverColors = bool("coverColors", true)
    val autoUpdate = bool("autoUpdate", true)
    private fun long(key: String, default: Long) = Pref(prefs, { putLong(key, it) }, prefs.getLong(key, default))
    val dailyMix = bool("dailyMix", true)
    /** Playlist du mix du jour, et date de sa dernière préparation. */
    val mixId = long("mixId", -1)
    val mixAt = long("mixAt", 0)
    /** Dossier des sauvegardes automatiques, vide si elles sont désactivées. */
    val backupFolder = Pref<String>(prefs, { putString("backupFolder", it) }, prefs.getString("backupFolder", "")!!)
    val backupAt = long("backupAt", 0)
    val backupFailed = bool("backupFailed", false)
    val theme = Pref<ThemeMode>(prefs, { putInt("theme", it.ordinal) }, ThemeMode.entries[prefs.getInt("theme", 1)])
    val searches = Pref<List<String>>(prefs, { putString("searches", it.joinToString("\n")) },
        prefs.getString("searches", "")!!.split("\n").filter { it.isNotBlank() })

    fun addSearch(q: String) { searches.value = (listOf(q) + searches.value.filter { !it.equals(q, true) }).take(12) }

    /** Dossier ouvert dans le widget (identifiant et nom), ou null à la racine. */
    var widgetFolder: Pair<String, String>?
        get() = prefs.getString("widgetFolder", null)?.let { it to prefs.getString("widgetFolderName", "")!! }
        set(v) = prefs.edit { putString("widgetFolder", v?.first); putString("widgetFolderName", v?.second) }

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
