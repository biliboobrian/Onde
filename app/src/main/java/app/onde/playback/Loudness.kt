package app.onde.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.EOFException
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.pow

/**
 * Mesure le volume perçu d'un titre en cache (en LUFS, d'après la norme ITU-R BS.1770),
 * sur huit extraits répartis dans le morceau : une fraction de seconde de calcul au lieu de tout décoder.
 */
@OptIn(UnstableApi::class)
class Loudness(private val cache: AudioCache) {
    private val one = Mutex()

    /** null si le titre n'est pas entièrement en cache ou est illisible. */
    suspend fun measure(id: String): Float? = one.withLock {
        val length = cache.lengthOf(id) ?: return null
        if (length > MAX_BYTES || !cache.isComplete(id)) return null
        runInterruptible(Dispatchers.Default) { runCatching { decode(id, length) }.onFailure { Log.w("Onde", "Mesure du volume impossible pour $id", it) }.getOrNull() }
    }

    private fun decode(id: String, length: Long): Float? {
        val extractor = MediaExtractor()
        val source = InMemory(load(id, length.toInt()))
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val duration = format.getLong(MediaFormat.KEY_DURATION)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            val meter = LoudnessMeter()
            for (i in 0 until WINDOWS) {
                if (Thread.interrupted()) throw InterruptedException()
                extractor.seekTo(duration * (2 * i + 1) / (2 * WINDOWS), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                codec.flush()
                window(extractor, codec, meter)
            }
            return meter.result()
        } finally {
            runCatching { codec?.release() }
            extractor.release()
            source.close()
        }
    }

    private fun load(id: String, length: Int): ByteArray {
        val bytes = ByteArray(length)
        val source = cache.offlineSource()
        try {
            source.open(DataSpec(trackUri(id)))
            var done = 0
            while (done < length) {
                val n = source.read(bytes, done, length - done)
                if (n == C.RESULT_END_OF_INPUT) throw EOFException()
                done += n
            }
        } finally {
            source.close()
        }
        return bytes
    }

    private fun window(extractor: MediaExtractor, codec: MediaCodec, meter: LoudnessMeter) {
        val info = MediaCodec.BufferInfo()
        val start = extractor.sampleTime
        var ended = false
        var idle = 0
        while (idle < 50) {
            if (!ended) {
                val i = codec.dequeueInputBuffer(5_000)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0 || extractor.sampleTime - start > WINDOW_US) {
                        // Pas de marqueur de fin : le décodeur doit resservir pour l'extrait suivant.
                        codec.queueInputBuffer(i, 0, 0, 0, 0)
                        ended = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o >= 0) {
                idle = 0
                val out = codec.getOutputFormat(o)
                val pcm = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                pcm.position(info.offset).limit(info.offset + info.size)
                val float = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                val samples = if (float) pcm.asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }
                else pcm.asShortBuffer().let { b -> FloatArray(b.remaining()) { b.get() / 32768f } }
                meter.add(samples, out.getInteger(MediaFormat.KEY_CHANNEL_COUNT), out.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                codec.releaseOutputBuffer(o, false)
            } else if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (ended && ++idle > 4) return
                if (!ended) idle++
            }
        }
    }

    private companion object { const val WINDOWS = 8; const val WINDOW_US = 3_000_000L; const val MAX_BYTES = 30L * 1024 * 1024 }
}

/** Volume à appliquer pour que tous les titres sonnent pareil. On ne fait que baisser, donc jamais de saturation. */
fun volumeFor(lufs: Float?): Float = 10f.pow(((TARGET_LUFS - (lufs ?: TYPICAL_LUFS)) / 20f)).coerceIn(0.1f, 1f)

private const val TARGET_LUFS = -16f
/** Supposé tant que le titre n'est pas mesuré : niveau courant d'un morceau récent. */
private const val TYPICAL_LUFS = -10f

/** Sonomètre BS.1770 : pondération K, blocs de 400 ms, exclusion des silences et passages faibles. */
class LoudnessMeter {
    private val blocks = ArrayList<Double>()
    private var filters = emptyArray<Array<Biquad>>()
    private var sum = 0.0
    private var count = 0

    fun add(samples: FloatArray, channels: Int, rate: Int) {
        if (filters.size != channels) filters = Array(channels) { arrayOf(Biquad.shelf(), Biquad.highPass()) }
        val block = rate * 4 / 10
        for (frame in 0 until samples.size / channels) {
            for (c in 0 until channels) {
                val y = filters[c][1].next(filters[c][0].next(samples[frame * channels + c].toDouble()))
                sum += y * y
            }
            if (++count == block) { blocks += sum / count; sum = 0.0; count = 0 }
        }
    }

    fun result(): Float? {
        val audible = blocks.filter { lufs(it) > -70 }
        if (audible.isEmpty()) return null
        val gate = lufs(audible.average()) - 10
        return lufs(audible.filter { lufs(it) > gate }.average()).toFloat()
    }

    private fun lufs(power: Double) = -0.691 + 10 * log10(power.coerceAtLeast(1e-12))

    /** Coefficients de la norme à 48 kHz ; l'écart à 44,1 kHz est négligeable ici. */
    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        private var z1 = 0.0
        private var z2 = 0.0
        fun next(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        companion object {
            fun shelf() = Biquad(1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585)
            fun highPass() = Biquad(1.0, -2.0, 1.0, -1.99004745483398, 0.99007225036621)
        }
    }
}

/** Copie en mémoire du titre : l'extracteur d'Android saute sans cesse d'un endroit à l'autre du fichier. */
private class InMemory(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= bytes.size) return -1
        val n = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
        return n
    }
    override fun close() {}
}
