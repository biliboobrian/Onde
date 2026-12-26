package app.onde.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** Fréquence centrale de chaque bande, en hertz. */
val EQ_BANDS = listOf(60, 230, 910, 3600, 14000)
const val EQ_MAX_DB = 10

/** Réglages tout prêts, en décibels par bande. */
enum class EqPreset(val label: String, val gains: List<Int>) {
    Flat("Neutre", listOf(0, 0, 0, 0, 0)),
    // Le bruit de roulement masque surtout les graves ; un léger creux évite que l'habitacle résonne.
    Car("Voiture", listOf(5, -1, 0, 3, 4)),
    Bass("Basses", listOf(6, 3, 0, 0, 0)),
    Voice("Voix", listOf(-3, 0, 3, 3, 0)),
    Treble("Aigus", listOf(0, 0, 0, 3, 5)),
    Night("Nuit", listOf(-5, -1, 0, 0, -2)),
}

/**
 * Égaliseur à cinq bandes (filtres « peaking » en cascade). Le niveau général est baissé d'autant que la bande
 * la plus poussée, pour que le son ne sature jamais.
 */
class Equalizer(private val sampleRate: Int, private val channels: Int, gains: List<Int>) {
    private class Filter(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double, channels: Int) {
        val z1 = DoubleArray(channels)
        val z2 = DoubleArray(channels)

        fun process(x: Double, c: Int): Double {
            val y = b0 * x + z1[c]
            z1[c] = b1 * x - a1 * y + z2[c]
            z2[c] = b2 * x - a2 * y
            return y
        }

        fun power(w: Double): Double {
            val num = square(b0 + b1 * cos(w) + b2 * cos(2 * w)) + square(b1 * sin(w) + b2 * sin(2 * w))
            val den = square(1 + a1 * cos(w) + a2 * cos(2 * w)) + square(a1 * sin(w) + a2 * sin(2 * w))
            return num / den
        }

        private fun square(v: Double) = v * v
    }

    private val filters = EQ_BANDS.zip(gains).filter { (hz, db) -> db != 0 && hz < sampleRate * 0.45 }.map { (hz, db) -> peaking(hz, db) }.toTypedArray()

    /** Réduction appliquée à tout le signal. */
    private val headroom: Double = run {
        val peak = (0..240).maxOf { i -> responseDb(20 * 1000.0.pow(i / 240.0)) }
        10.0.pow(-maxOf(0.0, peak) / 20)
    }

    fun process(sample: Float, channel: Int): Float {
        var v = sample * headroom
        for (f in filters) v = f.process(v, channel)
        return v.toFloat()
    }

    /** Gain des filtres à une fréquence, sans la réduction générale. */
    private fun responseDb(hz: Double): Double {
        if (hz >= sampleRate / 2.0) return 0.0
        return filters.sumOf { 10 * log10(it.power(2 * PI * hz / sampleRate)) }
    }

    private fun peaking(hz: Int, db: Int): Filter {
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * hz / sampleRate
        val alpha = sin(w) / (2 * 0.8)
        val a0 = 1 + alpha / a
        return Filter((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha / a) / a0, channels)
    }
}

/** Branche l'égaliseur dans le lecteur. Il reste en place même désactivé, pour pouvoir l'allumer sans couper le son. */
@OptIn(UnstableApi::class)
class EqualizerProcessor : BaseAudioProcessor() {
    /** Gains voulus, ou null si l'égaliseur est éteint. */
    @Volatile var gains: List<Int>? = null
    private var applied: List<Int>? = null
    private var equalizer: Equalizer? = null

    override fun onConfigure(input: AudioFormat): AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT) throw UnhandledAudioFormatException(input)
        return input
    }

    override fun queueInput(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        val wanted = gains?.takeIf { g -> g.any { it != 0 } }
        if (wanted != applied) {
            applied = wanted
            equalizer = wanted?.let { Equalizer(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, it) }
        }
        val output = replaceOutputBuffer(input.remaining())
        val eq = equalizer
        if (eq == null) output.put(input)
        else {
            val channels = inputAudioFormat.channelCount
            var c = 0
            if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) while (input.hasRemaining()) {
                output.putFloat(eq.process(input.getFloat(), c)); c = (c + 1) % channels
            } else while (input.hasRemaining()) {
                val v = eq.process(input.getShort() / 32768f, c) * 32768f
                output.putShort(Math.round(v).coerceIn(-32768, 32767).toShort()); c = (c + 1) % channels
            }
        }
        output.flip()
    }

    // Le format a pu changer : les filtres sont refaits au prochain tampon.
    override fun onFlush() { applied = null; equalizer = null }
    override fun onReset() = onFlush()
}
