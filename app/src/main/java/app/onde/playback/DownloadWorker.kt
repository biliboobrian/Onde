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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Télécharge les titres épinglés. WorkManager le suspend sans réseau et le relance au retour de la connexion. */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as OndeApp

    override suspend fun doWork(): Result {
        val failed = HashSet<String>()
        var done = 0
        // La liste est relue à chaque tour : on peut épingler d'autres titres pendant un téléchargement.
        while (true) {
            val pins = app.cache.pinned.first { it != null }!!
            val missing = pins.filter { it !in failed && !app.cache.isComplete(it) }
            val id = missing.firstOrNull() ?: break
            if (app.filesDir.usableSpace < 300L * 1024 * 1024) {
                app.messages.tryEmit("Espace insuffisant : téléchargements suspendus")
                app.errors.report("stockage", "Espace insuffisant : téléchargements suspendus", "${app.filesDir.usableSpace / (1024 * 1024)} Mo libres")
                return Result.failure()
            }
            // Refusé si l'app est en arrière-plan ; le travail continue alors sans notification.
            runCatching { setForeground(info(done, done + missing.size)) }
            try {
                app.cache.fetch(id)
                done++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!app.network.online) return Result.retry()
                app.errors.report("connexion", "Téléchargement d'un titre échoué", e, id)
                failed += id
            }
        }
        return if (failed.isEmpty() || runAttemptCount >= 4) Result.success() else Result.retry()
    }

    override suspend fun getForegroundInfo() = info(0, 0)

    private fun info(done: Int, total: Int): ForegroundInfo {
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Téléchargements", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle("Téléchargement hors-ligne")
            .setContentText("$done sur $total titres")
            .setProgress(total, done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(42, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(42, notification)
    }

    companion object {
        private const val CHANNEL = "downloads"

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            // Un nouvel épinglage relance tout de suite ; les morceaux déjà en cache sont conservés.
            WorkManager.getInstance(context).enqueueUniqueWork("downloads", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
