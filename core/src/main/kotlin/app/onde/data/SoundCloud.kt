package app.onde.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToLong

private const val PREFIX = "sc:"

/** Les titres SoundCloud ont pour identifiant « sc:artiste:titre », d'après leur adresse. */
fun isSoundCloud(id: String) = id.startsWith(PREFIX)

/** Nom du fournisseur d'un titre, ou d'une playlist d'après son adresse. */
fun sourceName(id: String) =
    if (isSoundCloud(id) || "soundcloud.com/" in id) "SoundCloud" else if (isAudiomack(id) || "audiomack.com/" in id) "Audiomack"
    else if (isBandcamp(id) || "bandcamp.com/" in id) "Bandcamp" else if (isHearthis(id) || "hearthis.at/" in id) "hearthis.at" else "YouTube"

/** Adresse publique d'un titre, pour le partager. */
fun trackUrl(id: String) =
    if (isSoundCloud(id)) "https://soundcloud.com/" + id.removePrefix(PREFIX).replace(':', '/')
    else if (isAudiomack(id)) audiomackUrl(id) else if (isBandcamp(id)) bandcampUrl(id)
    else if (isHearthis(id)) hearthisUrl(id) else YouTube.watchUrl(id)

/**
 * Titre SoundCloud vu comme un seul fichier MP4 : [header], puis les segments dont [urls] et [sizes] donnent
 * l'adresse et la taille. [quality] est le débit en kbit/s.
 */
class SegmentedAudio(val quality: Int, val header: ByteArray, val sizes: LongArray, val urls: List<String>, val expiresAt: Long) {
    val total = header.size + sizes.sum()
}

/** Tout ce qui parle à SoundCloud passe par ici. */
class SoundCloud(private val http: OkHttpClient) {
    private val service = ServiceList.SoundCloud
    private val sources = ConcurrentHashMap<String, SegmentedAudio>()
    /** En-tête et tailles par titre et débit : ils ne changent pas quand les adresses expirent. */
    private val layouts = ConcurrentHashMap<String, Pair<ByteArray, LongArray>>()

    init { initExtractor(http) }

    /** Titres ou playlists ; rien pour les autres filtres. Les extraits de 30 s, réservés aux abonnés, sont écartés. */
    suspend fun search(query: String, filter: SearchFilter): SearchResults = when (filter) {
        SearchFilter.Songs -> SearchResults(tracks = find(query, "tracks").toSoundCloudTracks().filter { it.duration !in 1..30 })
        SearchFilter.Playlists -> SearchResults(
            playlists = find(query, "playlists").filterIsInstance<PlaylistInfoItem>()
                .map { RemotePlaylist(it.url, it.name, it.uploaderName.orEmpty(), it.thumbnails.best()) },
        )
        else -> SearchResults()
    }

    suspend fun suggestions(query: String): List<String> = io { service.suggestionExtractor.suggestionList(query) }

    /** Photo du compte de l'artiste [name], s'il existe. */
    suspend fun picture(name: String): String? =
        find(name, "users").firstOrNull { artistKey(it.name) == artistKey(name) }?.thumbnails?.best()

