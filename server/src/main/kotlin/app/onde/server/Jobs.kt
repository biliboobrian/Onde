package app.onde.server

import app.onde.data.RateLimitedException
import app.onde.data.SearchFilter
import app.onde.data.SongRef
import app.onde.data.Track
import app.onde.data.artistKey
import app.onde.data.errorText
import app.onde.data.isSong
import app.onde.data.key
import app.onde.data.matchIn
import app.onde.data.searchText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Travaux de fond du serveur : recherche des titres importés, mix du jour de chaque compte, préparation des trajets. */
class Jobs(private val app: Onde) {
    private val log = LoggerFactory.getLogger("travaux")
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** Titres trouvés et introuvables de l'import en cours, par compte. */
    private val counts = ConcurrentHashMap<Long, IntArray>()
    val preparing: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    fun start() {
        app.scope.launch { while (true) { runCatching { imports() }.onFailure { log.warn("Import interrompu : {}", it.toString()) }; wake.receive() } }
        app.scope.launch {
            delay(TimeUnit.MINUTES.toMillis(2))
            while (true) { runCatching { mixes() }.onFailure { log.warn("Mix du jour interrompu : {}", it.toString()) }; delay(TimeUnit.MINUTES.toMillis(30)) }
        }
    }

    fun importsChanged() { wake.trySend(Unit) }

    /**
     * Cherche, un par un, les titres des playlists importées. La liste est en base : le travail reprend
     * où il en était après un redémarrage.
     */
    private suspend fun imports() {
        var errors = 0
        while (true) {
            val wanted = app.db.nextWanted() ?: break
            val song = SongRef(wanted.title, wanted.artist, wanted.duration)
            val match: Track? = try {
                song.matchIn(app.catalog(wanted.user).search(song.searchText(), SearchFilter.Songs).tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is RateLimitedException) {
                    app.notify(wanted.user, "YouTube limite la connexion du serveur : l'import reprendra tout seul")
                    delay(TimeUnit.MINUTES.toMillis(15))
                } else if (++errors >= 3) { errors = 0; delay(TimeUnit.MINUTES.toMillis(5)) } else delay(3_000)
                continue
            }
            errors = 0
            val count = counts.getOrPut(wanted.user) { IntArray(2) }
            if (match != null) { app.db.resolveWanted(wanted, match); count[0]++ } else { app.db.setMissing(wanted.id); count[1]++ }
            if (app.db.wantedCount(wanted.user) == 0) counts.remove(wanted.user)?.let { (found, missing) ->
                app.notify(
                    wanted.user, "Import terminé : $found titre${if (found > 1) "s" else ""} trouvé${if (found > 1) "s" else ""}" +
                        if (missing > 0) ", $missing introuvable${if (missing > 1) "s" else ""}" else "",
                )
            }
            delay(1_500) // ménage YouTube, qui bloque les rafales de requêtes
        }
    }

    /**
     * « Mix du jour » : deux heures de musique d'après les écoutes récentes de chaque compte, préparées la nuit
     * et mises dans le cache du serveur. Le mix de la veille n'est remplacé qu'une fois le nouveau téléchargé.
     */
    private suspend fun mixes() {
        val now = System.currentTimeMillis()
        val night = LocalDateTime.now().hour in 3..5
        for ((id, at) in app.db.query("SELECT id, mix_at FROM users") { it.getLong(1) to it.getLong(2) }) {
            val age = now - at
            // La nuit si le mix a plus de dix heures ; à toute heure s'il a manqué une nuit.
            if (age < TimeUnit.HOURS.toMillis(10) || (!night && age < TimeUnit.HOURS.toMillis(30))) continue
            if (!app.settings(id).optBoolean("dailyMix", true)) continue
            runCatching { mix(id) }.onFailure { if (it is CancellationException) throw it; log.warn("Mix du jour du compte {} : {}", id, it.toString()) }
        }
    }

    private suspend fun mix(user: Long) {
        val history = app.db.history(user, 150)
        val pool = (app.db.mostPlayed(user, 30) + app.db.liked(user) + history).filter { it.isSong() }.distinctBy { artistKey(it.artist) }
        if (pool.isEmpty()) return // rien d'écouté pour l'instant
        val mixId = app.db.query("SELECT mix_id FROM users WHERE id = ?", user) { it.getLong(1) }.first()
        val radios = app.radios(user)
        // Quelques titres connus servent de départ ; le reste évite ce qui vient d'être écouté et le mix de la veille.
        val avoid = (history + app.db.playlistTracks(user, mixId)).mapTo(HashSet()) { it.key }
        val found = radios.extendTo(radios.blend(pool.shuffled().take(5), avoid), 2 * 3600, avoid)
        // Mélangés, pour que les titres connus ne soient pas tous au début.
        val tracks = radios.audioVersions(found, keep = found.filter { app.audio.isComplete(it.id) }.mapTo(HashSet()) { it.id }).shuffled()
        for (t in tracks) {
            try { app.audio.fetch(t.id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (generateSequence<Throwable>(e) { it.cause }.any { it is RateLimitedException }) break
            }
        }
        // Ne garde que les titres téléchargés, et refuse un mix trop court.
        val ready = tracks.filter { app.audio.isComplete(it.id) }
        if (ready.sumOf { it.duration } < 45 * 60) return
        val id = app.db.replaceMix(user, mixId, "Mix du jour", ready)
        app.db.update("UPDATE users SET mix_id = ?, mix_at = ? WHERE id = ?", id, System.currentTimeMillis(), user)
        log.info("Mix du jour du compte {} : {} titres", user, ready.size)
        app.db.event("mix", app.db.userName(user), "Mix du jour préparé : ${ready.size} titres")
    }

    /** « Préparer un trajet » : compose une playlist de la durée voulue, gardée hors-ligne. */
    fun trip(user: Long, name: String, hours: Int, style: List<String>?) {
        if (!preparing.add(user)) return
        app.scope.launch {
            try {
                val radios = app.radios(user)
                // Un style choisi, sinon ce que le compte écoute.
                val start = if (style != null) radios.forStyle(style) else {
                    val mine = (app.db.mostPlayed(user, 18) + app.db.liked(user) + app.db.history(user, 30)).filter { it.duration < 15 * 60 }.distinctBy { it.artist }
                    radios.blend(mine.shuffled().take(4))
                }
                val found = radios.extendTo(start, hours * 3600)
                val tracks = radios.audioVersions(found, keep = found.filter { app.audio.isComplete(it.id) }.mapTo(HashSet()) { it.id })
                if (tracks.isEmpty()) app.notify(user, "Aucun titre trouvé pour ce trajet")
                else {
                    val date = SimpleDateFormat("d MMM HH:mm", Locale.FRENCH).format(Date())
                    app.db.createPlaylist(user, "Trajet · $name ($date)", tracks, offline = true)
                    val minutes = tracks.sumOf { it.duration } / 60
                    app.db.event("trip", app.db.userName(user), "Trajet « $name » préparé : ${tracks.size} titres")
                    app.notify(user, "Trajet prêt : ${minutes / 60} h ${"%02d".format(minutes % 60)}, téléchargement en cours")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.notify(user, errorText(e))
            } finally {
                preparing.remove(user)
            }
        }
    }
}
