package app.onde.playback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import app.onde.OndeApp
import app.onde.data.Station
import app.onde.data.Track
import app.onde.data.isStation
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

private val uids = AtomicLong(System.currentTimeMillis())

/** [fromRadio] : choisi par l'app et non par l'utilisateur, donc remplaçable par une meilleure version. */
fun Track.toMediaItem(fromRadio: Boolean = false, uid: Long = uids.incrementAndGet()): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(trackUri(id))
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title).setArtist(artist).setArtworkUri(cover.toUri())
            .setIsPlayable(true).setIsBrowsable(false)
            // uid distingue deux occurrences du même titre dans la file.
            .setExtras(bundleOf("duration" to duration, "uid" to uid, "radio" to fromRadio))
            .build()
    )
    .build()

fun MediaItem.toTrack() = Track(
    id = mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString().orEmpty(),
    duration = mediaMetadata.extras?.getInt("duration") ?: 0,
    cover = mediaMetadata.artworkUri?.toString().orEmpty(),
)

/**
 * Une station en direct dans la file. Son adresse voyage dans les extras : entre l'interface et le service,
 * seuls l'identifiant et les métadonnées d'un élément sont transmis.
 */
fun Station.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(url)
    .setMimeType(if (hls) MimeTypes.APPLICATION_M3U8 else null)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(name).setArtist(detail).setArtworkUri(logo.toUri())
            .setIsPlayable(true).setIsBrowsable(false)
            .setExtras(bundleOf("duration" to 0, "uid" to uids.incrementAndGet(), "radio" to false, "stream" to url, "hls" to hls))
            .build()
    )
    .build()

val MediaItem.isStation: Boolean get() = isStation(mediaId)

fun MediaItem.toStation(): Station? {
    val stream = mediaMetadata.extras?.getString("stream") ?: return null
    return Station(mediaId, mediaMetadata.title?.toString().orEmpty(), stream, mediaMetadata.artworkUri?.toString().orEmpty(),
        mediaMetadata.artist?.toString().orEmpty(), mediaMetadata.extras?.getBoolean("hls") == true)
}

/** Rend à un élément reçu d'un contrôleur l'adresse qu'il a perdue en route. */
fun MediaItem.playable(): MediaItem {
    val station = toStation() ?: return buildUpon().setUri(trackUri(mediaId)).build()
    return buildUpon().setUri(station.url).setMimeType(if (station.hls) MimeTypes.APPLICATION_M3U8 else null).build()
}

/** Source du lecteur : les titres passent par le cache, les stations en direct vont droit au réseau. */
@OptIn(UnstableApi::class)
fun playbackSources(app: OndeApp): DataSource.Factory {
    val live = DefaultHttpDataSource.Factory().setUserAgent("Onde/1.0").setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(10_000)
    return DataSource.Factory { MixedDataSource(app.cache.dataSourceFactory.createDataSource(), live.createDataSource()) }
}

@OptIn(UnstableApi::class)
private class MixedDataSource(private val tracks: DataSource, private val live: DataSource) : DataSource {
    private var current: DataSource? = null
    override fun addTransferListener(listener: TransferListener) { tracks.addTransferListener(listener); live.addTransferListener(listener) }
    override fun open(spec: DataSpec): Long = (if (spec.uri.scheme == "onde") tracks else live).also { current = it }.open(spec)
    override fun read(buffer: ByteArray, offset: Int, length: Int) = current!!.read(buffer, offset, length)
    override fun getUri(): Uri? = current?.uri
    // Les en-têtes annoncent les titres diffusés par la station (ICY) : le lecteur les lit ici.
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun close() { current?.close(); current = null }
}

val MediaItem.uid: Long get() = mediaMetadata.extras?.getLong("uid") ?: 0
val MediaItem.fromRadio: Boolean get() = mediaMetadata.extras?.getBoolean("radio") == true

/** Pochettes de la notification et de l'autoradio, servies par le cache d'images : elles marchent hors-ligne. */
@OptIn(UnstableApi::class)
class CoverLoader(private val app: OndeApp, private val scope: CoroutineScope) : BitmapLoader {
    override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = SettableFuture.create<Bitmap>().apply {
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
        if (bitmap != null) set(bitmap) else setException(IllegalArgumentException("Image illisible"))
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            val request = ImageRequest.Builder(app).data(uri.toString()).size(512).allowHardware(false).build()
            when (val result = SingletonImageLoader.get(app).execute(request)) {
                is SuccessResult -> future.set(result.image.toBitmap())
                is ErrorResult -> future.setException(result.throwable)
            }
        }
        return future
    }
}
