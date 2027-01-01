package app.onde.playback

import android.content.Context
import androidx.work.*
import app.onde.OndeApp
import app.onde.data.RateLimitedException
import app.onde.data.Track
import app.onde.data.artistKey
import app.onde.data.isSong
import app.onde.data.key
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * « Mix du jour » : deux heures de musique d'après les écoutes récentes, préparées la nuit en Wi-Fi et en charge.
 * Le mix de la veille n'est remplacé qu'une fois le nouveau téléchargé.
 */
class DailyMixWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as OndeApp

    override suspend fun doWork(): Result = running.withLock {
        val age = System.currentTimeMillis() - app.settings.mixAt.value
        if (!app.settings.dailyMix.value || app.account.state.value != null || age in 0..TimeUnit.HOURS.toMillis(10)) return Result.success()
        val history = app.library.history(150).first()
        val pool = (app.library.mostPlayed(30).first() + app.library.liked().first() + history)
            .filter { it.isSong() }.distinctBy { artistKey(it.artist) }
        if (pool.isEmpty()) return Result.success() // rien d'écouté pour l'instant
        val tracks = try {
            // Quelques titres connus servent de départ ; le reste évite ce qui vient d'être écouté et le mix de la veille.
            val avoid = (history + app.library.playlistTracks(app.settings.mixId.value).first()).mapTo(HashSet()) { it.key }
            val found = app.radios.extendTo(app.radios.blend(pool.shuffled().take(5), avoid), SECONDS, avoid)
            // Mélangés, pour que les titres connus ne soient pas tous au début.
            app.radios.audioVersions(found, keep = app.cache.status.value.complete).shuffled()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Result.retry()
        }
        try {
            for (t in tracks) {
                if (app.cache.isComplete(t.id)) continue
                try { app.cache.fetch(t.id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (generateSequence<Throwable>(e) { it.cause }.any { it is RateLimitedException }) break
                }
            }
        } catch (e: CancellationException) {
            // Wi-Fi ou charge interrompus : un mix plus court vaut mieux que celui de la veille.
            withContext(NonCancellable) { publish(tracks) }
            throw e
        }
        return if (publish(tracks)) Result.success() else Result.retry()
    }

    /** Ne garde que les titres téléchargés. Refuse un mix trop court. */
    private suspend fun publish(tracks: List<Track>): Boolean {
        val ready = tracks.filter { app.cache.isComplete(it.id) }
        if (ready.sumOf { it.duration } < 45 * 60) return false
        app.settings.mixId.value = app.library.replaceMix(app.settings.mixId.value, "Mix du jour", ready)
        app.settings.mixAt.value = System.currentTimeMillis()
        return true
    }

    companion object {
        private const val SECONDS = 2 * 3600
        private const val NIGHTLY = "mix-nuit"
        private const val CATCH_UP = "mix-rattrapage"
        private val running = Mutex()

        /** Suit le réglage. Certains téléphones bloquent le travail de nuit : on se rattrape alors à l'ouverture, en Wi-Fi. */
        fun schedule(app: OndeApp, on: Boolean) {
            val work = WorkManager.getInstance(app)
            if (!on) { work.cancelUniqueWork(NIGHTLY); work.cancelUniqueWork(CATCH_UP); return }
            val now = LocalDateTime.now()
            val night = now.toLocalDate().atTime(LocalTime.of(3, 0)).let { if (it.isAfter(now)) it else it.plusDays(1) }
            work.enqueueUniquePeriodicWork(
                NIGHTLY, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DailyMixWorker>(24, TimeUnit.HOURS)
                    .setInitialDelay(Duration.between(now, night).toMinutes(), TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresCharging(true).setRequiresStorageNotLow(true).build())
                    .build(),
            )
            if (System.currentTimeMillis() - app.settings.mixAt.value > TimeUnit.HOURS.toMillis(30)) work.enqueueUniqueWork(
                CATCH_UP, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<DailyMixWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresStorageNotLow(true).build())
                    .build(),
            )
        }
    }
}
