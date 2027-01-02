package app.onde.server

import app.onde.data.Audiomack
import app.onde.data.Bandcamp
import app.onde.data.Hearthis
import app.onde.data.Catalog
import app.onde.data.Imports
import app.onde.data.Providers
import app.onde.data.Radios
import app.onde.data.SoundCloud
import app.onde.data.YouTube
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticFiles
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.matchContentType
import io.ktor.server.plugins.compression.minimumSize
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Point d'accès unique aux composants du serveur. */
class Onde(val data: File, cacheLimitMb: Long, setupToken: String?, audioDir: File? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    val db = Db(File(data.apply { mkdirs() }, "onde.db"))
    val covers = File(data, "covers").apply { mkdirs() }

    val youtube = YouTube(http)
    val soundcloud = SoundCloud(http)
    /** Clé et secret que le site d'Audiomack publie dans ses scripts, relus s'ils sont refusés. */
    val audiomack = Audiomack(http, { meta("audiomackKey")?.let { key -> meta("audiomackSecret")?.let { key to it } } }, { setMeta("audiomackKey", it?.first); setMeta("audiomackSecret", it?.second) })
    val bandcamp = Bandcamp(http)
    val hearthis = Hearthis(http)
    val stations = app.onde.data.Stations(http)
    val nowPlaying = NowPlaying(http)
    val imports = Imports(http, youtube, soundcloud, audiomack, bandcamp, hearthis)
    /** Taille que le cache audio ne dépasse pas, en octets : celle que l'administrateur a réglée, sinon celle du lancement. */
    @Volatile var cacheLimit = (meta("cacheLimitMb")?.toLongOrNull() ?: cacheLimitMb) * 1024 * 1024
        private set
    /** Dossier des fichiers audio : dans les données, sauf s'il est placé ailleurs (un autre disque, par exemple). */
    val audioDir = audioDir ?: File(data, "audio")
    val audio = AudioStore(this.audioDir, db, http, { cacheLimit }, youtube, soundcloud, audiomack, bandcamp, hearthis, scope)
    val auth = Auth(db, setupToken)
    val jobs = Jobs(this)

    private val catalogs = ConcurrentHashMap<Int, Catalog>()
    private val notices = ConcurrentHashMap<Long, MutableList<String>>()

    private fun meta(key: String) = db.query("SELECT value FROM meta WHERE key = ?", key) { it.getString(1) }.firstOrNull()
    private fun setMeta(key: String, value: String?) {
        if (value == null) db.update("DELETE FROM meta WHERE key = ?", key) else db.update("INSERT OR REPLACE INTO meta(key, value) VALUES (?, ?)", key, value)
    }

    /** Change la taille du cache audio, et retire aussitôt ce qui dépasse. */
    fun setCacheLimit(mb: Long, by: String) {
        setMeta("cacheLimitMb", mb.toString())
        cacheLimit = mb * 1024 * 1024
        db.event("cache", by, "Taille du cache audio réglée à ${megabytes(cacheLimit)}")
        audio.trim()
    }

    fun settings(user: Long): JSONObject =
        JSONObject(db.query("SELECT settings FROM users WHERE id = ?", user) { it.getString(1) }.firstOrNull() ?: "{}")

    /** Fournisseurs que le compte a activés ; YouTube si tout est décoché. */
    fun providers(user: Long): Providers = settings(user).let { s ->
        val sc = s.optBoolean("soundcloud", true); val am = s.optBoolean("audiomack", true); val bc = s.optBoolean("bandcamp", true)
        val ha = s.optBoolean("hearthis", true)
        val yt = s.optBoolean("youtube", true) || !(sc || am || bc || ha)
        object : Providers {
            override val youtube = yt; override val soundcloud = sc; override val audiomack = am; override val bandcamp = bc; override val hearthis = ha
        }
    }

    /** Un catalogue par combinaison de fournisseurs, partagé entre les comptes qui ont fait le même choix. */
    fun catalog(user: Long): Catalog = providers(user).let { p ->
        val mask = (if (p.youtube) 1 else 0) or (if (p.soundcloud) 2 else 0) or (if (p.audiomack) 4 else 0) or (if (p.bandcamp) 8 else 0) or (if (p.hearthis) 16 else 0)
        catalogs.getOrPut(mask) { Catalog(youtube, soundcloud, audiomack, bandcamp, hearthis, p) }
    }

    fun radios(user: Long) = Radios(catalog(user)) { db.blockedKeys(user) }

    /** Message bref, remis au compte à sa prochaine visite. */
    fun notify(user: Long, text: String) { notices.getOrPut(user) { mutableListOf() }.let { synchronized(it) { it += text } } }
    fun takeNotices(user: Long): List<String> = notices[user]?.let { synchronized(it) { it.toList().also { _ -> it.clear() } } }.orEmpty()
}

fun main() {
    val env = System.getenv()
    // Les fournisseurs répondent dans la langue demandée.
    Locale.setDefault(Locale.forLanguageTag(env["ONDE_LOCALE"] ?: "fr-FR"))
    val data = File(env["DATA_DIR"] ?: "data")
    val static = File(env["STATIC_DIR"] ?: "web/dist")
    val audioDir = env["AUDIO_DIR"]?.takeIf { it.isNotBlank() }?.let(::File)
    val app = Onde(data, env["CACHE_LIMIT_MB"]?.toLongOrNull() ?: 20_000, env["ADMIN_SETUP_TOKEN"], audioDir)
    app.jobs.start()
    val port = env["PORT"]?.toIntOrNull() ?: 8000
    LoggerFactory.getLogger("onde").info("Onde écoute sur le port {} ; données dans {}, musique dans {}", port, data.absolutePath, app.audioDir.absolutePath)
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        install(Compression) {
            gzip {
                matchContentType(ContentType.Application.Json, ContentType.Text.Any, ContentType.Application.JavaScript, ContentType.Image.SVG)
                minimumSize(1024)
            }
        }
        routing {
            api(app)
            if (static.isDirectory) staticFiles("/", static) {
                default("index.html")
                // Les fichiers d'/assets portent une empreinte dans leur nom ; le reste (page, service worker) se revalide.
                cacheControl { file -> listOf(if (file.parentFile.name == "assets") CacheControl.MaxAge(365 * 24 * 3600) else CacheControl.NoCache(null)) }
            }
        }
    }.start(wait = true)
}
