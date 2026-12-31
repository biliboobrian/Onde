package app.onde.widget

import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.media3.common.MediaItem
import app.onde.OndeApp
import app.onde.R
import app.onde.playback.CarLibrary
import kotlinx.coroutines.runBlocking

/** Lignes du widget : les dossiers de la bibliothèque, ou les titres du dossier ouvert. */
class WidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Rows(application as OndeApp)

    private class Rows(private val app: OndeApp) : RemoteViewsFactory {
        private val library = CarLibrary(app)
        private var items = emptyList<MediaItem>()

        override fun onCreate() {}
        override fun onDestroy() {}

        // Appelé par Android hors du thread principal : l'attente y est permise.
        override fun onDataSetChanged() {
            val folder = app.settings.widgetFolder?.first
            items = runCatching { runBlocking { library.children(folder ?: CarLibrary.ROOT) } }.getOrNull().orEmpty()
        }

        override fun getCount() = items.size
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
        override fun getViewTypeCount() = 1
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews {
            val row = RemoteViews(app.packageName, R.layout.widget_row)
            // La liste a pu raccourcir entre-temps.
            val item = items.getOrNull(position) ?: return row
            val name = item.mediaMetadata.title?.toString().orEmpty()
            val artist = item.mediaMetadata.artist?.toString().orEmpty()
            val isFolder = item.mediaMetadata.isBrowsable == true
            row.setTextViewText(R.id.row_title, name)
            row.setTextViewText(R.id.row_artist, artist)
            row.setViewVisibility(R.id.row_artist, if (artist.isEmpty()) View.GONE else View.VISIBLE)
            row.setViewVisibility(R.id.row_play, if (isFolder) View.VISIBLE else View.GONE)
            row.setContentDescription(R.id.row_play, "Lire $name")
            row.setOnClickFillInIntent(
                R.id.row_text,
                Intent().putExtra(OndeWidget.ID, item.mediaId).putExtra(OndeWidget.NAME, name).putExtra(OndeWidget.OPEN, isFolder),
            )
            // « dossier| » sans titre : la lecture part du début.
            if (isFolder) row.setOnClickFillInIntent(R.id.row_play, Intent().putExtra(OndeWidget.ID, "${item.mediaId}|").putExtra(OndeWidget.OPEN, false))
            return row
        }
    }
}
