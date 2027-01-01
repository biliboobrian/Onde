package app.onde.data

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import app.onde.BuildConfig
import app.onde.OndeApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Erreurs rencontrées par l'app (lecture, Bluetooth, réseau, synchronisation, autorisations, plantages…). Elles sont
 * gardées dans un fichier de l'appareil, une ligne par erreur avec son nombre d'occurrences, puis envoyées au compte
 * quand l'app y est reliée : l'administrateur les lit dans l'historique du site. Sans compte, elles restent ici.
 */
class ErrorLog(private val app: OndeApp) {
    private val file = File(app.filesDir, "errors.json")
    private val prefs = app.getSharedPreferences("errors", Context.MODE_PRIVATE)
    private var pending: Job? = null

    /** Note une erreur. [message] la nomme de façon stable (c'est lui qui regroupe) ; [detail] porte ce qui varie. */
    fun report(kind: String, message: String, detail: String = "") {
        runCatching {
            synchronized(this) {
                val list = read()
                val same = (0 until list.length()).map { list.getJSONObject(it) }.find { it.optString("kind") == kind && it.optString("message") == message }
                val now = System.currentTimeMillis()
                if (same != null) same.put("at", now).put("count", minOf(1000, same.optInt("count", 1) + 1)).apply { if (detail.isNotEmpty()) put("detail", detail.take(600)) }
                else list.put(JSONObject().put("at", now).put("kind", kind).put("message", message.take(200)).put("detail", detail.take(600)).put("count", 1))
                // Les plus anciennes cèdent la place.
                while (list.length() > MAX) list.remove(0)
                file.writeText(list.toString())
            }
        }
        schedule(10_000)
    }

    /** Comme [report], mais une seule fois par installation : pour un refus qui se répéterait à chaque lancement. */
    fun reportOnce(kind: String, message: String, detail: String = "") {
        if (prefs.getBoolean(message, false)) return
        prefs.edit().putBoolean(message, true).apply()
        report(kind, message, detail)
    }

    /** Note une exception, avec l'endroit du code où elle est née. */
    fun report(kind: String, message: String, error: Throwable, detail: String = "") =
        report(kind, message, listOf(detail, describe(error)).filter { it.isNotEmpty() }.joinToString(" · "))

    /** Un plantage se note avant que l'app ne se ferme ; il partira au prochain lancement. */
    fun start() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val root = generateSequence(error) { it.cause }.last()
            report("plantage", "${root.javaClass.simpleName} : ${root.message ?: "sans message"}".take(200), describe(error))
            previous?.uncaughtException(thread, error)
        }
        app.scope.launch { app.account.state.collect { if (it != null) schedule(5_000) } }
        app.scope.launch { app.network.flow.collect { if (it.online) schedule(5_000) } }
    }

    private fun schedule(wait: Long) {
        pending?.cancel()
        pending = app.scope.launch(Dispatchers.IO) { delay(wait); runCatching { flush() } }
    }

    private fun flush() {
        if (app.account.state.value == null || !app.network.online) return
        val sent = synchronized(this) { read() }
        if (sent.length() == 0) return
        try {
            app.account.send("/api/errors", JSONObject().put("client", "android").put("version", BuildConfig.VERSION_NAME)
                .put("device", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}").put("errors", sent))
        } catch (e: AccountException) {
            // Serveur injoignable ou session fermée : nouvel essai plus tard. Autre refus (serveur trop ancien) : inutile d'insister.
            if (e.status == 0 || e.status == 401 || e.status >= 500) return
        }
        synchronized(this) {
            // Ce qui a été noté pendant l'envoi reste en attente.
            val counts = (0 until sent.length()).map { sent.getJSONObject(it) }.associate { (it.optString("kind") + it.optString("message")) to it.optInt("count", 1) }
            val left = JSONArray()
            val now = read()
            for (i in 0 until now.length()) now.getJSONObject(i).let { e ->
                val rest = e.optInt("count", 1) - (counts[e.optString("kind") + e.optString("message")] ?: 0)
                if (rest > 0) left.put(e.put("count", rest))
            }
            if (left.length() == 0) file.delete() else file.writeText(left.toString())
        }
    }

    private fun read(): JSONArray = runCatching { JSONArray(file.readText()) }.getOrDefault(JSONArray())

    /** Sortie audio en cours : une erreur de son n'a pas le même sens sur une enceinte Bluetooth. */
    fun output(): String {
        val devices = runCatching { (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        val external = devices.firstOrNull { it.type in BLUETOOTH } ?: devices.firstOrNull { it.type in WIRED }
        return when {
            external == null -> "haut-parleur"
            external.type in BLUETOOTH -> "Bluetooth (${external.productName})"
            else -> "sortie filaire (${external.productName})"
        }
    }
    fun onBluetooth() = output().startsWith("Bluetooth")

    companion object {
        private const val MAX = 40
        private val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID)
        private val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_HDMI)

        /** La cause première et les lignes du code d'Onde par où elle est passée. */
        fun describe(error: Throwable): String {
            val causes = generateSequence(error) { it.cause }.toList()
            val chain = causes.joinToString(" ← ") { "${it.javaClass.simpleName}${it.message?.let { m -> " : ${m.take(120)}" } ?: ""}" }
            val where = causes.last().stackTrace.filter { it.className.startsWith("app.onde") }.take(3).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
                .ifEmpty { causes.last().stackTrace.take(2).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" } }
            return listOf(chain, where).filter { it.isNotEmpty() }.joinToString(" · ").take(600)
        }
    }
}
