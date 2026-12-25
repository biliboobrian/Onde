package app.onde.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class SearchFilter(val label: String, val key: String) {
    Songs("Titres", "music_songs"),
    Videos("Vidéos", "music_videos"),
    Albums("Albums", "music_albums"),
    Playlists("Playlists", "music_playlists"),
}

data class RemotePlaylist(val url: String, val name: String, val author: String, val cover: String)

data class SearchResults(val tracks: List<Track> = emptyList(), val playlists: List<RemotePlaylist> = emptyList())

data class AudioSource(val url: String, val itag: Int, val expiresAt: Long)

/** Le format déjà en cache n'est plus proposé par YouTube : le fichier partiel est inutilisable. */
class FormatGoneException : IOException("Format audio indisponible")

/** Tout ce qui parle à YouTube passe par ici. */
class YouTube(private val http: OkHttpClient) {
    private val service = ServiceList.YouTube
    private val sources = ConcurrentHashMap<String, AudioSource>()

    init {
        val locale = Locale.getDefault()
        NewPipe.init(
            HttpDownloader(http),
            Localization(locale.language, locale.country.ifEmpty { "FR" }),
            ContentCountry(locale.country.ifEmpty { "FR" }),
        )
    }

    suspend fun search(query: String, filter: SearchFilter): SearchResults = io {
        val info = SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(query, listOf(filter.key), ""))
        SearchResults(
            tracks = info.relatedItems.toTracks(),
            playlists = info.relatedItems.filterIsInstance<PlaylistInfoItem>().map {
                RemotePlaylist(it.url, it.name, it.uploaderName.orEmpty(), it.thumbnails.best())
            },
        )
    }

    suspend fun suggestions(query: String): List<String> = io { service.suggestionExtractor.suggestionList(query) }

    suspend fun playlist(url: String): Pair<RemotePlaylist, List<Track>> = io {
        val info = PlaylistInfo.getInfo(service, url)
        val items = info.relatedItems.toMutableList()
        var page = info.nextPage
        var pages = 0
        while (page != null && pages++ < 20) {
            val more = PlaylistInfo.getMoreItems(service, url, page)
            items += more.items
            page = more.nextPage
        }
        val cover = info.thumbnails.best()
        val name = info.name.replace(Regex("^(Album|Single|EP) [–-] "), "")
        RemotePlaylist(url, name, info.uploaderName.orEmpty().cleanArtist(), cover) to items.toTracks()
    }

    /** Titres similaires à [id], sans [id] lui-même. */
    suspend fun radio(id: String): List<Track> = io {
        // Le mix « RD » est le plus proche du titre d'origine ; les suivants servent de secours.
        for (prefix in listOf("RD", "RDAMVM")) {
            val tracks = runCatching {
                PlaylistInfo.getInfo(service, "https://www.youtube.com/watch?v=$id&list=$prefix$id").relatedItems.toTracks()
            }.onFailure { if (it is InterruptedException || it is java.io.InterruptedIOException) throw it }
                .getOrDefault(emptyList())
            if (tracks.size > 1) return@io tracks.filter { it.id != id && it.isSong() }
        }
        StreamInfo.getInfo(service, watchUrl(id)).relatedItems.toTracks().filter { it.id != id && it.isSong() }
    }

    /** Radio construite à partir d'une recherche, d'après ses meilleurs résultats. */
    suspend fun radioForQuery(query: String): List<Track> {
        val found = search(query, SearchFilter.Songs).tracks
        return blend(found.filter { it.isSong() }.ifEmpty { found }.take(3))
    }

    /** Radio d'un style : trois morceaux tirés au hasard parmi [queries], pour varier à chaque lancement. */
    suspend fun radioForSeeds(queries: List<String>): List<Track> = coroutineScope {
        val seeds = queries.shuffled().take(3).map { q ->
            async { runCatching { search(q, SearchFilter.Songs).tracks.firstOrNull { it.isSong() } } }
        }.awaitAll()
        // Un échec isolé est sans conséquence ; si tout échoue, c'est un problème de réseau.
        if (seeds.all { it.isFailure }) seeds.first().getOrThrow()
        blend(seeds.mapNotNull { it.getOrNull() })
    }

    /** Entrelace les mix de plusieurs titres. */
    private suspend fun blend(seeds: List<Track>): List<Track> = coroutineScope {
        val mixes = seeds.map { seed ->
            async { listOf(seed) + runCatching { radio(seed.id) }.getOrDefault(emptyList()) }
        }.awaitAll()
        val longest = mixes.maxOfOrNull { it.size } ?: 0
        (0 until longest).flatMap { i -> mixes.mapNotNull { it.getOrNull(i) } }.distinctBy { it.id }
    }

    /** URL du flux audio (bloquant). [itag] impose le format déjà entamé dans le cache. */
    fun audio(id: String, itag: Int?, highQuality: Boolean): AudioSource {
        sources[id]?.let {
            if (it.expiresAt > System.currentTimeMillis() && (itag == null || it.itag == itag)) return it
        }
        val streams = StreamInfo.getInfo(service, watchUrl(id)).audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        if (streams.isEmpty()) throw IOException("Aucun flux audio pour ce titre")
        val original = streams.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
            .ifEmpty { streams }
        val stream = when {
            itag != null -> original.firstOrNull { it.itag == itag } ?: throw FormatGoneException()
            highQuality -> original.maxBy { it.averageBitrate }
            else -> original.filter { it.averageBitrate >= 60 }.ifEmpty { original }.minBy { it.averageBitrate }
        }
        val expire = Regex("[?&/]expire[=/](\\d+)").find(stream.content)?.groupValues?.get(1)?.toLongOrNull()
        val expiresAt = expire?.let { it * 1000 - 10 * 60_000 } ?: (System.currentTimeMillis() + 60 * 60_000)
        return AudioSource(stream.content, stream.itag, expiresAt).also { sources[id] = it }
    }

    fun forgetAudio(id: String) { sources.remove(id) }

    private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO) { block() }

    companion object {
        fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"
    }
}

