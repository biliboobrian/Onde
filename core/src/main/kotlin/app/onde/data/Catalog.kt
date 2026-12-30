package app.onde.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/**
 * Catalogue de l'app : réunit les fournisseurs activés dans les réglages. Désactiver un fournisseur l'écarte
 * des recherches et des radios ; ses titres déjà dans la bibliothèque restent lisibles, et leur radio se
 * poursuit chez les autres fournisseurs.
 */
class Catalog(
    private val youtube: YouTube, private val soundcloud: SoundCloud, private val audiomack: Audiomack, private val bandcamp: Bandcamp,
    private val hearthis: Hearthis,
    private val settings: Providers,
) {
    private enum class Source { YouTube, SoundCloud, Audiomack, Bandcamp, Hearthis }

    private val useYouTube get() = settings.youtube
    private val useSoundCloud get() = settings.soundcloud
    private val useAudiomack get() = settings.audiomack
    private val useBandcamp get() = settings.bandcamp
    private val useHearthis get() = settings.hearthis

    /**
     * Résultats des fournisseurs, entrelacés : le premier de chacun, puis le deuxième, etc. Les concerts et
     * les festivals ne sont proposés que si [query] les demande.
     */
    suspend fun search(query: String, filter: SearchFilter): SearchResults {
        // Les titres longs ne sont écartés nulle part : ils quittent l'onglet des titres pour le leur, où les
        // concerts et les sets ont toute leur place.
        if (filter == SearchFilter.Long) return SearchResults(interleave(all(
            on(useYouTube) { youtube.search(query, SearchFilter.Long).tracks },
            on(useSoundCloud) { soundcloud.search(query, SearchFilter.Songs).tracks },
            on(useAudiomack) { audiomack.search(query, SearchFilter.Songs).tracks },
            on(useHearthis) { hearthis.search(query, SearchFilter.Songs).tracks },
        ).map { tracks -> tracks.filter { it.isLong() } }).distinctBy { it.id })
        val found = all(
            on(useYouTube) { youtube.search(query, filter) },
            on(useSoundCloud && filter in SOUNDCLOUD_FILTERS) { soundcloud.search(query, filter) },
            on(useAudiomack && filter in AUDIOMACK_FILTERS) { audiomack.search(query, filter) },
            on(useBandcamp && filter in BANDCAMP_FILTERS) { bandcamp.search(query, filter) },
            on(useHearthis && filter in HEARTHIS_FILTERS) { hearthis.search(query, filter) },
        )
        val live = wantsLive(query)
        return SearchResults(
            interleave(found.map { it.tracks }).distinctBy { it.id }.filter { (live || !it.isLive()) && (filter != SearchFilter.Songs || !it.isLong()) },
            interleave(found.map { it.playlists }).filter { live || !looksLive(it.name, it.author) },
        )
    }

    suspend fun suggestions(query: String): List<String> =
        interleave(all(on(useYouTube) { youtube.suggestions(query) }, on(useSoundCloud) { soundcloud.suggestions(query) }))
            .distinctBy { it.lowercase() }.take(10)

    suspend fun playlist(url: String): Pair<RemotePlaylist, List<Track>> =
        when (sourceName(url)) {
            "SoundCloud" -> soundcloud.playlist(url)
            "Audiomack" -> audiomack.playlist(url)
            "Bandcamp" -> bandcamp.playlist(url)
            "hearthis.at" -> hearthis.playlist(url)
            else -> youtube.playlist(url)
        }

    /**
     * Titres similaires à [track], pris chez tous les fournisseurs et entrelacés. Chez un autre fournisseur,
     * on part du titre qui lui ressemble le plus. Pas de concerts, sauf si [track] en est un.
     *
     * Audiomack ne donne que les autres titres du même artiste, et Bandcamp des titres d'albums recommandés :
     * ils ne complètent donc pas les radios parties d'ailleurs, mais les leurs se poursuivent chez YouTube et SoundCloud.
     * Il en va de même pour hearthis.at, où un morceau précis se retrouve rarement.
     */
    suspend fun radio(track: Track): List<Track> {
        val here = sourceOf(track.id)
        val live = track.isLive()
        val elsewhere = listOf(Source.YouTube, Source.SoundCloud).filter { it != here }
            .map { other -> on(enabled(other)) { twin(track, other)?.let { similar(it) }.orEmpty() } }
        return interleave(all(on(enabled(here)) { similar(track.id) }, *elsewhere.toTypedArray())).filter { live || !it.isLive() }
    }

    private fun sourceOf(id: String) =
        if (isSoundCloud(id)) Source.SoundCloud else if (isAudiomack(id)) Source.Audiomack else if (isBandcamp(id)) Source.Bandcamp
        else if (isHearthis(id)) Source.Hearthis else Source.YouTube

    private fun enabled(source: Source) = when (source) {
        Source.YouTube -> useYouTube
        Source.SoundCloud -> useSoundCloud
        Source.Audiomack -> useAudiomack
        Source.Bandcamp -> useBandcamp
        Source.Hearthis -> useHearthis
    }

    private suspend fun similar(id: String) = when (sourceOf(id)) {
        Source.YouTube -> youtube.radio(id)
        Source.SoundCloud -> soundcloud.radio(id)
        Source.Audiomack -> audiomack.radio(id)
        Source.Bandcamp -> bandcamp.radio(id)
        Source.Hearthis -> hearthis.radio(id)
    }

    /** Équivalents déjà cherchés ; chaîne vide quand il n'y en a pas. */
    private val twins = ConcurrentHashMap<String, String>()

    /** Identifiant du titre le plus proche de [track] chez le fournisseur [other] : le même morceau si possible. */
    private suspend fun twin(track: Track, other: Source): String? {
        val known = "${track.id}>$other"
        twins[known]?.let { return it.ifEmpty { null } }
        val query = track.audioQuery()
        val found = (if (other == Source.SoundCloud) soundcloud.search(query, SearchFilter.Songs) else youtube.search(query, SearchFilter.Songs)).tracks
        val songs = found.filter { it.isSong() }
        val best = (songs.firstOrNull { it.key == track.key } ?: songs.firstOrNull())?.id
        twins[known] = best.orEmpty()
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
                    on(useAudiomack) { audiomack.search(name, SearchFilter.Albums).playlists },
                    on(useBandcamp) { bandcamp.search(name, SearchFilter.Albums).playlists },
                    on(useHearthis) { hearthis.search(name, SearchFilter.Playlists).playlists },
                )).filter { mine(it.author) }
            }.orEmpty()
        }
        val picture = async {
            (if (useYouTube) optional { youtube.picture(name) } else null) ?: (if (useSoundCloud) optional { soundcloud.picture(name) } else null)
                ?: (if (useAudiomack) optional { audiomack.picture(name) } else null) ?: (if (useBandcamp) optional { bandcamp.picture(name) } else null)
                ?: (if (useHearthis) optional { hearthis.picture(name) } else null)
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
        private val AUDIOMACK_FILTERS = setOf(SearchFilter.Songs, SearchFilter.Albums, SearchFilter.Playlists)

        private val BANDCAMP_FILTERS = setOf(SearchFilter.Songs, SearchFilter.Albums)
        private val HEARTHIS_FILTERS = setOf(SearchFilter.Songs, SearchFilter.Playlists)

        /** Onglets de recherche utiles : ceux qu'au moins un fournisseur actif sait remplir. Les vidéos n'existent que sur YouTube. */
        fun filters(youtube: Boolean, soundcloud: Boolean, audiomack: Boolean, bandcamp: Boolean, hearthis: Boolean = false): List<SearchFilter> = SearchFilter.entries.filter {
            // Bandcamp ne donne pas la durée des titres dans sa recherche : il ne peut pas remplir les titres longs.
            if (it == SearchFilter.Long) youtube || soundcloud || audiomack || hearthis
            else youtube || (soundcloud && it in SOUNDCLOUD_FILTERS) || (audiomack && it in AUDIOMACK_FILTERS) || (bandcamp && it in BANDCAMP_FILTERS)
                || (hearthis && it in HEARTHIS_FILTERS)
        }
    }
}

fun <T> interleave(lists: List<List<T>>): List<T> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
