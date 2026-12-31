package app.onde.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.onde.MainActivity
import app.onde.OndeApp
import app.onde.R
import app.onde.data.Track
import app.onde.playback.PlaybackService
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Widget de l'écran d'accueil : le titre en cours, ses commandes, et la bibliothèque à parcourir sans ouvrir l'app.
 * Les dossiers et les titres viennent de CarLibrary, comme sur l'écran de la voiture.
 */
class OndeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = finishLater { refresh(context.applicationContext as OndeApp) }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as OndeApp
        when (intent.action) {
            TOGGLE -> finishLater { withPlayer(app) { if (playWhenReady && playbackState != Player.STATE_ENDED) pause() else resume() } }
            NEXT -> finishLater { withPlayer(app) { if (mediaItemCount == 0) play() else seekToNextMediaItem() } }
            PREVIOUS -> finishLater { withPlayer(app) { if (mediaItemCount == 0) play() else seekToPrevious() } }
            BACK -> { app.settings.widgetFolder = null; finishLater { refresh(app); refreshList(app) } }
            ROW -> {
                val id = intent.getStringExtra(ID) ?: return
                if (intent.getBooleanExtra(OPEN, false)) {
                    app.settings.widgetFolder = id to intent.getStringExtra(NAME).orEmpty()
                    finishLater { refresh(app); refreshList(app) }
                } else finishLater {
                    withPlayer(app) { setMediaItem(MediaItem.Builder().setMediaId(id).build()); prepare(); play() }
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    /** Garde le processus en vie le temps du travail, qu'Android limite à une dizaine de secondes. */
    private fun finishLater(block: suspend () -> Unit) {
        val result = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try { withTimeoutOrNull(8_000) { block() } } catch (_: Exception) {} finally { result.finish() }
        }
    }

    companion object {
        private const val TOGGLE = "app.onde.widget.TOGGLE"
        private const val NEXT = "app.onde.widget.NEXT"
        private const val PREVIOUS = "app.onde.widget.PREVIOUS"
        private const val BACK = "app.onde.widget.BACK"
        private const val ROW = "app.onde.widget.ROW"
        const val ID = "id"
        const val NAME = "name"
        const val OPEN = "open"

        /** Vrai tant que le service joue ; le processus et le service disparaissent ensemble. */
        @Volatile private var playing = false
        private val drawing = Mutex()

        private fun Player.resume() {
            if (mediaItemCount > 0) {
                if (playbackState == Player.STATE_IDLE) prepare()
                if (playbackState == Player.STATE_ENDED) seekToDefaultPosition(0)
            }
            // File vide : le service reprend celle qui est enregistrée (onPlaybackResumption).
            play()
        }

        private suspend fun withPlayer(app: OndeApp, block: MediaController.() -> Unit) {
            val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
            try {
                while (!future.isDone) delay(20)
                val controller = future.get(0, TimeUnit.SECONDS)
                controller.block()
                // Le service doit passer au premier plan avant qu'on le lâche, sinon Android l'arrête.
                delay(if (controller.playWhenReady) 2_500 else 300)
            } finally {
                MediaController.releaseFuture(future)
            }
        }

        private fun ids(app: OndeApp): IntArray =
            AppWidgetManager.getInstance(app)?.getAppWidgetIds(ComponentName(app, OndeWidget::class.java)) ?: IntArray(0)

        /** Appelé par le service à chaque changement de titre ou d'état. */
        suspend fun show(app: OndeApp, track: Track?, isPlaying: Boolean) {
            playing = isPlaying
            draw(app, track)
        }

        /** Sans le service : le titre où la lecture s'était arrêtée. */
        suspend fun refresh(app: OndeApp) {
            val saved = app.settings.queue
            draw(app, saved.ids.getOrNull(saved.index)?.let { app.library.tracks(listOf(it)).firstOrNull() })
        }

        /** La bibliothèque a changé : seule la liste est relue. */
        fun refreshList(app: OndeApp) {
            val ids = ids(app)
            if (ids.isNotEmpty()) @Suppress("DEPRECATION") AppWidgetManager.getInstance(app).notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
        }

        private suspend fun draw(app: OndeApp, track: Track?) = drawing.withLock {
            val ids = ids(app)
            if (ids.isEmpty()) return@withLock
            val folder = app.settings.widgetFolder
            val views = RemoteViews(app.packageName, R.layout.widget)
            views.setTextViewText(R.id.widget_title, track?.title ?: "Onde")
            views.setTextViewText(R.id.widget_artist, track?.artist ?: "Choisis une liste")
            views.setImageViewResource(R.id.widget_toggle, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
            views.setContentDescription(R.id.widget_toggle, if (playing) "Pause" else "Lecture")
            val cover = track?.cover?.takeIf { it.isNotEmpty() }?.let { url ->
                val request = ImageRequest.Builder(app).data(url).size(256).allowHardware(false).build()
                withTimeoutOrNull(4_000) { (SingletonImageLoader.get(app).execute(request) as? SuccessResult)?.image?.toBitmap() }
            }
            if (cover != null) views.setImageViewBitmap(R.id.widget_cover, cover) else views.setImageViewResource(R.id.widget_cover, R.drawable.ic_note)

            views.setTextViewText(R.id.widget_folder, folder?.second ?: "Bibliothèque")
            views.setViewVisibility(R.id.widget_back, if (folder == null) View.GONE else View.VISIBLE)

            val open = activity(app, null)
            views.setOnClickPendingIntent(R.id.widget_cover, open)
            views.setOnClickPendingIntent(R.id.widget_text, open)
            views.setOnClickPendingIntent(R.id.widget_search, activity(app, MainActivity.SEARCH))
            views.setOnClickPendingIntent(R.id.widget_toggle, broadcast(app, TOGGLE))
            views.setOnClickPendingIntent(R.id.widget_next, broadcast(app, NEXT))
            views.setOnClickPendingIntent(R.id.widget_previous, broadcast(app, PREVIOUS))
            views.setOnClickPendingIntent(R.id.widget_back, broadcast(app, BACK))

            @Suppress("DEPRECATION") views.setRemoteAdapter(R.id.widget_list, Intent(app, WidgetListService::class.java))
            views.setEmptyView(R.id.widget_list, R.id.widget_empty)
            views.setPendingIntentTemplate(R.id.widget_list, broadcast(app, ROW, mutable = true))

            AppWidgetManager.getInstance(app).updateAppWidget(ids, views)
        }

        private fun activity(app: OndeApp, action: String?): PendingIntent = PendingIntent.getActivity(
            app, if (action == null) 1 else 2,
            Intent(app, MainActivity::class.java).setAction(action ?: Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** [mutable] : chaque ligne de la liste complète l'intention avec son identifiant. */
        private fun broadcast(app: OndeApp, action: String, mutable: Boolean = false): PendingIntent = PendingIntent.getBroadcast(
            app, 0, Intent(app, OndeWidget::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_UPDATE_CURRENT or
                if (!mutable) PendingIntent.FLAG_IMMUTABLE else if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
        )
    }
}