/** Écarte des radios les lives, compilations et podcasts. */
private fun Track.isSong() = duration in 45..15 * 60

private fun String.cleanArtist() = removeSuffix(" - Topic").trim()

private fun List<InfoItem>.toTracks(): List<Track> = filterIsInstance<StreamInfoItem>().mapNotNull { item ->
    val id = Regex("[?&]v=([\\w-]{11})").find(item.url)?.groupValues?.get(1) ?: return@mapNotNull null
    Track(
        id = id,
        title = item.name,
        artist = item.uploaderName.orEmpty().cleanArtist(),
        duration = item.duration.coerceAtLeast(0).toInt(),
        cover = item.thumbnails.best().ifEmpty { "https://i.ytimg.com/vi/$id/hqdefault.jpg" },
    )
}.distinctBy { it.id }

private fun List<Image>.best(): String {
    val url = maxByOrNull { it.width }?.url ?: return ""
    return when {
        // Les pochettes de YouTube Music sont servies à la taille demandée dans l'URL.
        "googleusercontent.com" in url || "ggpht.com" in url -> url.replace(Regex("=[swh]\\d.*$"), "=w544-h544-l90-rj")
        "i.ytimg.com" in url -> url.substringBefore('?')
        else -> url
    }
}

private class HttpDownloader(private val http: OkHttpClient) : Downloader() {
    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
            ?: if (request.httpMethod() == "POST") ByteArray(0).toRequestBody() else null
        val builder = okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(), body)
            .header("User-Agent", USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        http.newCall(builder.build()).execute().use { r ->
            if (r.code == 429) throw ReCaptchaException("YouTube limite temporairement les requêtes", request.url())
            return Response(r.code, r.message, r.headers.toMultimap(), r.body.string(), r.request.url.toString())
        }
    }
}

const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
