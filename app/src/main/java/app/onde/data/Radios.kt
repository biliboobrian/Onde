package app.onde.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/** Compose les radios en écartant les doublons et ce que l'utilisateur ne veut plus entendre. */
class Radios(private val catalog: Catalog, private val library: LibraryDao) {

    /** Titres similaires à [track], sans les morceaux dont la clé est dans [known]. */
    suspend fun similar(track: Track, known: Set<String> = emptySet()): List<Track> {
        val blocked = library.blockedKeys().toSet()
        return catalog.radio(track).filter { !it.isBlocked(blocked) && it.id != track.id && it.key !in known }.distinctBy { it.key }
    }

    /** Radio d'une recherche, d'après ses meilleurs résultats. */
    suspend fun forQuery(query: String): List<Track> {
        val found = catalog.search(query, SearchFilter.Songs).tracks
        return blend(found.filter { it.isSong() }.ifEmpty { found }.distinctBy { it.key }.take(3))
    }

    /** Radio d'un style : trois morceaux tirés au hasard parmi [queries], pour varier à chaque lancement. */
    suspend fun forStyle(queries: List<String>): List<Track> = coroutineScope {
        val blocked = library.blockedKeys().toSet()
        val seeds = queries.shuffled().take(3).mapIndexed { i, q ->
            async {
                attempt {
                    val songs = catalog.search(q, SearchFilter.Songs).tracks.filter { it.isSong() }
                    // Un morceau sur deux vient de SoundCloud, quand il y en a.
                    songs.firstOrNull { isSoundCloud(it.id) == (i % 2 == 1) } ?: songs.firstOrNull()
                }
            }
        }.awaitAll()
        // Un échec isolé est sans conséquence ; si tout échoue, on remonte l'erreur.
        if (seeds.all { it.isFailure }) seeds.first().getOrThrow()
        blend(seeds.mapNotNull { it.getOrNull() }.filter { !it.isBlocked(blocked) })
    }

    /** Entrelace les mix de plusieurs titres, sans les morceaux dont la clé est dans [avoid]. */
    suspend fun blend(seeds: List<Track>, avoid: Set<String> = emptySet()): List<Track> = coroutineScope {
        val mixes = seeds.map { seed -> async { listOf(seed) + attempt { similar(seed, avoid) }.getOrDefault(emptyList()) } }.awaitAll()
        val longest = mixes.maxOfOrNull { it.size } ?: 0
        (0 until longest).flatMap { i -> mixes.mapNotNull { it.getOrNull(i) } }.distinctBy { it.key }
    }

    /** Prolonge [start] avec des titres similaires jusqu'à [seconds] de musique. */
    suspend fun extendTo(start: List<Track>, seconds: Int, avoid: Set<String> = emptySet()): List<Track> {
        val result = start.toMutableList()
        var fruitless = 0
        while (result.isNotEmpty() && result.sumOf { it.duration } < seconds && fruitless < 4) {
            val more = attempt { similar(result.random(), result.mapTo(HashSet(avoid)) { it.key }) }.getOrDefault(emptyList())
            if (more.isEmpty()) fruitless++ else { fruitless = 0; result += more }
            delay(700) // ménage YouTube, qui bloque les rafales de requêtes
        }
        var total = 0
        return result.takeWhile { t -> (total < seconds).also { total += t.duration } }
    }

    /** Réponses déjà obtenues ; un clip sans version audio est associé à lui-même. */
    private val audioVersions = ConcurrentHashMap<String, Track>()
    @Volatile private var pausedUntil = 0L

    /** Version audio officielle de [track] si c'est un clip et qu'elle existe, sinon [track]. Une recherche au plus. */
    suspend fun audioVersion(track: Track): Track {
        if (isSoundCloud(track.id) || isAudiomack(track.id) || !track.looksLikeClip()) return track
        audioVersions[track.id]?.let { return it }
        if (System.currentTimeMillis() < pausedUntil) return track
        delay(1_000) // ménage YouTube, qui bloque les rafales de requêtes
        return attempt { track.audioVersionIn(catalog.youtubeSongs(track.audioQuery())) ?: track }
            .onSuccess { audioVersions[track.id] = it; audioVersions[it.id] = it }
            // Ce n'est qu'un confort : en cas d'échec on garde le clip et on n'insiste pas.
            .onFailure { pausedUntil = System.currentTimeMillis() + if (it is RateLimitedException) 15 * 60_000 else 60_000 }
            .getOrDefault(track)
    }

    /** Remplace les clips de [tracks], l'un après l'autre, sauf ceux dont l'identifiant est dans [keep]. */
    suspend fun audioVersions(tracks: List<Track>, keep: Set<String>): List<Track> {
        val blocked = library.blockedKeys().toSet()
        return tracks.map { if (it.id in keep) it else audioVersion(it) }.filter { !it.isBlocked(blocked) }.distinctBy { it.key }
    }

    suspend fun isBlocked(track: Track) = track.isBlocked(library.blockedKeys().toSet())

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> =
        try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
}
