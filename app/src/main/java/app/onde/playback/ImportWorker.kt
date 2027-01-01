package app.onde.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import app.onde.OndeApp
import app.onde.R
import app.onde.data.RateLimitedException
import app.onde.data.SearchFilter
import app.onde.data.SongRef
import app.onde.data.Track
import app.onde.data.matchIn
import app.onde.data.searchText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * Cherche sur YouTube, un par un, les titres des playlists importées. La liste est en base : le travail reprend
 * où il en était après une coupure de réseau ou la fermeture de l'app.
 */
class ImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as OndeApp

    override suspend fun doWork(): Result {
        var found = 0
        var missing = 0
        var errors = 0
        while (true) {
            val wanted = app.library.nextWanted() ?: break
            // Refusé si l'app est en arrière-plan ; le travail continue alors sans notification.
            runCatching { setForeground(info(app.library.wantedCount())) }
            val song = SongRef(wanted.title, wanted.artist, wanted.duration)
            val match: Track? = try {
                song.matchIn(app.catalog.search(song.searchText(), SearchFilter.Songs).tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is RateLimitedException) {
                    app.messages.tryEmit("YouTube limite ta connexion : l'import reprendra tout seul")
                    app.errors.report("connexion", "YouTube limite la connexion pendant un import")
                    return Result.retry()
                }
                // Une panne générale ne doit pas faire passer toute la liste pour introuvable.
                if (!app.network.online || ++errors >= 3) return Result.retry()
                delay(3_000)
                continue
            }
            errors = 0
            if (match != null) { app.library.resolveWanted(wanted, match); found++ } else { app.library.setMissing(wanted.id); missing++ }
            delay(1_500) // ménage YouTube, qui bloque les rafales de requêtes
        }
        if (found + missing > 0) app.messages.tryEmit(
            "Import terminé : $found titre${if (found > 1) "s" else ""} trouvé${if (found > 1) "s" else ""}" +
                if (missing > 0) ", $missing introuvable${if (missing > 1) "s" else ""}" else ""
        )
        return Result.success()
    }

    override suspend fun getForegroundInfo() = info(app.library.wantedCount())

    private fun info(left: Int): ForegroundInfo {
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Imports", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle("Import de playlist")
            .setContentText(if (left > 1) "Encore $left titres à chercher" else "Dernier titre")
            .setProgress(0, 0, true)
            .setOngoing(true).setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(43, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(43, notification)
    }

    companion object {
        private const val CHANNEL = "imports"

        /** À l'ouverture de l'app : reprend un import interrompu sans attendre le délai d'Android. */
        suspend fun resume(app: OndeApp) { if (app.library.wantedCount() > 0) start(app, ExistingWorkPolicy.REPLACE) }

        /** Par défaut, à la suite de l'import en cours s'il y en a un. */
        fun start(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
            val request = OneTimeWorkRequestBuilder<ImportWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("imports", policy, request)
        }
    }
}
