package app.onde

import android.app.Application
import androidx.room.Room
import app.onde.data.Account
import app.onde.data.Audiomack
import app.onde.data.AutoBackup
import app.onde.data.Bandcamp
import app.onde.data.Hearthis
import app.onde.data.Catalog
import app.onde.data.Db
import app.onde.data.ErrorLog
import app.onde.data.Imports
import app.onde.data.LibraryDao
import app.onde.data.MIGRATION_1_2
import app.onde.data.MIGRATION_2_3
import app.onde.data.MIGRATION_3_4
import app.onde.data.Radios
import app.onde.data.Stations
import app.onde.data.Settings
import app.onde.data.SoundCloud
import app.onde.data.Updater
import app.onde.data.YouTube
import app.onde.playback.AudioCache
import app.onde.playback.DailyMixWorker
import app.onde.playback.DownloadWorker
import app.onde.playback.Loudness
import app.onde.playback.NetworkMonitor
import app.onde.playback.PlayerConnection
import app.onde.playback.Sleep
import app.onde.playback.Trips
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.util.concurrent.TimeUnit

/** Point d'accès unique aux composants de l'app (tout vit dans un seul processus). */
class OndeApp : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    lateinit var settings: Settings private set
    lateinit var library: LibraryDao private set
    lateinit var network: NetworkMonitor private set
    val youtube by lazy { YouTube(http) }
    val soundcloud by lazy { SoundCloud(http) }
    val audiomack by lazy { Audiomack(http, { settings.audiomackKeys }, { settings.audiomackKeys = it }) }
    val bandcamp by lazy { Bandcamp(http) }
    val hearthis by lazy { Hearthis(http) }
    val imports by lazy { Imports(http, youtube, soundcloud, audiomack, bandcamp, hearthis) }
    val catalog by lazy { Catalog(youtube, soundcloud, audiomack, bandcamp, hearthis, settings.providers) }
    val radios by lazy { Radios(catalog) { library.blockedKeys() } }
    val stations by lazy { Stations(http) }
    val loudness by lazy { Loudness(cache) }
    val trips by lazy { Trips(this) }
    val cache by lazy { AudioCache(this) }
    val autoBackup by lazy { AutoBackup(this) }
    val account by lazy { Account(this) }
    /** Erreurs rencontrées par l'app, envoyées au compte pour l'historique de l'administrateur. */
    val errors by lazy { ErrorLog(this) }
    val updater by lazy { Updater(this, http, settings, scope) }
    val player by lazy { PlayerConnection(this) }

    /** Nom de la radio en cours, ou null si la file est une simple liste. */
    val radio = MutableStateFlow<String?>(null)
    /** Titre que la station en direct annonce diffuser, quand elle le dit. */
    val liveTitle = MutableStateFlow<String?>(null)
    /** Minuteur de sommeil, appliqué par le service de lecture. */
    val sleep = MutableStateFlow<Sleep?>(null)
    /** Texte de départ de la fenêtre d'import, ou null si elle est fermée. */
    val importRequest = MutableStateFlow<String?>(null)
    /** Messages brefs à afficher à l'utilisateur. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        library = Room.databaseBuilder(this, Db::class.java, "library.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().library()
        network = NetworkMonitor(this)
        account.start()
        errors.start()
        // Reliée à un compte, l'app reçoit le mix que le serveur prépare pour lui : elle ne fait plus le sien.
        scope.launch { combine(settings.dailyMix.flow, account.state) { on, linked -> on && linked == null }.distinctUntilChanged().collect { DailyMixWorker.schedule(this@OndeApp, it) } }
        scope.launch { settings.backupFolder.flow.collect { AutoBackup.schedule(this@OndeApp, it.isNotEmpty()) } }
        scope.launch {
            settings.keepLikedOffline.flow.flatMapLatest { library.pinnedIds(it) }
                .map { it.toSet() }.distinctUntilChanged()
                .collect { pinned ->
                    cache.setPinned(pinned)
                    if (pinned.any { !cache.isComplete(it) }) DownloadWorker.start(this@OndeApp)
                }
        }
    }

    // Grand cache d'images, pour garder les pochettes sans réseau.
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        .diskCache {
            DiskCache.Builder().directory(filesDir.resolve("covers").toOkioPath()).maxSizeBytes(300L * 1024 * 1024).build()
        }
        .crossfade(true)
        .build()
}
