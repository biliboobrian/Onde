package app.onde.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/**
 * Catalogue de l'app : réunit les fournisseurs activés dans les réglages. Désactiver un fournisseur l'écarte
 * des recherches et des radios ; ses titres déjà dans la bibliothèque restent lisibles, et leur radio se
 * poursuit chez l'autre fournisseur.
 */
class Catalog(private val youtube: YouTube, private val soundcloud: SoundCloud, private val settings: Settings) {
    private val useYouTube get() = settings.youtube.value
    private val useSoundCloud get() = settings.soundcloud.value

    /**
     * Résultats des fournisseurs, entrelacés : le premier de chacun, puis le deuxième, etc. Les concerts et
     * les festivals ne sont proposés que si [query] les demande.
     */
    suspend fun search(query: String, filter: SearchFilter): SearchResults {
        val found = all(
            on(useYouTube) { youtube.search(query, filter) },
            on(useSoundCloud && filter in SOUNDCLOUD_FILTERS) { soundcloud.search(query, filter) },
        )
        val live = wantsLive(query)
        return SearchResults(
            interleave(found.map { it.tracks }).distinctBy { it.id }.filter { live || !it.isLive() },
            interleave(found.map { it.playlists }).filter { live || !looksLive(it.name, it.author) },
        )
    }

    suspend fun suggestions(query: String): List<String> =
        interleave(all(on(useYouTube) { youtube.suggestions(query) }, on(useSoundCloud) { soundcloud.suggestions(query) }))
            .distinctBy { it.lowercase() }.take(10)

    suspend fun playlist(url: String): Pair<RemotePlaylist, List<Track>> =
        if ("soundcloud.com/" in url) soundcloud.playlist(url) else youtube.playlist(url)

    /**
     * Titres similaires à [track], pris chez tous les fournisseurs et entrelacés. Chez l'autre fournisseur,
     * on part du titre qui lui ressemble le plus. Pas de concerts, sauf si [track] en est un.
     */
    suspend fun radio(track: Track): List<Track> {
        val here = isSoundCloud(track.id)
        val live = track.isLive()
        return interleave(all(
            on(enabled(here)) { similar(track.id) },
            on(enabled(!here)) { twin(track, !here)?.let { similar(it) }.orEmpty() },
        )).filter { live || !it.isLive() }
    }

    private fun enabled(soundcloud: Boolean) = if (soundcloud) useSoundCloud else useYouTube

    private suspend fun similar(id: String) = if (isSoundCloud(id)) soundcloud.radio(id) else youtube.radio(id)

    /** Équivalents déjà cherchés ; chaîne vide quand il n'y en a pas. */
    private val twins = ConcurrentHashMap<String, String>()

    /** Identifiant du titre le plus proche de [track] chez l'autre fournisseur : le même morceau si possible. */
    private suspend fun twin(track: Track, onSoundCloud: Boolean): String? {
        twins[track.id]?.let { return it.ifEmpty { null } }
        val query = track.audioQuery()
        val found = (if (onSoundCloud) soundcloud.search(query, SearchFilter.Songs) else youtube.search(query, SearchFilter.Songs)).tracks
        val songs = found.filter { it.isSong() }
        val best = (songs.firstOrNull { it.key == track.key } ?: songs.firstOrNull())?.id
        twins[track.id] = best.orEmpty()
        return best
    }

    /** Titres YouTube seulement, pour y chercher la version audio officielle d'un clip. */
    suspend fun youtubeSongs(query: String): List<Track> =
        if (useYouTube) youtube.search(query, SearchFilter.Songs).tracks else emptyList()

    /** Page d'un artiste, à partir de son nom : les fournisseurs ne donnent pas toujours d'identifiant fiable. */
    suspend fun artist(channel: String): Artist = coroutineScope {
        val name = artistName(channel)
        val who = artistKey(name)
        fun mine(author: String) = author.isNotEmpty() && who in artistKey(author)
        val songs = async { search(name, SearchFilter.Songs).tracks.filter { mine(it.artist) }.distinctBy { it.key } }
        // Le reste est secondaire : une erreur ne doit pas empêcher d'afficher les titres.
        val albums = async {
            optional {
                // SoundCloud ne distingue pas les albums : ce sont les playlists publiées par l'artiste.
                interleave(all(
                    on(useYouTube) { youtube.search(name, SearchFilter.Albums).playlists },
                    on(useSoundCloud) { soundcloud.search(name, SearchFilter.Playlists).playlists },
                )).filter { mine(it.author) }
            }.orEmpty()
        }
        val picture = async {
            (if (useYouTube) optional { youtube.picture(name) } else null) ?: (if (useSoundCloud) optional { soundcloud.picture(name) } else null)
        }
        val related = async {
            val top = songs.await().firstOrNull() ?: return@async emptyList()
            optional { radio(top) }.orEmpty().distinctBy { artistKey(it.artist) }.filter { !mine(it.artist) }.take(12)
        }
        Artist(name, picture.await() ?: songs.await().firstOrNull()?.cover.orEmpty(), songs.await(), albums.await(), related.await())
    }

    private fun <T> on(enabled: Boolean, block: suspend () -> T): (suspend () -> T)? = block.takeIf { enabled }

    /** Interroge les fournisseurs en même temps. La panne de l'un ne prive pas des réponses des autres. */
    private suspend fun <T> all(vararg sources: (suspend () -> T)?): List<T> = coroutineScope {
        val results = sources.filterNotNull().map { source ->
            async { try { Result.success(source()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
        }.awaitAll()
        if (results.isNotEmpty() && results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        results.mapNotNull { it.getOrNull() }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    companion object {
        private val SOUNDCLOUD_FILTERS = setOf(SearchFilter.Songs, SearchFilter.Playlists)

        /** Onglets de recherche utiles : vidéos et albums n'existent que sur YouTube. */
        fun filters(youtube: Boolean): List<SearchFilter> = if (youtube) SearchFilter.entries else SOUNDCLOUD_FILTERS.toList()
    }
}

fun <T> interleave(lists: List<List<T>>): List<T> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