    private suspend fun find(query: String, filter: String): List<InfoItem> =
        io { SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(query, listOf(filter), "")).relatedItems }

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
        RemotePlaylist(url, info.name, info.uploaderName.orEmpty(), info.thumbnails.best()) to items.toSoundCloudTracks()
    }

    /** Titres similaires à [id], sans [id] lui-même. */
    suspend fun radio(id: String): List<Track> = io {
        StreamInfo.getInfo(service, trackUrl(id)).relatedItems.toSoundCloudTracks().filter { it.id != id && it.isSong() }
    }

    /** Segments du flux audio (bloquant). [quality] impose le débit déjà entamé dans le cache. */
    fun audio(id: String, quality: Int?, highQuality: Boolean): SegmentedAudio {
        sources[id]?.let {
            if (it.expiresAt > System.currentTimeMillis() && (quality == null || it.quality == quality)) return it
        }
        // SoundCloud ne sert plus que du HLS : une liste de segments MP4 sans chiffrement.
        val streams = StreamInfo.getInfo(service, trackUrl(id)).audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.HLS && it.id.orEmpty().startsWith("aac") && it.averageBitrate > 0 }
        if (streams.isEmpty()) throw IOException("Aucun flux audio pour ce titre")
        val stream = when {
            quality != null -> streams.firstOrNull { it.averageBitrate == quality } ?: throw FormatGoneException()
            highQuality -> streams.maxBy { it.averageBitrate }
            else -> streams.minBy { it.averageBitrate }
        }
        val base = stream.content.toHttpUrl()
        var init: String? = null
        var duration = 0.0
        val urls = ArrayList<String>()
        val durations = ArrayList<Double>()
        for (line in get(stream.content).decodeToString().lineSequence().map { it.trim() }) when {
            line.startsWith("#EXT-X-KEY") && "METHOD=NONE" !in line -> throw IOException("Ce titre est protégé")
            line.startsWith("#EXT-X-MAP") -> init = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
            line.startsWith("#EXTINF:") -> duration = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
            line.isNotEmpty() && !line.startsWith("#") -> {
                urls += base.resolve(line)?.toString() ?: throw IOException("Segment illisible")
                durations += duration
            }
        }
        if (init == null || urls.isEmpty()) throw IOException("Format SoundCloud inattendu")
        val (header, sizes) = layouts.getOrPut("$id/${stream.averageBitrate}") {
            val sizes = runBlocking(Dispatchers.IO.limitedParallelism(8)) { urls.map { async { sizeOf(it) } }.awaitAll() }.toLongArray()
            get(base.resolve(init)!!.toString()) + index(durations, sizes) to sizes
        }
        if (sizes.size != urls.size) throw FormatGoneException()
        val expire = Regex("[?&]expires=(\\d+)").find(stream.content)?.groupValues?.get(1)?.toLongOrNull()
        val expiresAt = expire?.let { it * 1000 - 2 * 60_000 } ?: (System.currentTimeMillis() + 5 * 60_000)
        return SegmentedAudio(stream.averageBitrate, header, sizes, urls, expiresAt).also { sources[id] = it }
    }

    fun forgetAudio(id: String) { sources.remove(id) }

    private fun get(url: String): ByteArray = http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use {
        if (!it.isSuccessful) throw IOException("SoundCloud a répondu ${it.code}")
        it.body.bytes()
    }

    private fun sizeOf(url: String): Long = http.newCall(Request.Builder().url(url).head().header("User-Agent", USER_AGENT).build()).execute().use {
        it.header("Content-Length")?.toLongOrNull()?.takeIf { size -> it.isSuccessful && size > 0 } ?: throw IOException("SoundCloud a répondu ${it.code}")
    }

    /**
     * Index MP4 (boîte « sidx ») de tout le titre : sans lui le lecteur ne pourrait pas se déplacer dans un
     * fichier fait de segments mis bout à bout.
     */
    private fun index(durations: List<Double>, sizes: LongArray): ByteArray {
        val box = ByteBuffer.allocate(32 + 12 * sizes.size)
        box.putInt(box.capacity()).put("sidx".toByteArray()).putInt(0)
        box.putInt(1).putInt(1000) // piste 1, durées en millisecondes
        box.putInt(0).putInt(0).putShort(0).putShort(sizes.size.toShort())
        var elapsed = 0.0
        for (i in sizes.indices) {
            // Arrondi sur le cumul, pour ne pas dériver au fil des segments.
            val start = (elapsed * 1000).roundToLong()
            elapsed += durations[i]
            box.putInt(sizes[i].toInt()).putInt(((elapsed * 1000).roundToLong() - start).toInt()).putInt(0x90000000.toInt())
        }
        return box.array()
    }

    private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO) { block() }
}

private fun List<InfoItem>.toSoundCloudTracks(): List<Track> = filterIsInstance<StreamInfoItem>().mapNotNull { item ->
    val path = Regex("^https?://(?:www\\.|m\\.)?soundcloud\\.com/([\\w-]+)/([\\w-]+)/?(?:\\?.*)?$").find(item.url)?.groupValues ?: return@mapNotNull null
    Track(
        id = "$PREFIX${path[1]}:${path[2]}",
        title = item.name,
        artist = item.uploaderName.orEmpty(),
        duration = item.duration.coerceAtLeast(0).toInt(),
        cover = item.thumbnails.best(),
    )
}.distinctBy { it.id }
