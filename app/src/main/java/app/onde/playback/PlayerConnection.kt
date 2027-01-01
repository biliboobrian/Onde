package app.onde.playback

import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.onde.OndeApp
import app.onde.data.Blocked
import app.onde.data.Station
import app.onde.data.Track
import app.onde.data.blockedArtistKey
import app.onde.data.blockedTrackKey
import app.onde.data.errorText
import app.onde.data.isBlocked
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class QueueEntry(val uid: Long, val track: Track)

data class PlayerState(
    val track: Track? = null,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = 0,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val shuffled: Boolean = false,
    /** La station en direct en cours, quand [track] en est une. */
    val station: Station? = null,
)

/** Commandes de lecture côté interface. À utiliser depuis le thread principal. */
class PlayerConnection(private val app: OndeApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pending: (MediaController.() -> Unit)? = null
    private var radioJob: Job? = null
    /** Ordre d'origine de la file quand la lecture aléatoire est active. */
    private var originalOrder: List<Long>? = null

    private val mutable = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = mutable
    val radioLoading = MutableStateFlow(false)

    val position get() = controller?.currentPosition ?: 0
    val buffered get() = controller?.bufferedPosition ?: 0
    val duration get() = controller?.duration?.takeIf { it > 0 } ?: ((state.value.track?.duration ?: 0) * 1000L)

    fun connect() {
        if (future != null) return
        val f = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({
            if (future !== f || f.isCancelled) return@addListener
            val c = runCatching { f.get() }.getOrNull() ?: run { future = null; return@addListener }
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = update()
            })
            update()
            pending?.let { c.it() }
            pending = null
        }, ContextCompat.getMainExecutor(app))
    }

    fun disconnect() { future?.let(MediaController::releaseFuture); future = null; controller = null }

    private fun update() {
        val c = controller ?: return
        val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
        val old = mutable.value
        val sameQueue = items.size == old.queue.size && items.indices.all { items[it].uid == old.queue[it].uid && items[it].mediaId == old.queue[it].track.id }
        mutable.value = PlayerState(
            track = c.currentMediaItem?.toTrack(),
            playing = c.playWhenReady && c.playbackState != Player.STATE_ENDED && c.playbackState != Player.STATE_IDLE,
            loading = c.playWhenReady && c.playbackState == Player.STATE_BUFFERING,
            queue = if (sameQueue) old.queue else items.map { QueueEntry(it.uid, it.toTrack()) },
            index = c.currentMediaItemIndex,
            repeat = c.repeatMode,
            shuffled = originalOrder != null,
            station = c.currentMediaItem?.toStation(),
        )
    }

    private fun command(block: MediaController.() -> Unit) { controller?.block() ?: run { pending = block; connect() } }

    fun play(tracks: List<Track>, start: Int = 0, radio: String? = null, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        radioJob?.cancel()
        app.radio.value = radio
        val items = tracks.map { it.toMediaItem(fromRadio = radio != null) }
        originalOrder = if (shuffle) items.map { it.uid } else null
        command {
            setMediaItems(if (shuffle) items.shuffled() else items, if (shuffle) 0 else start, 0)
            prepare()
            play()
        }
    }

    /** Écoute une radio en direct, seule dans la file. */
    fun play(station: Station) {
        radioJob?.cancel()
        app.radio.value = null
        originalOrder = null
        val item = station.toMediaItem()
        command {
            setMediaItem(item)
            prepare()
            play()
        }
    }

    /** Démarre tout de suite sur [track] ; le service complète la file avec des titres similaires. */
    fun startRadio(track: Track) {
        val name = "Radio · ${track.title}"
        val c = controller
        if (c != null && c.currentMediaItem?.mediaId == track.id) {
            radioJob?.cancel()
            originalOrder = null
            app.radio.value = name
            c.removeMediaItems(c.currentMediaItemIndex + 1, c.mediaItemCount)
            c.play()
        } else play(listOf(track), radio = name)
        app.messages.tryEmit("Radio lancée à partir de « ${track.title} »")
    }

    fun startRadio(query: String) = launchRadio(query) { app.radios.forQuery(query) }

    fun startRadio(style: String, seeds: List<String>) = launchRadio(style) { app.radios.forStyle(seeds) }

    private fun launchRadio(name: String, load: suspend () -> List<Track>) {
        radioJob?.cancel()
        radioJob = scope.launch {
            radioLoading.value = true
            try {
                val tracks = load()
                if (tracks.isEmpty()) app.messages.tryEmit("Aucun titre trouvé pour cette radio")
                else {
                    radioJob = null
                    play(tracks, radio = "Radio · $name")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.messages.tryEmit(errorText(e))
            } finally {
                radioLoading.value = false
            }
        }
    }

    fun playNext(tracks: List<Track>) = command {
        if (mediaItemCount == 0) play(tracks) else addMediaItems(currentMediaItemIndex + 1, tracks.map { it.toMediaItem() })
    }

    fun enqueue(tracks: List<Track>) = command {
        if (mediaItemCount == 0) play(tracks) else addMediaItems(tracks.map { it.toMediaItem() })
    }

    fun toggle() = command {
        if (state.value.playing) pause()
        else {
            if (playbackState == Player.STATE_IDLE) prepare()
            if (playbackState == Player.STATE_ENDED) seekToDefaultPosition(0)
            play()
        }
    }

    fun next() = command { seekToNextMediaItem() }
    fun previous() = command { seekToPrevious() }
    fun seek(ms: Long) = command { seekTo(ms) }
    fun jumpTo(index: Int) = command { seekToDefaultPosition(index); prepare(); play() }
    fun move(from: Int, to: Int) = command { moveMediaItem(from, to) }
    fun removeAt(index: Int) = command { removeMediaItem(index) }

    /** Écarte un titre ou son artiste des radios, et le retire de ce qui va être joué. */
    fun block(track: Track, wholeArtist: Boolean) {
        val key = if (wholeArtist) blockedArtistKey(track.artist) else blockedTrackKey(track)
        val label = if (wholeArtist) track.artist else "${track.title} · ${track.artist}"
        app.scope.launch { app.library.block(Blocked(key, label)) }
        controller?.let { c ->
            val blocked = setOf(key)
            for (i in c.mediaItemCount - 1 downTo c.currentMediaItemIndex + 1) if (c.getMediaItemAt(i).toTrack().isBlocked(blocked)) c.removeMediaItem(i)
            if (c.currentMediaItem?.toTrack()?.isBlocked(blocked) == true && c.hasNextMediaItem()) c.seekToNextMediaItem()
        }
        app.messages.tryEmit("« ${if (wholeArtist) track.artist else track.title} » ne sera plus proposé")
    }

    fun cycleRepeat() = command {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** Mélange réellement les titres à venir : la file affichée est toujours l'ordre de lecture (et de préchargement). */
    fun toggleShuffle() = command {
        val from = currentMediaItemIndex + 1
        val upcoming: List<MediaItem> = (from until mediaItemCount).map { getMediaItemAt(it) }
        val order = originalOrder
        if (order == null) {
            originalOrder = (0 until mediaItemCount).map { getMediaItemAt(it).uid }
            if (upcoming.isNotEmpty()) replaceMediaItems(from, mediaItemCount, upcoming.shuffled())
        } else {
            originalOrder = null
            val rank = order.withIndex().associate { it.value to it.index }
            if (upcoming.isNotEmpty())
                replaceMediaItems(from, mediaItemCount, upcoming.sortedBy { rank[it.uid] ?: Int.MAX_VALUE })
        }
        update()
    }
}
