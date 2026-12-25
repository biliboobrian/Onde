package app.onde.playback

import app.onde.OndeApp
import app.onde.data.Track
import app.onde.data.errorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** « Préparer un trajet » : compose une playlist de la durée voulue et la télécharge. */
class Trips(private val app: OndeApp) {
    val preparing = MutableStateFlow(false)

    fun prepare(name: String, hours: Int, source: suspend () -> List<Track>) {
        if (!preparing.compareAndSet(false, true)) return
        app.scope.launch {
            try {
                val found = app.radios.extendTo(source(), hours * 3600)
                val tracks = app.radios.audioVersions(found, keep = app.cache.status.value.complete)
                if (tracks.isEmpty()) app.messages.emit("Aucun titre trouvé pour ce trajet")
                else {
                    val date = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date())
                    val id = app.library.createPlaylist("Trajet · $name ($date)", tracks)
                    app.library.setPlaylistOffline(id, true)
                    val minutes = tracks.sumOf { it.duration } / 60
                    app.messages.emit("Trajet prêt : ${minutes / 60} h ${"%02d".format(minutes % 60)}, téléchargement en cours")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.messages.emit(errorText(e))
            } finally {
                preparing.value = false
            }
        }
    }
}
