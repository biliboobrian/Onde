package app.onde.server

import app.onde.data.liveTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Titre qu'une radio en direct annonce diffuser. Le navigateur n'a pas accès à cette annonce (métadonnées ICY,
 * glissées dans le flux audio) : le serveur ouvre le flux, lit la première annonce et le referme.
 *
 * L'adresse vient du navigateur : seules les adresses publiques sont suivies, redirections comprises, pour que
 * cette lecture ne serve pas à atteindre le réseau local du serveur.
 */
class NowPlaying(http: OkHttpClient) {
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(8, TimeUnit.SECONDS)
        .dns { host -> Dns.SYSTEM.lookup(host).also { found -> if (found.any(::private)) throw UnknownHostException("Adresse locale refusée : $host") } }
        .build()
    private class Known(val at: Long, val title: String?)
    private val known = ConcurrentHashMap<String, Known>()

    /** Le titre en cours sur le flux [url] de la station [station], ou null si elle n'en annonce pas. */
    suspend fun title(url: String, station: String): String? {
        val now = System.currentTimeMillis()
        known[url]?.takeIf { now - it.at < FRESH }?.let { return liveTitle(it.title, station) }
        val raw = try { runInterruptible(Dispatchers.IO) { read(url) } } catch (e: IOException) { null }
        if (known.size >= MAX_KNOWN) known.clear()
        known[url] = Known(now, raw)
        return liveTitle(raw, station)
    }

    private fun read(address: String): String? {
        var url = address.toHttpUrlOrNull() ?: return null
        repeat(MAX_HOPS) {
            if (!allowed(url)) return null
            client.newCall(Request.Builder().url(url).header("Icy-MetaData", "1").header("User-Agent", "Onde/1.0").build()).execute().use { r ->
                if (r.isRedirect) { url = r.header("Location")?.let(url::resolve) ?: return null; return@repeat }
                val every = r.header("icy-metaint")?.trim()?.toIntOrNull() ?: return null
                if (!r.isSuccessful || every !in 1..MAX_INTERVAL) return null
                val source = r.body.source()
                // L'annonce revient tous les [every] octets de son ; la première est parfois vide.
                repeat(3) {
                    source.skip(every.toLong())
                    val length = (source.readByte().toInt() and 0xFF) * 16
                    if (length > 0) return streamTitle(source.readByteArray(length.toLong()))
                }
                return null
            }
        }
        return null
    }

    private fun allowed(url: HttpUrl): Boolean {
        // Une adresse écrite en chiffres ne passe pas par la résolution de noms : elle se vérifie ici.
        val literal = url.host.all { it.isDigit() || it == '.' } || ':' in url.host
        return !literal || runCatching { !private(InetAddress.getByName(url.host)) }.getOrDefault(false)
    }

    companion object {
        private const val FRESH = 15_000L
        private const val MAX_KNOWN = 500
        private const val MAX_HOPS = 4
        private const val MAX_INTERVAL = 262_144

        fun private(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isMulticastAddress) return true
            val b = a.address
            // Adresses locales uniques en IPv6 (fc00::/7) et plage partagée des opérateurs (100.64.0.0/10).
            if (a is Inet6Address) return (b[0].toInt() and 0xFE) == 0xFC
            return (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
        }

        /** Le titre d'une annonce ICY : `StreamTitle='…';`, parfois suivi d'autres champs, complété par des zéros. */
        fun streamTitle(block: ByteArray): String? {
            val text = try { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(block)).toString() }
            catch (e: CharacterCodingException) { String(block, Charsets.ISO_8859_1) }
            val start = text.indexOf("StreamTitle='")
            if (start < 0) return null
            val rest = text.substring(start + 13).trimEnd('\u0000')
            val end = rest.indexOf("';Stream").takeIf { it >= 0 } ?: rest.lastIndexOf("';")
            return if (end < 0) null else rest.substring(0, end)
        }
    }
}
