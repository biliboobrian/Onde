package app.onde.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val PREFIX = "bc:"

/** Les titres Bandcamp ont pour identifiant « bc:artiste:titre », d'après leur adresse artiste.bandcamp.com/track/titre. */
fun isBandcamp(id: String) = id.startsWith(PREFIX)

/** Adresse publique d'un titre Bandcamp. */
fun bandcampUrl(id: String) = id.split(':').let { "https://${it.getOrElse(1) { "" }}.bandcamp.com/track/${it.getOrElse(2) { "" }}" }

private val trackLink = Regex("^https?://([\\w-]+)\\.bandcamp\\.com/+track/([\\w-]+)")
private val albumLink = Regex("^https?://[\\w-]+\\.bandcamp\\.com/+album/[\\w-]+")
private val expiry = Regex("[?&]ts=(\\d+)")

/**
 * Tout ce qui parle à Bandcamp passe par ici. Seules les pages en artiste.bandcamp.com sont gardées : celles
 * que des artistes hébergent sous leur propre nom de domaine ne se distinguent pas d'un autre site.
 */
class Bandcamp(http: OkHttpClient) {
    private val service = ServiceList.Bandcamp
    private val sources = ConcurrentHashMap<String, AudioSource>()

    init { initExtractor(http) }

    /** Titres ou albums : Bandcamp n'a ni vidéos ni playlists. La recherche ne donne pas la durée des titres. */
    suspend fun search(query: String, filter: SearchFilter): SearchResults = when (filter) {
        SearchFilter.Songs -> SearchResults(tracks = find(query).filterIsInstance<StreamInfoItem>().mapNotNull { track(it) }.distinctBy { it.id })
        SearchFilter.Albums -> SearchResults(playlists = find(query).filterIsInstance<PlaylistInfoItem>().mapNotNull { item ->
            albumLink.find(item.url)?.let { RemotePlaylist(it.value, item.name, item.uploaderName.orEmpty(), item.thumbnails.cover()) }
        })
        else -> SearchResults()
    }

    /** Photo de la page de l'artiste [name], si elle existe. */
    suspend fun picture(name: String): String? =
        find(name).filterIsInstance<ChannelInfoItem>().firstOrNull { artistKey(it.name) == artistKey(name) }?.thumbnails?.cover()?.ifEmpty { null }

    private suspend fun find(query: String): List<InfoItem> =
        io { SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(query, emptyList(), "")).relatedItems }

    /** Album, à partir de son adresse. */
    suspend fun playlist(url: String): Pair<RemotePlaylist, List<Track>> = io {
        val link = albumLink.find(url)?.value ?: throw IOException("Lien Bandcamp inconnu")
        val info = PlaylistInfo.getInfo(service, link)
        val cover = info.thumbnails.cover()
        val author = info.uploaderName.orEmpty()
        RemotePlaylist(link, info.name, author, cover) to info.relatedItems.mapNotNull { track(it, author, cover) }.distinctBy { it.id }
    }

    /**
     * Titres similaires à [id], sans [id] lui-même. Bandcamp recommande des albums, pas des titres : on prend
     * quelques titres dans chacun.
     */
    suspend fun radio(id: String): List<Track> = coroutineScope {
        val albums = io { StreamInfo.getInfo(service, bandcampUrl(id)).relatedItems }.filterIsInstance<PlaylistInfoItem>()
            .mapNotNull { albumLink.find(it.url)?.value }.distinct().take(4)
        val picked = albums.map { album ->
            async {
                // Un album illisible ne prive pas des autres.
                try { playlist(album).second.filter { it.isSong() }.shuffled().take(3) }
                catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            }
        }.awaitAll()
        interleave(picked).filter { it.id != id }.distinctBy { it.id }
    }

    /** URL du flux audio (bloquant) : un MP3, seul format que Bandcamp sert sans achat. [itag] est son débit. */
    fun audio(id: String, itag: Int?): AudioSource {
        sources[id]?.let {
            if (it.expiresAt > System.currentTimeMillis() && (itag == null || it.itag == itag)) return it
        }
        val stream = StreamInfo.getInfo(service, bandcampUrl(id)).audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { it.averageBitrate } ?: throw IOException("Aucun flux audio pour ce titre")
        val quality = stream.averageBitrate.coerceAtLeast(1)
        if (itag != null && itag != quality) throw FormatGoneException()
        val expire = expiry.find(stream.content)?.groupValues?.get(1)?.toLongOrNull()
        val expiresAt = expire?.let { it * 1000 - 2 * 60_000 } ?: (System.currentTimeMillis() + 10 * 60_000)
        return AudioSource(stream.content, quality, expiresAt).also { sources[id] = it }
    }

    fun forgetAudio(id: String) { sources.remove(id) }

    /** [author] et [cover] complètent les titres d'un album, qui ne les répètent pas. */
    private fun track(item: StreamInfoItem, author: String = "", cover: String = ""): Track? {
        val (artist, slug) = trackLink.find(item.url)?.destructured ?: return null
        // La recherche présente l'auteur ainsi : « from Album by Artiste ».
        val by = item.uploaderName.orEmpty().let { if (it.startsWith("from ") && " by " in it) it.substringAfterLast(" by ") else it }
        return Track(
            id = "$PREFIX$artist:$slug",
            title = item.name,
            artist = by.ifEmpty { author },
            duration = item.duration.coerceAtLeast(0).toInt(),
            cover = item.thumbnails.cover().ifEmpty { cover },
        )
    }

    /** Les pochettes sont proposées en 1200 px : la version 700 px suffit et pèse bien moins. */
    private fun List<Image>.cover() = best().replace(Regex("_10\\.jpg$"), "_16.jpg")

    private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO) { block() }
}
