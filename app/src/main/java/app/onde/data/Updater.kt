package app.onde.data

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.FileProvider
import app.onde.BuildConfig
import app.onde.OndeApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** [notes] résume les changements de toutes les versions parues depuis celle qui est installée. */
data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class Ready(val release: Release, val apk: File) : UpdateState
    /** [release] est null si c'est la vérification elle-même qui a échoué. */
    data class Failed(val release: Release?, val message: String) : UpdateState
}

/** Cherche la dernière release GitHub (hors préversions), télécharge son APK et ouvre l'installateur d'Android. */
class Updater(private val context: Context, private val http: OkHttpClient, private val settings: Settings, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutable
    /** Vrai quand la fenêtre de mise à jour doit être affichée. */
    val prompt = MutableStateFlow(false)
    private var job: Job? = null
    private val folder = context.cacheDir.resolve("updates")

    /** Version remise à plus tard, jusqu'au prochain lancement. */
    @Volatile private var postponed: String? = null
    private var checkedAt = 0L

    /**
     * À chaque ouverture, silencieux s'il n'y a rien de nouveau. [launch] distingue un vrai lancement d'un simple
     * retour dans l'app, où l'on ne vérifie qu'une fois par heure et sans reproposer une version remise à plus tard.
     */
    fun checkOnOpen(launch: Boolean) {
        if (BuildConfig.DEBUG || !settings.autoUpdate.value || prompt.value) return
        if (launch) postponed = null
        else if (SystemClock.elapsedRealtime() - checkedAt < 3600_000L) return
        // Déjà téléchargée : inutile de redemander à GitHub.
        if (state.value is UpdateState.Ready) { if (launch) prompt.value = true } else check(manual = false)
    }

    fun check(manual: Boolean = true) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            mutable.value = UpdateState.Checking
            mutable.value = try {
                val release = latest()
                checkedAt = SystemClock.elapsedRealtime()
                if (release == null || !isNewer(release.version, BuildConfig.VERSION_NAME)) {
                    folder.deleteRecursively()
                    UpdateState.UpToDate
                } else {
                    if (manual || release.version != postponed) prompt.value = true
                    UpdateState.Available(release)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) UpdateState.Failed(null, "Vérification impossible : regarde ta connexion") else UpdateState.Idle
            }
        }
    }

    /** « Plus tard » : la version sera reproposée au prochain lancement, et reste accessible dans les réglages. */
    fun postpone(release: Release) { postponed = release.version; prompt.value = false }

    fun download(release: Release) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            mutable.value = UpdateState.Downloading(release, 0f)
            try {
                val apk = fetch(release)
                mutable.value = UpdateState.Ready(release, apk)
                launch(Dispatchers.Main) { install(apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                (context.applicationContext as OndeApp).errors.report("connexion", "Téléchargement de la mise à jour échoué", e)
                mutable.value = UpdateState.Failed(release, e.message ?: "Téléchargement interrompu")
            }
        }
    }

    /** Android demande confirmation, et refuse l'APK s'il n'est pas signé avec la même clé. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun latest(): Release? {
        val request = Request.Builder().url("https://api.github.com/repos/${BuildConfig.REPOSITORY}/releases?per_page=50")
            .header("Accept", "application/vnd.github+json").build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub a répondu ${r.code}")
            val all = JSONArray(r.body.string())
            val stable = (0 until all.length()).map(all::getJSONObject).filter { !it.getBoolean("prerelease") && !it.getBoolean("draft") }
            val json = stable.reduceOrNull { a, b -> if (isNewer(b.version, a.version)) b else a } ?: return null
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            return Release(
                version = json.version,
                notes = summary(stable.map { it.version to it.optString("body") }, BuildConfig.VERSION_NAME),
                url = apk.getString("browser_download_url"),
                size = apk.getLong("size"),
                sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        }
    }

    private suspend fun fetch(release: Release): File {
        folder.deleteRecursively()
        folder.mkdirs()
        val target = folder.resolve("Onde-${release.version}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(release.url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Téléchargement impossible (${r.code})")
            val input = r.body.byteStream()
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    done += n
                    mutable.value = UpdateState.Downloading(release, (done.toFloat() / release.size).coerceIn(0f, 1f))
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (target.length() != release.size || (release.sha256 != null && release.sha256 != actual)) {
            target.delete()
            throw IOException("Fichier incomplet ou altéré, réessaie")
        }
        return target
    }

    private val JSONObject.version get() = getString("tag_name").removePrefix("v")

    companion object {
        private fun cleanNotes(body: String) = body.lines()
            .filterNot { "Full Changelog" in it || it.startsWith("<!--") }
            .joinToString("\n") { it.trimStart('#', ' ').replace("**", "").replace(Regex("^[-*] "), "• ") }.trim()

        /** Réunit les notes des [releases] (version et texte) plus récentes que [current], la dernière en premier. */
        fun summary(releases: List<Pair<String, String>>, current: String): String {
            val missed = releases.filter { isNewer(it.first, current) }
                .sortedWith { a, b -> if (isNewer(a.first, b.first)) -1 else if (isNewer(b.first, a.first)) 1 else 0 }
                .map { it.first to cleanNotes(it.second) }.filter { it.second.isNotEmpty() }
            return (missed.singleOrNull()?.second ?: missed.joinToString("\n\n") { "Version ${it.first}\n${it.second}" }).take(4000)
        }

        /** Compare les numéros un à un : 1.10.0 est plus récent que 1.9.2. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
                if (diff != 0) return diff > 0
            }
            // À numéros égaux, la version finale remplace sa préversion.
            return '-' in current && '-' !in candidate
        }
    }
}
