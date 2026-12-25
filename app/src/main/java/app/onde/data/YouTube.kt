package app.onde.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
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

/** [related] : un titre représentatif par artiste proche. */
data class Artist(
    val name: String, val picture: String, val songs: List<Track>, val albums: List<RemotePlaylist>, val related: List<Track>,
)

data class SearchResults(val tracks: List<Track> = emptyList(), val playlists: List<RemotePlaylist> = emptyList())

data class AudioSource(val url: String, val itag: Int, val expiresAt: Long)

/** Le format déjà en cache n'est plus proposé par YouTube : le fichier partiel est inutilisable. */
class FormatGoneException : IOException("Format audio indisponible")

/** YouTube refuse temporairement les requêtes de cette connexion. */
class RateLimitedException : IOException("YouTube limite temporairement ta connexion")

fun errorText(e: Throwable): String {
    val causes = generateSequence(e) { it.cause }
    return if (causes.any { it is RateLimitedException || it is SignInConfirmNotBotException })
        "YouTube limite temporairement ta connexion : attends un peu ou change de réseau"
    else "Impossible de joindre YouTube : vérifie ta connexion"
}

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
            }.onFailure { if (it is InterruptedException || it is java.io.InterruptedIOException || it is RateLimitedException) throw it }
                .getOrDefault(emptyList())
            if (tracks.size > 1) return@io tracks.filter { it.id != id && it.isSong() }
        }
        StreamInfo.getInfo(service, watchUrl(id)).relatedItems.toTracks().filter { it.id != id && it.isSong() }
    }

    /** Page d'un artiste, à partir de son nom : YouTube ne donne pas toujours d'identifiant fiable. */
    suspend fun artist(channel: String): Artist = coroutineScope {
        val name = artistName(channel)
        val who = artistKey(name)
        fun mine(author: String) = author.isNotEmpty() && who in artistKey(author)
        val songs = async { search(name, SearchFilter.Songs).tracks.filter { mine(it.artist) }.distinctBy { it.key } }
        // Le reste est secondaire : une erreur ne doit pas empêcher d'afficher les titres.
        val albums = async { optional { search(name, SearchFilter.Albums).playlists.filter { mine(it.author) } }.orEmpty() }
        val picture = async {
            optional {
                io { SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(name, listOf("music_artists"), "")) }
                    .relatedItems.firstOrNull { artistKey(it.name) == who }?.thumbnails?.best()
            }
        }
        val related = async {
            val top = songs.await().firstOrNull() ?: return@async emptyList()
            optional { radio(top.id) }.orEmpty().distinctBy { artistKey(it.artist) }.filter { !mine(it.artist) }.take(12)
        }
        Artist(name, picture.await() ?: songs.await().firstOrNull()?.cover.orEmpty(), songs.await(), albums.await(), related.await())
    }

    private suspend fun <T> optional(block: suspend () -> T): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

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
fun Track.isSong() = duration in 45..15 * 60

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
            val text = r.body.string()
            if (r.code == 429 || (r.code == 403 && "automated queries" in text)) throw RateLimitedException()
            return Response(r.code, r.message, r.headers.toMultimap(), text, r.request.url.toString())
        }
    }
}

const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
