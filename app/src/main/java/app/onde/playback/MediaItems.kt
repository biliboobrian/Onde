package app.onde.playback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import app.onde.OndeApp
import app.onde.data.Track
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
