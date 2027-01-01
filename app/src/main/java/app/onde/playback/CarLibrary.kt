package app.onde.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.onde.OndeApp
import app.onde.data.SearchFilter
import app.onde.data.Station
import app.onde.data.Track
import app.onde.data.isSong
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * Bibliothèque présentée à l'autoradio (Bluetooth ou Android Auto) : favoris, écoutes, playlists et recherche.
 * L'identifiant d'un titre listé est « dossier|id » : la voiture ne renvoie que lui, et il faut retrouver
 * le dossier pour jouer la suite de la liste.
 */
class CarLibrary(private val app: OndeApp) {
    /** [station] : une radio en direct, jouée seule à la place de [tracks]. */
    class Selection(val tracks: List<Track>, val index: Int, val radio: String?, val station: Station? = null)

    private val searches = ConcurrentHashMap<String, List<Track>>()

    val root: MediaItem = folder(ROOT, "Onde", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    /** Contenu d'un dossier, ou null s'il n'existe pas. */
    suspend fun children(parent: String): List<MediaItem>? {
        if (parent == STATIONS) return stations().map { it.entry() }
        if (parent != ROOT) return tracksOf(parent)?.map { it.entry(parent) }
        val playlists = app.library.playlists().first().filter { it.count > 0 }
        return listOf(folder(LIKED, "Favoris"), folder(RECENT, "Écoutés récemment"), folder(TOP, "Les plus écoutés")) +
            (if (stations().isEmpty()) emptyList() else listOf(folder(STATIONS, "Radios en direct"))) +
            playlists.map { folder("$PLAYLIST${it.id}", it.name) }
    }

    suspend fun item(id: String): MediaItem? {
        if (id == ROOT) return root
        if ('|' !in id) return children(ROOT)?.firstOrNull { it.mediaId == id }
        if (id.startsWith("$STATIONS|")) return station(id)?.entry()
        return app.library.tracks(listOf(id.substringAfter('|'))).firstOrNull()?.entry(id.substringBefore('|'))
    }

    /** Recherche tapée sur l'écran de la voiture. Le résultat est gardé pour la page de résultats qui suit. */
    suspend fun search(query: String): List<MediaItem> {
        val tracks = searches[query] ?: app.catalog.search(query, SearchFilter.Songs).tracks.also {
            app.library.remember(it)
            if (searches.size > 20) searches.clear()
            searches[query] = it
        }
        return tracks.map { it.entry(SEARCH) }
    }

    /** Titre choisi sur l'écran de la voiture : sa liste entière, ou une radio s'il vient d'une recherche. */
    suspend fun select(id: String): Selection? {
        val parent = id.substringBefore('|')
        val trackId = id.substringAfter('|')
        if (parent == STATIONS) return station(id)?.let { Selection(emptyList(), 0, null, it) }
        if (parent == SEARCH) return app.library.tracks(listOf(trackId)).firstOrNull()?.let(::radio)
        val tracks = tracksOf(parent)?.takeIf { it.isNotEmpty() } ?: return null
        return Selection(tracks, maxOf(0, tracks.indexOfFirst { it.id == trackId }), null)
    }

    /** Demande vocale (« mets … sur Onde ») : le meilleur résultat, suivi de titres similaires. */
    suspend fun voice(query: String): Selection? {
        val found = app.catalog.search(query, SearchFilter.Songs).tracks
        val track = found.firstOrNull { it.isSong() } ?: found.firstOrNull() ?: return null
        app.library.remember(listOf(track))
        return radio(track)
    }

    private fun radio(track: Track) = Selection(listOf(track), 0, "Radio · ${track.title}")

    private suspend fun tracksOf(folder: String): List<Track>? = when {
        folder == LIKED -> app.library.liked().first()
        folder == RECENT -> app.library.history(100).first()
        folder == TOP -> app.library.mostPlayed(100).first()
        folder.startsWith(PLAYLIST) -> folder.removePrefix(PLAYLIST).toLongOrNull()?.let { app.library.playlistTracks(it).first() }
        else -> null
    }

    /** Stations enregistrées par l'utilisateur. */
    private fun stations() = app.settings.stations.value
    private fun station(id: String) = stations().firstOrNull { it.id == id.substringAfter('|') }
    private fun Station.entry() = toMediaItem().buildUpon().setMediaId("$STATIONS|$id").build()

    private fun Track.entry(parent: String) = toMediaItem().buildUpon().setMediaId("$parent|$id").build()

    private fun folder(id: String, title: String, type: Int = MediaMetadata.MEDIA_TYPE_PLAYLIST) = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false).setMediaType(type).build())
        .build()

    private companion object {
        const val ROOT = "root"
        const val LIKED = "liked"
        const val RECENT = "recent"
        const val TOP = "top"
        const val SEARCH = "search"
        const val STATIONS = "stations"
        const val PLAYLIST = "playlist:"
    }
}
