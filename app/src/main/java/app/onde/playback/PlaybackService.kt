package app.onde.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionError
import app.onde.MainActivity
import app.onde.OndeApp
import app.onde.data.FormatGoneException
import app.onde.data.RateLimitedException
import app.onde.data.Settings
import app.onde.data.key
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Arrêt programmé de la lecture ; [At.time] est comparé à l'horloge depuis le démarrage du téléphone. */
sealed interface Sleep {
    data class At(val time: Long) : Sleep
    data object EndOfTrack : Sleep
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val app get() = application as OndeApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private val car by lazy { CarLibrary(app) }

    private var extendJob: Job? = null
    private var prefetchJob: Job? = null
    private var historyJob: Job? = null
    private var volumeJob: Job? = null
    private var exhaustedSeed: String? = null
    private var failures = 0
    private var waitingForNetwork = false
    private val equalizer = EqualizerProcessor()

    /** Volume du titre (« Volume homogène ») et fondu du minuteur, combinés. */
    private var level = 1f
        set(v) { field = v; player.volume = v * fade }
    private var fade = 1f
        set(v) { field = v; player.volume = level * v }

    override fun onCreate() {
        super.onCreate()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(equalizer)).build()
        }
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(app.cache.dataSourceFactory))
            // Tampon de 15 min : le titre en cours est chargé en entier dès que possible.
            .setLoadControl(
                DefaultLoadControl.Builder().setBufferDurationsMs(BUFFER_MS, BUFFER_MS, 1_000, 2_000)
                    .setTargetBufferBytes(32 * 1024 * 1024).build()
            )
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(Listener())

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaLibrarySession.Builder(this, player, SessionCallback())
            .setBitmapLoader(CoverLoader(app, scope))
            .setSessionActivity(open)
            .build()

        scope.launch {
            val saved = app.settings.queue
            val items = savedItems(saved)
            if (items.mediaItems.isNotEmpty() && player.mediaItemCount == 0) {
                app.radio.value = saved.radio
                player.setMediaItems(items.mediaItems, items.startIndex, items.startPositionMs)
                player.prepare()
            }
        }
        scope.launch {
            app.network.flow.collect {
                if (!it.online) return@collect
                if (waitingForNetwork) { waitingForNetwork = false; player.prepare() }
                extendQueue()
                prefetch()
            }
        }
        scope.launch { combine(app.settings.equalizer.flow, app.settings.eqGains.flow) { on, gains -> gains.takeIf { on } }.collect { equalizer.gains = it } }
        scope.launch { app.sleep.collectLatest(::followSleep) }
        // Mémorise la position pour reprendre au même endroit.
        scope.launch { while (true) { delay(15_000); if (player.isPlaying) saveQueue() } }
    }

    private inner class Listener : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            historyJob?.cancel()
            if (item == null) return
            adjustVolume()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !app.network.online &&
                item.mediaId !in app.cache.status.value.complete && playFromCache()
            ) return
            historyJob = scope.launch {
                app.library.remember(listOf(item.toTrack()))
                player.awaitPlayed(10_000)
                app.library.markPlayed(item.mediaId)
            }
            saveQueue(); extendQueue(); prefetch()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) { saveQueue(); extendQueue(); prefetch() }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) { failures = 0; waitingForNetwork = false } else saveQueue()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) { extendQueue(); prefetch() }
            else if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) app.sleep.value = null
        }

        override fun onPlayerError(error: PlaybackException) = recover(error)
    }

    private suspend fun followSleep(sleep: Sleep?) {
        fade = 1f
        player.pauseAtEndOfMediaItems = sleep == Sleep.EndOfTrack
        if (sleep !is Sleep.At) return
        fun left() = sleep.time - SystemClock.elapsedRealtime()
        // Par petits pas : l'attente est suspendue quand le téléphone dort, lecture en pause.
        while (left() > FADE_MS) delay(minOf(left() - FADE_MS, 30_000))
        // Largement dépassé : la lecture était en pause et vient d'être reprise, il ne faut pas la couper.
        if (left() > -60_000 && player.isPlaying) {
            while (left() > 0 && player.isPlaying) { fade = (left().toFloat() / FADE_MS).coerceIn(0f, 1f); delay(100) }
            player.pause()
        }
        app.sleep.value = null
    }

    /** Attend que le titre courant ait réellement été joué [ms] millisecondes. */
    private suspend fun Player.awaitPlayed(ms: Long) { var played = 0L; while (played < ms) { delay(1_000); if (isPlaying) played += 1_000 } }

    private fun recover(error: PlaybackException) {
        val item = player.currentMediaItem ?: return
        val causes = generateSequence<Throwable>(error) { it.cause }
        when {
            causes.any { it is FormatGoneException } && failures++ < 3 -> { app.cache.remove(item.mediaId); player.prepare() }
            app.network.online && causes.any { it is RateLimitedException } && playFromCache() -> {}
            !app.network.online -> if (!playFromCache()) {
                waitingForNetwork = true
                app.messages.tryEmit("Pas de réseau : la lecture reprendra toute seule")
            }
            failures++ < 3 && player.hasNextMediaItem() -> {
                app.messages.tryEmit("« ${item.mediaMetadata.title} » est indisponible, titre suivant")
                player.removeMediaItem(player.currentMediaItemIndex)
                player.prepare()
            }
            else -> app.messages.tryEmit("Lecture impossible : ${error.cause?.message ?: error.message}")
        }
    }

    /**
     * Sans réseau : place un titre disponible devant le titre courant et le joue. Le titre sauté reste
     * juste derrière dans la file, il passera dès que la connexion reviendra.
     */
    private fun playFromCache(): Boolean {
        if (!app.settings.offlineFallback.value) return false
        val complete = app.cache.status.value.complete
        val current = player.currentMediaItemIndex
        val next = (current + 1 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId in complete }
        if (next != null) {
            player.moveMediaItem(next, current)
            player.seekTo(current, 0)
            player.prepare()
            return true
        }
        val recent = (maxOf(0, current - 30) until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
        val candidates = (complete - recent).ifEmpty { complete - setOfNotNull(player.currentMediaItem?.mediaId) }
        if (candidates.isEmpty()) return false
        scope.launch {
            val track = app.library.tracks(candidates.shuffled().take(1)).firstOrNull() ?: return@launch
            app.messages.tryEmit(if (app.network.online) "YouTube limite ta connexion : lecture du cache" else "Pas de réseau : lecture des titres en cache")
            val index = player.currentMediaItemIndex
            player.addMediaItem(index, track.toMediaItem())
            player.seekTo(index, 0)
            player.prepare()
        }
        return true
    }

    /** Ajoute des titres similaires quand la file touche à sa fin. */
    private fun extendQueue() {
        if (extendJob?.isActive == true || player.mediaItemCount == 0 || !player.playWhenReady || !app.network.online) return
        if (app.radio.value == null && !app.settings.autoplay.value) return
        if (player.repeatMode != Player.REPEAT_MODE_OFF) return
        if (player.mediaItemCount - player.currentMediaItemIndex > 4) return
        val last = player.getMediaItemAt(player.mediaItemCount - 1)
        val seed = last.mediaId
        if (seed == exhaustedSeed) return
        extendJob = scope.launch {
            try {
                val known = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toTrack().key }.toSet()
                val fresh = app.radios.similar(last.toTrack(), known)
                if (fresh.isEmpty()) { exhaustedSeed = seed; return@launch }
                app.library.remember(fresh)
                // La file a pu être remplacée pendant la requête.
                if (player.mediaItemCount > 0 && player.getMediaItemAt(player.mediaItemCount - 1).uid == last.uid)
                    player.addMediaItems(fresh.map { it.toMediaItem(fromRadio = true) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(10_000) // évite d'insister ; un prochain événement relancera la demande
            }
        }
    }

    /** Télécharge entièrement les prochains titres, dans l'ordre, pour tenir pendant une coupure. */
    private fun prefetch() {
        prefetchJob?.cancel()
        if (!player.playWhenReady) return
        val count = app.settings.prefetchCount.value
        val upcoming = (player.currentMediaItemIndex + 1 until player.mediaItemCount)
            .take(maxOf(count, 1)).map { player.getMediaItemAt(it) }
        prefetchJob = scope.launch {
            delay(4_000) // priorité au titre en cours
            for (item in upcoming) {
                val id = item.mediaId
                if (id in app.cache.status.value.complete) continue
                // La file change alors, ce qui relance ce préchargement avec le nouveau titre.
                if (item.fromRadio && app.network.online && replaceClip(item)) return@launch
                if (count == 0) return@launch
                app.network.flow.first { it.online && (!it.metered || app.settings.prefetchOnMobile.value) }
                try {
                    app.cache.fetch(id)
                    if (app.settings.evenVolume.value) loudnessOf(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(2_000)
                }
            }
        }
    }

    /** Remplace un clip à venir par sa version audio officielle. Renvoie vrai si la file a changé. */
    private suspend fun replaceClip(item: MediaItem): Boolean {
        val better = app.radios.audioVersion(item.toTrack())
        if (better.id == item.mediaId) return false
        val blocked = app.radios.isBlocked(better)
        // La file a pu bouger pendant la recherche.
        val current = player.currentMediaItemIndex
        val index = (current + 1 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).uid == item.uid } ?: return false
        // Trop tard pour toucher au titre suivant : l'enchaînement pourrait être coupé.
        if (index == current + 1 && player.duration != C.TIME_UNSET && player.duration - player.currentPosition < 20_000) return false
        val duplicate = (0 until player.mediaItemCount).any { it != index && player.getMediaItemAt(it).toTrack().key == better.key }
        if (blocked || duplicate) player.removeMediaItem(index)
        else player.replaceMediaItem(index, better.toMediaItem(fromRadio = true, uid = item.uid))
        return true
    }

    /** Volume déjà mesuré, ou mesuré maintenant si le titre est en cache. */
    private suspend fun loudnessOf(id: String): Float? = app.scope.async {
        // Dans la portée de l'app : passer au titre suivant ne fait pas perdre la mesure en cours.
        app.library.loudness(id) ?: app.loudness.measure(id)?.also { app.library.setLoudness(id, it) }
    }.await()

    private fun adjustVolume() {
        volumeJob?.cancel()
        val id = player.currentMediaItem?.mediaId ?: return
        volumeJob = scope.launch {
            app.settings.evenVolume.flow.collectLatest { on ->
                if (!on) { level = 1f; return@collectLatest }
                val known = app.library.loudness(id)
                level = volumeFor(known)
                if (known != null) return@collectLatest
                // Titre pas encore mesuré : on attend qu'il soit en cache, puis on ajuste en douceur.
                app.cache.status.first { id in it.complete }
                val target = volumeFor(loudnessOf(id))
                val start = level
                for (step in 1..20) { level = start + (target - start) * step / 20; delay(100) }
            }
        }
    }

    private fun saveQueue() {
        if (player.mediaItemCount == 0) return
        // On ne garde que 50 titres déjà passés.
        val from = maxOf(0, player.currentMediaItemIndex - 50)
        val items = (from until player.mediaItemCount).map { player.getMediaItemAt(it) }
        val saved = Settings.SavedQueue(
            items.map { it.mediaId }, player.currentMediaItemIndex - from, player.currentPosition, app.radio.value
        )
        app.settings.queue = saved
        app.scope.launch { app.library.remember(items.map { it.toTrack() }) }
    }

    private suspend fun savedItems(saved: Settings.SavedQueue): MediaSession.MediaItemsWithStartPosition {
        val tracks = app.library.tracks(saved.ids)
        val index = tracks.indexOfFirst { it.id == saved.ids.getOrNull(saved.index) }
        return MediaSession.MediaItemsWithStartPosition(
            tracks.map { it.toMediaItem(fromRadio = saved.radio != null) }, maxOf(0, index), if (index >= 0) saved.position else 0
        )
    }

    private inner class SessionCallback : MediaLibrarySession.Callback {
        // L'URI n'est pas transmise par le contrôleur : on la reconstruit depuis l'identifiant.
        override fun onAddMediaItems(
            session: MediaSession, controller: MediaSession.ControllerInfo, items: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            if (items.none { '|' in it.mediaId })
                return Futures.immediateFuture(items.map { it.buildUpon().setUri(trackUri(it.mediaId)).build() })
            // Titres ajoutés à la file depuis l'écran de la voiture.
            return future { app.library.tracks(items.map { it.mediaId.substringAfter('|') }).map { it.toMediaItem() } }
        }

        /** Titre choisi sur l'écran de la voiture, ou demandé à la voix. */
        override fun onSetMediaItems(
            session: MediaSession, controller: MediaSession.ControllerInfo, items: List<MediaItem>, startIndex: Int, startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val item = items.singleOrNull()
            val query = item?.requestMetadata?.searchQuery
            if (item == null || (query == null && '|' !in item.mediaId))
                return super.onSetMediaItems(session, controller, items, startIndex, startPositionMs)
            return future {
                // « Mets de la musique », sans rien préciser : on reprend la file.
                if (query != null && query.isBlank()) return@future savedItems(app.settings.queue)
                val found = (if (query != null) car.voice(query) else car.select(item.mediaId))
                    ?: throw NoSuchElementException("Aucun titre trouvé")
                app.radio.value = found.radio
                MediaSession.MediaItemsWithStartPosition(
                    found.tracks.map { it.toMediaItem(fromRadio = found.radio != null) }, found.index, C.TIME_UNSET
                )
            }
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(car.root, params))

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = library {
            car.item(mediaId)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = library {
            car.children(parentId)?.let { LibraryResult.ofItemList(it.page(page, pageSize), params) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            scope.launch {
                val count = try { car.search(query).size } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
                session.notifySearchResultChanged(browser, query, count, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            library { LibraryResult.ofItemList(car.search(query).page(page, pageSize), params) }

        /** Bouton lecture de la voiture ou du casque alors que l'app est fermée. */
        override fun onPlaybackResumption(
            session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val items = savedItems(app.settings.queue)
                if (items.mediaItems.isEmpty()) future.setException(IllegalStateException("Aucune file enregistrée"))
                else future.set(items)
            }
            return future
        }
    }

    private fun <T : Any> future(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        scope.launch {
            try { future.set(block()) }
            catch (e: CancellationException) { future.cancel(false); throw e }
            catch (e: Exception) { future.setException(e) }
        }
        return future
    }

    /** Comme [future], mais une panne (réseau, le plus souvent) devient une réponse d'erreur pour la voiture. */
    private fun <T : Any> library(block: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> = future {
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { LibraryResult.ofError(SessionError.ERROR_IO) }
    }

    private fun List<MediaItem>.page(page: Int, size: Int) =
        drop((page.toLong() * size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(size)

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        saveQueue()
        app.sleep.value = null
        scope.cancel()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    private companion object { const val BUFFER_MS = 15 * 60 * 1000; const val FADE_MS = 15_000L }
}
