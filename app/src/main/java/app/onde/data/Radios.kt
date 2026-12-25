package app.onde.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** Compose les radios en écartant les doublons et ce que l'utilisateur ne veut plus entendre. */
class Radios(private val youtube: YouTube, private val library: LibraryDao) {

    /** Titres similaires à [id], sans les morceaux dont la clé est dans [known]. */
    suspend fun similar(id: String, known: Set<String> = emptySet()): List<Track> {
        val blocked = library.blockedKeys().toSet()
        return youtube.radio(id).filter { !it.isBlocked(blocked) && it.key !in known }.distinctBy { it.key }
    }

    /** Radio d'une recherche, d'après ses meilleurs résultats. */
    suspend fun forQuery(query: String): List<Track> {
        val found = youtube.search(query, SearchFilter.Songs).tracks
        return blend(found.filter { it.isSong() }.ifEmpty { found }.distinctBy { it.key }.take(3))
    }

    /** Radio d'un style : trois morceaux tirés au hasard parmi [queries], pour varier à chaque lancement. */
    suspend fun forStyle(queries: List<String>): List<Track> = coroutineScope {
        val blocked = library.blockedKeys().toSet()
        val seeds = queries.shuffled().take(3).map { q ->
            async { attempt { youtube.search(q, SearchFilter.Songs).tracks.firstOrNull { it.isSong() } } }
        }.awaitAll()
        // Un échec isolé est sans conséquence ; si tout échoue, on remonte l'erreur.
        if (seeds.all { it.isFailure }) seeds.first().getOrThrow()
        blend(seeds.mapNotNull { it.getOrNull() }.filter { !it.isBlocked(blocked) })
    }

    /** Entrelace les mix de plusieurs titres. */
    suspend fun blend(seeds: List<Track>): List<Track> = coroutineScope {
        val mixes = seeds.map { seed -> async { listOf(seed) + attempt { similar(seed.id) }.getOrDefault(emptyList()) } }.awaitAll()
        val longest = mixes.maxOfOrNull { it.size } ?: 0
        (0 until longest).flatMap { i -> mixes.mapNotNull { it.getOrNull(i) } }.distinctBy { it.key }
    }

    /** Prolonge [start] avec des titres similaires jusqu'à [seconds] de musique. */
    suspend fun extendTo(start: List<Track>, seconds: Int): List<Track> {
        val result = start.toMutableList()
        var fruitless = 0
        while (result.isNotEmpty() && result.sumOf { it.duration } < seconds && fruitless < 4) {
            val more = attempt { similar(result.random().id, result.mapTo(HashSet()) { it.key }) }.getOrDefault(emptyList())
            if (more.isEmpty()) fruitless++ else { fruitless = 0; result += more }
            delay(700) // ménage YouTube, qui bloque les rafales de requêtes
        }
        var total = 0
        return result.takeWhile { t -> (total < seconds).also { total += t.duration } }
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> =
        try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
}
