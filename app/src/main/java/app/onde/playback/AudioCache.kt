package app.onde.playback

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import app.onde.OndeApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.util.TreeSet

fun trackUri(id: String) = "onde://track/$id".toUri()

/**
 * Cache audio unique. Tout ce qui est écouté ou préchargé y reste jusqu'à la limite choisie ;
 * les titres épinglés (« hors-ligne ») ne comptent pas dans cette limite et ne sont jamais évincés.
 */
@OptIn(UnstableApi::class)
class AudioCache(private val app: OndeApp) {
    data class Status(val complete: Set<String> = emptySet(), val bytes: Long = 0, val pinnedBytes: Long = 0)

    private val changes = MutableSharedFlow<Unit>(1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val state = MutableStateFlow(Status())
    val status: StateFlow<Status> = state

    private val pinnedState = MutableStateFlow<Set<String>?>(null)
    /** null tant que la bibliothèque n'est pas lue : dans ce cas rien n'est évincé. */
    val pinned: StateFlow<Set<String>?> = pinnedState

    private val cache = SimpleCache(app.filesDir.resolve("audio"), Evictor(), StandaloneDatabaseProvider(app))

    private val factory = CacheDataSource.Factory()
        .setCache(cache)
        .setCacheKeyFactory { it.uri.lastPathSegment!! }
        .setUpstreamDataSourceFactory { TrackDataSource(app) }
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    val dataSourceFactory: DataSource.Factory get() = factory

    init {
        changes.tryEmit(Unit)
        app.scope.launch(Dispatchers.IO) {
            changes.collect {
                val pins = pinnedState.value.orEmpty()
                val sizes = cache.keys.associateWith { cache.getCachedBytes(it, 0, Long.MAX_VALUE) }
                state.value = Status(
                    complete = sizes.keys.filterTo(HashSet(), ::isComplete),
                    bytes = sizes.values.sum(),
                    pinnedBytes = sizes.filterKeys { it in pins }.values.sum(),
                )
                delay(500)
            }
        }
    }

    fun setPinned(ids: Set<String>) { pinnedState.value = ids; changes.tryEmit(Unit) }

    fun isComplete(id: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(id))
        return length > 0 && cache.isCached(id, 0, length)
    }

    fun lengthOf(id: String): Long? = ContentMetadata.getContentLength(cache.getContentMetadata(id)).takeIf { it > 0 }

    /** Lecture du cache seul, sans jamais toucher au réseau. */
    fun offlineSource(): DataSource = CacheDataSource.Factory().setCache(cache)
        .setCacheKeyFactory { it.uri.lastPathSegment!! }.setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null).createDataSource()

    /** Format des octets déjà en cache : mélanger deux formats rendrait le fichier illisible. */
    fun itagOf(id: String): Int? {
        if (cache.getCachedSpans(id).isEmpty()) return null
        return cache.getContentMetadata(id).get(ITAG, -1L).toInt().takeIf { it > 0 }
    }

    fun setItag(id: String, itag: Int) {
        if (cache.getContentMetadata(id).get(ITAG, -1L).toInt() != itag)
            cache.applyContentMetadataMutations(id, ContentMetadataMutations().set(ITAG, itag.toLong()))
    }

    /** Télécharge tout ce qui manque d'un titre. Annulable. */
    suspend fun fetch(id: String) = runInterruptible(Dispatchers.IO) {
        CacheWriter(factory.createDataSource(), DataSpec(trackUri(id)), null, null).cache()
    }

    fun remove(id: String) = cache.removeResource(id)

    /** Vide le cache automatique en gardant les titres épinglés et [keep], le titre en cours. */
    suspend fun clear(keep: String?) = runInterruptible(Dispatchers.IO) {
        val pins = pinnedState.value ?: return@runInterruptible
        cache.keys.toList().filter { it !in pins && it != keep }.forEach(cache::removeResource)
    }

    private inner class Evictor : CacheEvictor {
        private val spans = TreeSet<CacheSpan>(compareBy({ it.lastTouchTimestamp }, { it.key }, { it.position }))

        override fun requiresCacheSpanTouches() = true
        override fun onCacheInitialized() {}
        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) =
            evict(cache, if (length == C.LENGTH_UNSET.toLong()) 0 else length)
        override fun onSpanAdded(cache: Cache, span: CacheSpan) { spans.add(span); evict(cache, 0); changes.tryEmit(Unit) }
        override fun onSpanRemoved(cache: Cache, span: CacheSpan) { spans.remove(span); changes.tryEmit(Unit) }
        override fun onSpanTouched(cache: Cache, old: CacheSpan, new: CacheSpan) { spans.remove(old); spans.add(new) }

        private fun evict(cache: Cache, needed: Long) {
            val pins = pinnedState.value ?: return
            val evictable = spans.filter { it.key !in pins }
            var excess = evictable.sumOf { it.length } + needed - app.settings.cacheLimitMb.value * 1024L * 1024
            for (span in evictable) {
                if (excess <= 0) break
                excess -= span.length
                cache.removeSpan(span)
            }
        }
    }

    private companion object { const val ITAG = "itag" }
}
