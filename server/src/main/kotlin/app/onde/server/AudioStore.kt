package app.onde.server

import app.onde.data.Audiomack
import app.onde.data.Bandcamp
import app.onde.data.Hearthis
import app.onde.data.SoundCloud
import app.onde.data.USER_AGENT
import app.onde.data.YouTube
import app.onde.data.isAudiomack
import app.onde.data.isBandcamp
import app.onde.data.isHearthis
import app.onde.data.isSoundCloud
import app.onde.data.sourceName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/** Fichier audio lisible : [available] donne le nombre d'octets déjà écrits, en attendant s'il le faut qu'il dépasse la position demandée. */
class Audio(val file: File, val size: Long, val mime: String, val available: suspend (Long) -> Long)

/**
 * Cache audio du serveur. Chaque titre est téléchargé une fois, en entier, du début à la fin ; il se lit pendant
 * qu'il arrive. Quand le cache est plein, les titres dont la date est la plus ancienne partent en premier : cette
 * date est celle de la mise en cache, repoussée à chaque écoute. Les titres qu'un compte garde hors-ligne restent.
 */
class AudioStore(
    private val dir: File, private val db: Db, private val http: OkHttpClient, private val limit: () -> Long,
    private val youtube: YouTube, private val soundcloud: SoundCloud, private val audiomack: Audiomack, private val bandcamp: Bandcamp,
    private val hearthis: Hearthis,
    private val scope: CoroutineScope,
) {
    private class Download(val file: File) {
        val size = CompletableDeferred<Long>()
        val mime = CompletableDeferred<String>()
        /** Octets écrits ; -1 après un échec. */
        val written = MutableStateFlow(0L)
        @Volatile var done = false
    }

    private val log = LoggerFactory.getLogger("audio")
    private val downloads = ConcurrentHashMap<String, Download>()
    private val reading = ConcurrentHashMap<String, Int>()
    /** YouTube bloque les rafales : peu de téléchargements à la fois. */
    private val slots = Semaphore(3)
    private val ffmpeg = runCatching { ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start().apply { inputStream.readAllBytes() }.waitFor() == 0 }.getOrDefault(false)

    init {
        dir.mkdirs()
        // Un fichier sans ligne en base est un téléchargement interrompu par un arrêt du serveur.
        val known = db.query("SELECT id FROM audio") { name(it.getString(1)) }.toHashSet()
        dir.listFiles()?.filter { it.name !in known }?.forEach { it.delete() }
        // À l'inverse, une ligne sans fichier : le dossier de musique a changé de place, ou a été vidé à la main.
        val gone = db.query("SELECT id FROM audio") { it.getString(1) }.filter { !file(it).isFile }
        if (gone.isNotEmpty()) {
            db.tx { gone.forEach { db.update("DELETE FROM audio WHERE id = ?", it) } }
            log.warn("{} titres du cache absents de {} : ils seront retéléchargés à la demande", gone.size, dir.absolutePath)
        }
        if (!dir.canWrite()) log.error("Le dossier de musique {} n'est pas accessible en écriture : aucun titre ne pourra être lu", dir.absolutePath)
        if (!ffmpeg) log.warn("ffmpeg absent : le volume des titres ne sera pas mesuré")
    }

    private fun name(id: String) = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun file(id: String) = File(dir, name(id))

    fun isComplete(id: String) = db.query("SELECT 1 FROM audio WHERE id = ?", id) { 1 }.isNotEmpty()

    fun loudness(id: String): Float? = db.query("SELECT loudness FROM audio WHERE id = ?", id) { it.getObject(1) as? Number }.firstOrNull()?.toFloat()

    /** Le titre vient d'être écouté : sa date de cache devient celle de maintenant. */
    fun touch(id: String) = db.update("UPDATE audio SET date = ? WHERE id = ?", System.currentTimeMillis(), id)

    fun stats(): Pair<Int, Long> = db.query("SELECT COUNT(*), COALESCE(SUM(size), 0) FROM audio") { it.getInt(1) to it.getLong(2) }.first()

    /** Ouvre le titre, en lançant son téléchargement s'il n'est pas en cache, au nom du compte [by]. Échoue si le fournisseur ne le donne pas. */
    suspend fun open(id: String, by: String? = null): Audio {
        // Sous le même verrou que la fin d'un téléchargement : un titre tout juste terminé n'est pas relancé.
        val d = synchronized(downloads) {
            db.query("SELECT size, mime FROM audio WHERE id = ?", id) { it.getLong(1) to it.getString(2) }.firstOrNull()?.let { (size, mime) ->
                val file = file(id)
                if (file.length() == size) return Audio(file, size, mime) { size }
                db.update("DELETE FROM audio WHERE id = ?", id) // fichier disparu du disque
            }
            downloads.computeIfAbsent(id) { Download(file(id)).also { start(id, it, by) } }
        }
        return Audio(d.file, d.size.await(), d.mime.await()) { position ->
            d.written.first { it > position || it < 0 || d.done }.also { if (it < 0) throw IOException("Téléchargement interrompu") }
        }
    }

    /** Télécharge le titre s'il manque, et attend la fin. */
    suspend fun fetch(id: String) {
        val audio = open(id)
        var at = 0L
        while (at < audio.size) at = audio.available(at)
    }

    /** Compte les lectures en cours, pour ne pas évincer un fichier pendant qu'il est servi. */
    suspend fun <T> reading(id: String, block: suspend () -> T): T {
        reading.merge(id, 1, Int::plus)
        try { return block() } finally { reading.compute(id) { _, n -> if (n == null || n <= 1) null else n - 1 } }
    }

    private fun start(id: String, d: Download, by: String?) = scope.launch(Dispatchers.IO) {
        try {
            slots.withPermit {
                runInterruptible {
                    RandomAccessFile(d.file, "rw").use { out ->
                        out.setLength(0)
                        val write = { bytes: ByteArray, length: Int ->
                            if (out.filePointer == 0L) d.mime.complete(sniff(bytes))
                            out.write(bytes, 0, length)
                            d.written.value = out.filePointer
                        }
                        if (isSoundCloud(id)) segments(id, d, write) else chunks(id, d, write)
                    }
                }
            }
            val size = d.size.await()
            val mime = d.mime.await()
            synchronized(downloads) {
                db.update("INSERT OR REPLACE INTO audio(id, size, mime, date) VALUES (?, ?, ?, ?)", id, size, mime, System.currentTimeMillis())
                d.done = true
                downloads.remove(id)
            }
            db.event("download", by, "${db.trackLabel(id)} (${sourceName(id)}, ${megabytes(size)})")
            measure(id, d.file)
            evict()
        } catch (e: Throwable) {
            log.warn("Échec du téléchargement de {} : {}", id, e.toString())
            db.event("download_failed", by, "${db.trackLabel(id)} (${sourceName(id)}) : ${e.message ?: e.javaClass.simpleName}")
            d.size.completeExceptionally(e)
            d.mime.completeExceptionally(e)
            d.written.value = -1
            downloads.remove(id)
            d.file.delete()
        }
    }

    /** YouTube bride les longs téléchargements, d'où la lecture par morceaux ; Audiomack, Bandcamp et hearthis.at se lisent de la même façon. */
    private fun chunks(id: String, d: Download, write: (ByteArray, Int) -> Unit) {
        var position = 0L
        var total = Long.MAX_VALUE
        val buffer = ByteArray(64 * 1024)
        while (position < total) {
            var failure = 0
            while (true) {
                val url = when {
                    isAudiomack(id) -> audiomack.audio(id, null, true).url
                    isBandcamp(id) -> bandcamp.audio(id, null).url
                    isHearthis(id) -> hearthis.audio(id, null).url
                    else -> youtube.audio(id, null, highQuality = true, mp4 = true).url
                }
                val last = minOf(position + CHUNK, total) - 1
                val r = http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Range", "bytes=$position-$last").build()).execute()
                if (r.code == 206) {
                    r.use {
                        if (total == Long.MAX_VALUE) {
                            total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: throw IOException("Taille du flux inconnue")
                            d.size.complete(total)
                        }
                        val body = r.body.byteStream()
                        while (true) { val n = body.read(buffer); if (n < 0) break; write(buffer, n); position += n }
                    }
                    break
                }
                r.close()
                // URL expirée, ou refus passager du fournisseur (YouTube répond parfois 403 sans raison durable) :
                // on en redemande une, en laissant un peu plus de temps à chaque essai.
                if (isAudiomack(id)) audiomack.forgetAudio(id) else if (isBandcamp(id)) bandcamp.forgetAudio(id)
                else if (isHearthis(id)) hearthis.forgetAudio(id) else youtube.forgetAudio(id)
                if (++failure == RETRIES) throw IOException("${sourceName(id)} a répondu ${r.code}")
                Thread.sleep(1000L * failure * failure)
            }
        }
    }

    /** SoundCloud découpe chaque titre en segments, écrits ici l'un après l'autre comme un seul fichier MP4. */
    private fun segments(id: String, d: Download, write: (ByteArray, Int) -> Unit) {
        var audio = soundcloud.audio(id, null, true)
        d.size.complete(audio.total)
        write(forBrowsers(audio.header), audio.header.size)
        for (i in audio.urls.indices) {
            var failure = 0
            while (true) {
                val r = http.newCall(Request.Builder().url(audio.urls[i]).header("User-Agent", USER_AGENT).build()).execute()
                if (r.isSuccessful) {
                    val bytes = r.use { it.body.bytes() }
                    if (bytes.size.toLong() != audio.sizes[i]) throw IOException("Segment SoundCloud de taille inattendue")
                    hideIndex(bytes)
                    write(bytes, bytes.size)
                    break
                }
                r.close()
                if (++failure == 2) throw IOException("SoundCloud a répondu ${r.code}")
                // Adresses expirées : on en redemande, pour le même débit.
                soundcloud.forgetAudio(id)
                audio = soundcloud.audio(id, audio.quality, true)
            }
        }
    }

    /**
     * Adapte l'en-tête SoundCloud aux navigateurs, sans changer sa taille. Il annonce une durée nulle : on y
     * inscrit celle du titre, lue dans l'index. Et l'index compte en millisecondes alors que la piste compte en
     * échantillons : Chrome ne lit alors que le premier segment, d'où la conversion dans l'unité de la piste.
     */
    private fun forBrowsers(header: ByteArray): ByteArray {
        val h = ByteBuffer.wrap(header.copyOf())
        fun each(from: Int, to: Int, visit: (String, Int, Int) -> Unit) {
            var i = from
            while (i + 8 <= to) {
                val size = h.getInt(i)
                if (size < 8 || i + size > to) return
                visit(String(header, i + 4, 4, Charsets.ISO_8859_1), i, size)
                i += size
            }
        }
        fun unsigned(at: Int) = h.getInt(at).toLong() and 0xFFFFFFFFL
        var index = -1
        each(0, header.size) { type, at, _ -> if (type == "sidx" && h.get(at + 8).toInt() == 0) index = at }
        if (index < 0) return header
        val count = h.getShort(index + 30).toInt() and 0xFFFF
        val unit = h.getInt(index + 16)
        val seconds = (0 until count).sumOf { unsigned(index + 36 + 12 * it) }.toDouble() / unit
        if (seconds <= 0) return header

        fun put(at: Int, long: Boolean, value: Long) { if (long) h.putLong(at, value) else h.putInt(at, value.toInt()) }
        /** mvhd et mdhd ont la même forme : inscrit la durée et renvoie l'unité de temps de la boîte. */
        fun stamp(at: Int): Int {
            val long = h.get(at + 8).toInt() == 1
            val scale = h.getInt(at + if (long) 28 else 20)
            put(at + if (long) 32 else 24, long, (seconds * scale).roundToLong())
            return scale
        }
        var media = 0
        each(0, header.size) { type, moov, size ->
            if (type != "moov") return@each
            var movie = 1000
            each(moov + 8, moov + size) { t, at, _ -> if (t == "mvhd") movie = stamp(at) }
            val total = (seconds * movie).roundToLong()
            each(moov + 8, moov + size) { t, at, s ->
                if (t == "mvex") each(at + 8, at + s) { t2, at2, _ -> if (t2 == "mehd") put(at2 + 12, h.get(at2 + 8).toInt() == 1, total) }
                if (t == "trak") each(at + 8, at + s) { t2, at2, s2 ->
                    // La durée de la piste se compte dans l'unité du film.
                    if (t2 == "tkhd") (h.get(at2 + 8).toInt() == 1).let { long -> put(at2 + if (long) 36 else 28, long, total) }
                    if (t2 == "mdia") each(at2 + 8, at2 + s2) { t3, at3, _ -> if (t3 == "mdhd") media = stamp(at3) }
                }
            }
        }
        if (media > 0 && media != unit) {
            h.putInt(index + 16, media)
            var elapsed = 0L
            for (i in 0 until count) {
                // Arrondi sur le cumul, pour ne pas dériver au fil des segments.
                val start = (elapsed.toDouble() * media / unit).roundToLong()
                elapsed += unsigned(index + 36 + 12 * i)
                h.putInt(index + 36 + 12 * i, ((elapsed.toDouble() * media / unit).roundToLong() - start).toInt())
            }
        }
        return h.array()
    }

    /**
     * Chaque segment porte un index « sidx » qui ne décrit que lui. Le lecteur le prendrait pour celui du
     * fichier entier : on le change en boîte « free », ignorée, et seul compte l'index placé dans l'en-tête.
     */
    private fun hideIndex(bytes: ByteArray) {
        var i = 0
        while (i + 8 <= minOf(bytes.size, 64)) {
            val type = String(bytes, i + 4, 4, Charsets.ISO_8859_1)
            if (type == "sidx") { "free".toByteArray().copyInto(bytes, i + 4); return }
            val size = ((bytes[i].toInt() and 255) shl 24) or ((bytes[i + 1].toInt() and 255) shl 16) or
                ((bytes[i + 2].toInt() and 255) shl 8) or (bytes[i + 3].toInt() and 255)
            if (type == "moof" || size < 8) return
            i += size
        }
    }

    private fun sniff(head: ByteArray): String = when {
        head.size > 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> "audio/mp4"
        head.size > 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() -> "audio/webm"
        else -> "audio/mpeg"
    }

    /** Volume perçu en LUFS (norme EBU R 128), pour que tous les titres sonnent au même niveau. */
    private fun measure(id: String, file: File) {
        if (!ffmpeg) return
        runCatching {
            val p = ProcessBuilder("ffmpeg", "-hide_banner", "-nostats", "-i", file.path, "-map", "0:a:0", "-af", "ebur128=framelog=quiet", "-f", "null", "-")
                .redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(2, TimeUnit.MINUTES)) p.destroyForcibly()
            Regex("I:\\s+(-?\\d+(?:\\.\\d+)?) LUFS").findAll(text).lastOrNull()?.groupValues?.get(1)?.toFloatOrNull()
                ?.takeIf { it > -60 }?.let { db.update("UPDATE audio SET loudness = ? WHERE id = ?", it, id) }
        }
    }

    /** Retire les titres les plus anciens si le cache dépasse sa taille, après un changement de celle-ci. */
    fun trim() = evict()

    @Synchronized
    private fun evict() {
        val limit = limit()
        var total = stats().second
        if (total <= limit) return
        val keep = db.protectedIds()
        var removed = 0
        var freed = 0L
        for ((id, size) in db.query("SELECT id, size FROM audio ORDER BY date") { it.getString(1) to it.getLong(2) }) {
            if (total <= limit) break
            if (id in keep || reading.containsKey(id)) continue
            db.update("DELETE FROM audio WHERE id = ?", id)
            file(id).delete()
            total -= size
            removed++
            freed += size
        }
        if (removed > 0) db.event("evict", null, "Cache plein : $removed titre${if (removed > 1) "s" else ""} retiré${if (removed > 1) "s" else ""} (${megabytes(freed)})")
    }

    private companion object { const val CHUNK = 1024L * 1024; const val RETRIES = 4 }
}

fun megabytes(bytes: Long) = "%.1f Mo".format(bytes / 1048576.0)
