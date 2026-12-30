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
import app.onde.data.isAudiomack
import app.onde.data.isBandcamp
import app.onde.data.isHearthis
import app.onde.data.isSoundCloud
import app.onde.data.sourceName
import okhttp3.Request
import okhttp3.Response
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream

/**
 * Lit l'URI stable `onde://track/<id>` : l'URL réelle, qui expire, n'est demandée qu'au moment d'un accès réseau.
 * Un titre entièrement en cache se lit donc sans aucune requête.
 *
 * YouTube bride les longs téléchargements, d'où la lecture par morceaux ; Audiomack, Bandcamp et hearthis.at se lisent de la même façon. SoundCloud découpe lui-même
 * chaque titre en segments, lus ici l'un après l'autre comme un seul fichier.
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
        if (isSoundCloud(id)) return openSegment(id)
        repeat(2) { attempt ->
            val itag = app.cache.itagOf(id)
            val source = try {
                if (isAudiomack(id)) app.audiomack.audio(id, itag, app.settings.highQuality.value)
                else if (isBandcamp(id)) app.bandcamp.audio(id, itag)
                else if (isHearthis(id)) app.hearthis.audio(id, itag)
                else app.youtube.audio(id, itag, app.settings.highQuality.value)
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
            if (isAudiomack(id)) app.audiomack.forgetAudio(id) else if (isBandcamp(id)) app.bandcamp.forgetAudio(id)
            else if (isHearthis(id)) app.hearthis.forgetAudio(id) else app.youtube.forgetAudio(id)
            if (attempt == 1) throw IOException("${sourceName(id)} a répondu ${r.code}")
        }
    }

    /** Ouvre le segment SoundCloud qui contient [position], ou l'en-tête du fichier. */
    private fun openSegment(id: String) {
        repeat(2) { attempt ->
            val audio = try {
                app.soundcloud.audio(id, app.cache.itagOf(id), app.settings.highQuality.value)
            } catch (e: ExtractionException) {
                throw IOException(e.message, e)
            }
            total = audio.total
            if (position >= total) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            app.cache.setItag(id, audio.quality)
            val header = audio.header
            if (position < header.size) {
                stream = ByteArrayInputStream(header, position.toInt(), header.size - position.toInt())
                return
            }
            var index = 0
            var start = header.size.toLong()
            while (position >= start + audio.sizes[index]) start += audio.sizes[index++]
            val offset = position - start
            // Le début d'un segment est toujours relu en entier, pour y neutraliser son index (voir hideIndex).
            val from = if (offset < SEGMENT_START) 0 else offset
            val r = app.http.newCall(
                Request.Builder().url(audio.urls[index]).header("User-Agent", USER_AGENT).header("Range", "bytes=$from-").build()
            ).execute()
            if (r.code == 206 || (r.code == 200 && from == 0L)) {
                response = r
                val body = r.body.byteStream()
                stream = if (from > 0) body else {
                    val first = ByteArray(SEGMENT_START)
                    var read = 0
                    while (read < first.size) { val n = body.read(first, read, first.size - read); if (n == -1) break; read += n }
                    hideIndex(first, read)
                    SequenceInputStream(ByteArrayInputStream(first, offset.toInt(), read - offset.toInt()), body)
                }
                return
            }
            r.close()
            // Adresses expirées : on en redemande.
            app.soundcloud.forgetAudio(id)
            if (attempt == 1) throw IOException("SoundCloud a répondu ${r.code}")
        }
    }

    /**
     * Chaque segment porte un index « sidx » qui ne décrit que lui. Le lecteur le prendrait pour celui du
     * fichier entier : on le change en boîte « free », ignorée, et seul compte l'index placé dans l'en-tête.
     */
    private fun hideIndex(bytes: ByteArray, length: Int) {
        var i = 0
        while (i + 8 <= length) {
            val type = String(bytes, i + 4, 4, Charsets.ISO_8859_1)
            if (type == "sidx") { "free".toByteArray().copyInto(bytes, i + 4); return }
            val size = ((bytes[i].toInt() and 255) shl 24) or ((bytes[i + 1].toInt() and 255) shl 16) or
                ((bytes[i + 2].toInt() and 255) shl 8) or (bytes[i + 3].toInt() and 255)
            if (type == "moof" || size < 8) return
            i += size
        }
    }

    override fun getUri(): Uri? = spec?.uri

    private fun closeResponse() { response?.close(); response = null; stream = null }

    override fun close() {
        closeResponse()
        spec = null
        if (opened) { opened = false; transferEnded() }
    }

    private companion object { const val CHUNK = 1024L * 1024; const val SEGMENT_START = 64 }
}
