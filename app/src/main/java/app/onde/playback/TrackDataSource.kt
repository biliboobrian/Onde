package app.onde.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import app.onde.OndeApp
import app.onde.data.USER_AGENT
import okhttp3.Request
import okhttp3.Response
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import java.io.IOException
import java.io.InputStream

/**
 * Lit l'URI stable `onde://track/<id>` : l'URL réelle, qui expire, n'est demandée qu'au moment d'un accès réseau.
 * Un titre entièrement en cache se lit donc sans aucune requête.
 *
 * YouTube bride les longs téléchargements, d'où la lecture par morceaux.
 */
@OptIn(UnstableApi::class)
class TrackDataSource(private val app: OndeApp) : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var response: Response? = null
    private var stream: InputStream? = null
    private var position = 0L
    private var remaining = 0L
    private var total = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        transferInitializing(dataSpec)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else dataSpec.length
        openChunk()
        remaining = minOf(remaining, total - position)
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        var read = stream!!.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (read == -1) {
            openChunk()
            read = stream!!.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (read == -1) throw IOException("Flux interrompu")
        }
        position += read
        remaining -= read
        bytesTransferred(read)
        return read
    }

    private fun openChunk() {
        closeResponse()
        val id = spec!!.uri.lastPathSegment!!
        repeat(2) { attempt ->
            val source = try {
                app.youtube.audio(id, app.cache.itagOf(id), app.settings.highQuality.value)
            } catch (e: ExtractionException) {
                throw IOException(e.message, e)
            }
            val last = position + minOf(CHUNK, remaining) - 1
            val r = app.http.newCall(
                Request.Builder().url(source.url).header("User-Agent", USER_AGENT)
                    .header("Range", "bytes=$position-$last").build()
            ).execute()
            if (r.code == 206) {
                total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                    ?: run { r.close(); throw IOException("Taille du flux inconnue") }
                app.cache.setItag(id, source.itag)
                response = r
                stream = r.body.byteStream()
                return
            }
            r.close()
            if (r.code == 416) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            // URL expirée ou liée à une autre adresse IP (passage Wi-Fi → 4G) : on en redemande une.
            app.youtube.forgetAudio(id)
            if (attempt == 1) throw IOException("YouTube a répondu ${r.code}")
        }
    }

    override fun getUri(): Uri? = spec?.uri

    private fun closeResponse() { response?.close(); response = null; stream = null }

    override fun close() {
        closeResponse()
        spec = null
        if (opened) { opened = false; transferEnded() }
    }

    private companion object { const val CHUNK = 1024L * 1024 }
}
