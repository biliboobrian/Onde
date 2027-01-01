package app.onde.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

/** Titre ou artiste à ne plus proposer dans les radios ; voir [blockedTrackKey] et [blockedArtistKey]. */
@Entity(tableName = "blocked")
data class Blocked(@PrimaryKey val key: String, val label: String, val createdAt: Long = System.currentTimeMillis())

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val offline: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /** Numéro de la playlist sur le serveur, quand l'app est reliée à un compte et qu'il la connaît. */
    val remoteId: Long? = null,
)

/** Changement fait dans l'app reliée à un compte, en attente d'envoi au serveur. [seq] ne resert jamais. */
@Entity(tableName = "outbox")
data class Op(@PrimaryKey(autoGenerate = true) val seq: Long = 0, val json: String)

fun Track.json(): JSONObject = JSONObject().put("id", id).put("title", title).put("artist", artist).put("duration", duration).put("cover", cover)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    indices = [Index("trackId")],
    foreignKeys = [
        ForeignKey(Playlist::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PlaylistTrack(val playlistId: Long, val trackId: String, val position: Int)

/** Titre d'une playlist importée, à retrouver sur YouTube. [missing] : cherché sans succès. */
@Entity(
    tableName = "wanted", indices = [Index("playlistId")],
    foreignKeys = [ForeignKey(Playlist::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
)
data class Wanted(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long, val title: String, val artist: String, val duration: Int, val missing: Boolean = false,
)

data class PlaylistSummary(
    val id: Long, val name: String, val offline: Boolean, val count: Int, val cover: String?,
)

@Dao
abstract class LibraryDao {
    // --- Journal pour le compte ---
    /** Vrai quand l'app est reliée à un compte : chaque changement de la bibliothèque est alors noté pour le serveur. */
    @Volatile var recording = false

    @Insert
    protected abstract suspend fun insertOp(op: Op)

    @Query("SELECT * FROM outbox ORDER BY seq LIMIT :limit")
    abstract suspend fun ops(limit: Int): List<Op>

    @Query("SELECT COUNT(*) FROM outbox")
    abstract fun opCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox")
    protected abstract suspend fun pendingOps(): Int

    @Query("DELETE FROM outbox WHERE seq <= :seq")
    abstract suspend fun deleteOps(seq: Long)

    /** Note un changement pour le serveur, si l'app est reliée à un compte. */
    suspend fun record(type: String, fill: suspend JSONObject.() -> Unit = {}) {
        if (recording) insertOp(Op(json = JSONObject().put("t", type).also { it.fill() }.toString()))
    }

    @Query("SELECT remoteId FROM playlists WHERE id = :id")
    protected abstract suspend fun remoteIdOf(id: Long): Long?

    /** Désigne la playlist par son numéro du serveur s'il est connu, sinon par celui de l'app, que le serveur a noté à sa création. */
    private suspend fun JSONObject.playlist(id: Long) { remoteIdOf(id)?.let { put("pl", it) } ?: put("local", id) }

    // --- Titres ---
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun remember(tracks: List<Track>)

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    protected abstract suspend fun byIds(ids: List<String>): List<Track>

    /** Renvoie les titres dans l'ordre demandé. SQLite limite le nombre de paramètres, d'où le découpage. */
    suspend fun tracks(ids: List<String>): List<Track> {
        val found = ids.distinct().chunked(500).flatMap { byIds(it) }.associateBy { it.id }
        return ids.mapNotNull(found::get)
    }

    @Query("SELECT * FROM tracks WHERE id = :id")
    abstract fun track(id: String): Flow<Track?>

    @Query("SELECT * FROM tracks WHERE likedAt > 0 ORDER BY likedAt DESC")
    abstract fun liked(): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE playedAt > 0 ORDER BY playedAt DESC LIMIT :limit")
    abstract fun history(limit: Int): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE plays > 1 ORDER BY plays DESC, playedAt DESC LIMIT :limit")
    abstract fun mostPlayed(limit: Int): Flow<List<Track>>

    @Query("UPDATE tracks SET likedAt = :at WHERE id = :id")
    protected abstract suspend fun setLikedAt(id: String, at: Long)

    @Query("UPDATE tracks SET offline = :offline WHERE id = :id")
    protected abstract suspend fun updateOffline(id: String, offline: Boolean)

    @Query("UPDATE tracks SET playedAt = :at, plays = plays + 1 WHERE id = :id")
    protected abstract suspend fun played(id: String, at: Long)

    @Transaction
    open suspend fun markPlayed(id: String, at: Long = System.currentTimeMillis()) {
        played(id, at)
        byIds(listOf(id)).firstOrNull()?.let { record("played") { put("track", it.json()).put("at", at) } }
    }

    @Query("UPDATE tracks SET playedAt = 0, plays = 0")
    protected abstract suspend fun forgetHistory()

    @Transaction
    open suspend fun clearHistory() { forgetHistory(); record("history.clear") }

    @Transaction
    open suspend fun setLiked(track: Track, liked: Boolean) {
        remember(listOf(track))
        val at = System.currentTimeMillis()
        setLikedAt(track.id, if (liked) at else 0)
        record("like") { put("track", track.json()).put("liked", liked).put("at", at) }
    }

    @Transaction
    open suspend fun setOffline(track: Track, offline: Boolean) {
        remember(listOf(track))
        // Propre à cet appareil : le compte n'en sait rien.
        updateOffline(track.id, offline)
    }

    /** Titres à garder en permanence : épinglés, dans une playlist hors-ligne, ou favoris si l'option est active. */
    @Query(
        """SELECT id FROM tracks WHERE offline = 1 OR (:withLiked AND likedAt > 0) OR id IN (
             SELECT pt.trackId FROM playlist_tracks pt JOIN playlists p ON p.id = pt.playlistId WHERE p.offline = 1)"""
    )
    abstract fun pinnedIds(withLiked: Boolean): Flow<List<String>>

    @Query("SELECT loudness FROM tracks WHERE id = :id")
    abstract suspend fun loudness(id: String): Float?

    @Query("UPDATE tracks SET loudness = :lufs WHERE id = :id")
    abstract suspend fun setLoudness(id: String, lufs: Float)

    // --- Titres et artistes écartés ---
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertBlocked(blocked: Blocked)

    @Query("DELETE FROM blocked WHERE `key` = :key")
    protected abstract suspend fun deleteBlocked(key: String)

    @Transaction
    open suspend fun block(blocked: Blocked) { insertBlocked(blocked); record("block") { put("key", blocked.key).put("label", blocked.label) } }

    @Transaction
    open suspend fun unblock(key: String) { deleteBlocked(key); record("unblock") { put("key", key) } }

    @Query("SELECT * FROM blocked ORDER BY createdAt DESC")
    abstract fun blocked(): Flow<List<Blocked>>

    @Query("SELECT `key` FROM blocked")
    abstract suspend fun blockedKeys(): List<String>

    // --- Playlists ---
    @Query(
        """SELECT p.id, p.name, p.offline,
             (SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = p.id) AS count,
             (SELECT t.cover FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId
                WHERE pt.playlistId = p.id ORDER BY pt.position LIMIT 1) AS cover
           FROM playlists p ORDER BY p.createdAt DESC"""
    )
    abstract fun playlists(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    abstract fun playlist(id: Long): Flow<Playlist?>

    @Query(
        """SELECT t.* FROM tracks t JOIN playlist_tracks pt ON pt.trackId = t.id
           WHERE pt.playlistId = :id ORDER BY pt.position"""
    )
    abstract fun playlistTracks(id: Long): Flow<List<Track>>

    @Insert
    protected abstract suspend fun insert(playlist: Playlist): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    protected abstract suspend fun updateName(id: Long, name: String)

    @Query("UPDATE playlists SET offline = :offline WHERE id = :id")
    protected abstract suspend fun updatePlaylistOffline(id: Long, offline: Boolean)

    @Query("DELETE FROM playlists WHERE id = :id")
    protected abstract suspend fun removePlaylist(id: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id AND trackId = :trackId")
    protected abstract suspend fun unlink(id: Long, trackId: String)

    @Transaction
    open suspend fun rename(id: Long, name: String) { updateName(id, name); record("pl.rename") { playlist(id); put("name", name) } }

    @Transaction
    /** Propre à cet appareil, comme [setOffline]. */
    open suspend fun setPlaylistOffline(id: Long, offline: Boolean) = updatePlaylistOffline(id, offline)

    @Transaction
    open suspend fun deletePlaylist(id: Long) {
        // Noté avant la suppression, tant que le numéro du serveur se lit encore.
        record("pl.delete") { playlist(id) }
        removePlaylist(id)
    }

    @Transaction
    open suspend fun removeFromPlaylist(id: Long, trackId: String) { unlink(id, trackId); record("pl.remove") { playlist(id); put("id", trackId) } }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertLinks(links: List<PlaylistTrack>): List<Long>

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_tracks WHERE playlistId = :id")
    protected abstract suspend fun nextPosition(id: Long): Int

    @Query("UPDATE playlist_tracks SET position = :position WHERE playlistId = :id AND trackId = :trackId")
    protected abstract suspend fun setPosition(id: Long, trackId: String, position: Int)

    /** Ajoute les titres et renvoie combien ne s'y trouvaient pas déjà. */
    @Transaction
    open suspend fun addToPlaylist(id: Long, tracks: List<Track>): Int {
        remember(tracks)
        val start = nextPosition(id)
        if (tracks.isNotEmpty()) record("pl.add") { playlist(id); put("tracks", JSONArray(tracks.map { it.json() })) }
        return insertLinks(tracks.mapIndexed { i, t -> PlaylistTrack(id, t.id, start + i) }).count { it != -1L }
    }

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id")
    protected abstract suspend fun emptyPlaylist(id: Long)

    @Query("UPDATE playlists SET createdAt = :at, offline = 1 WHERE id = :id")
    protected abstract suspend fun refresh(id: Long, at: Long): Int

    /** Remplace d'un coup le contenu du mix [id], recréé s'il a été supprimé. Renvoie son identifiant. */
    @Transaction
    open suspend fun replaceMix(id: Long, name: String, tracks: List<Track>): Long {
        val target = if (refresh(id, System.currentTimeMillis()) > 0) id else insert(Playlist(name = name, offline = true))
        emptyPlaylist(target)
        addToPlaylist(target, tracks)
        return target
    }

    /** Tout ce que l'utilisateur a écouté, aimé ou rangé. */
    @Query(
        """SELECT * FROM tracks WHERE likedAt > 0 OR playedAt > 0 OR offline = 1
             OR id IN (SELECT trackId FROM playlist_tracks) ORDER BY plays DESC, title"""
    )
    abstract fun libraryTracks(): Flow<List<Track>>

    @Transaction
    open suspend fun createPlaylist(name: String, tracks: List<Track> = emptyList()): Long {
        val id = insert(Playlist(name = name))
        record("pl.create") { put("local", id).put("name", name) }
        if (tracks.isNotEmpty()) addToPlaylist(id, tracks)
        return id
    }

    // --- Imports ---
    @Insert
    protected abstract suspend fun insertWanted(wanted: List<Wanted>)

    @Transaction
    open suspend fun createImported(name: String, tracks: List<Track>, songs: List<SongRef>): Long {
        val id = createPlaylist(name, tracks)
        insertWanted(songs.map { Wanted(playlistId = id, title = it.title, artist = it.artist, duration = it.duration) })
        return id
    }

    @Query("SELECT * FROM wanted WHERE missing = 0 ORDER BY id LIMIT 1")
    abstract suspend fun nextWanted(): Wanted?

    @Query("SELECT COUNT(*) FROM wanted WHERE missing = 0")
    abstract suspend fun wantedCount(): Int

    @Query("SELECT * FROM wanted WHERE playlistId = :id ORDER BY id")
    abstract fun wanted(id: Long): Flow<List<Wanted>>

    @Query("DELETE FROM wanted WHERE id = :id")
    protected abstract suspend fun deleteWanted(id: Long): Int

    /** Range le titre trouvé dans sa playlist, sauf si elle a été supprimée entre-temps. */
    @Transaction
    open suspend fun resolveWanted(wanted: Wanted, track: Track) {
        if (deleteWanted(wanted.id) > 0) addToPlaylist(wanted.playlistId, listOf(track))
    }

    @Query("UPDATE wanted SET missing = 1 WHERE id = :id")
    abstract suspend fun setMissing(id: Long)

    @Query("UPDATE wanted SET missing = 0 WHERE playlistId = :id")
    abstract suspend fun retryMissing(id: Long)

    @Query("DELETE FROM wanted WHERE playlistId = :id AND missing = 1")
    abstract suspend fun forgetMissing(id: Long)

    @Transaction
    open suspend fun reorder(id: Long, trackIds: List<String>) {
        trackIds.forEachIndexed { i, trackId -> setPosition(id, trackId, i) }
        record("pl.order") { playlist(id); put("ids", JSONArray(trackIds)) }
    }

    // --- État du compte, recopié du serveur ---
    @Query("SELECT * FROM tracks")
    protected abstract suspend fun allTracks(): List<Track>

    @Query("UPDATE tracks SET likedAt = :likedAt, offline = :offline, playedAt = :playedAt, plays = :plays WHERE id = :id")
    protected abstract suspend fun setState(id: String, likedAt: Long, offline: Boolean, playedAt: Long, plays: Int)

    @Query("SELECT * FROM playlists")
    protected abstract suspend fun allPlaylists(): List<Playlist>

    @Update
    protected abstract suspend fun update(playlist: Playlist)

    @Query("SELECT trackId FROM playlist_tracks WHERE playlistId = :id ORDER BY position")
    protected abstract suspend fun linkedIds(id: Long): List<String>

    @Query("DELETE FROM blocked")
    protected abstract suspend fun clearBlocked()

    @Query("UPDATE playlists SET remoteId = NULL")
    protected abstract suspend fun forgetRemoteIds()

    @Query("DELETE FROM outbox")
    protected abstract suspend fun clearOps()

    /** L'app quitte son compte : la bibliothèque reste sur l'appareil, plus rien ne part vers le serveur. */
    @Transaction
    open suspend fun detach() { recording = false; clearOps(); forgetRemoteIds() }

    /** Supprime une playlist sans le noter pour le serveur. */
    suspend fun discardPlaylist(id: Long) = removePlaylist(id)

    /**
     * Recopie l'état du compte [state] reçu du serveur : titres aimés et écoutés, playlists, titres écartés. Refusé (null)
     * tant que des changements attendent leur envoi, qu'il écraserait. Les playlists créées par cet appareil, [device],
     * se reconnaissent au numéro que le serveur a noté ; juste après la fusion ([byName]), à leur nom.
     * Renvoie le numéro local du mix du jour du compte, -1 s'il n'en a pas.
     */
    @Transaction
    open suspend fun applyState(state: JSONObject, device: String, byName: Boolean): Long? {
        if (pendingOps() > 0) return null
        val local = allTracks().associateBy { it.id }
        val remote = state.getJSONArray("tracks").let { a -> (0 until a.length()).map(a::getJSONObject) }
        remember(remote.filter { it.getString("id") !in local }.map { Track(it.getString("id"), it.getString("title"), it.getString("artist"), it.getInt("duration"), it.getString("cover")) })
        val seen = HashSet<String>()
        for (t in remote) {
            val id = t.getString("id"); seen += id
            val likedAt = t.getLong("likedAt"); val playedAt = t.getLong("playedAt"); val plays = t.getInt("plays")
            val now = local[id]
            // « Hors-ligne » ne vient pas du compte : chaque appareil garde le sien.
            if (now == null || now.likedAt != likedAt || now.playedAt != playedAt || now.plays != plays) setState(id, likedAt, now?.offline == true, playedAt, plays)
        }
        local.values.filter { it.id !in seen && (it.likedAt != 0L || it.playedAt != 0L || it.plays != 0) }.forEach { setState(it.id, 0, it.offline, 0, 0) }

        val mine = allPlaylists().toMutableList()
        val kept = HashSet<Long>()
        var mix = -1L
        val playlists = state.getJSONArray("playlists").let { a -> (0 until a.length()).map(a::getJSONObject) }
        for (p in playlists) {
            val remoteId = p.getLong("id"); val name = p.getString("name"); val origin = p.optString("origin")
            val match = mine.find { it.remoteId == remoteId }
                ?: mine.find { it.remoteId == null && it.id !in kept && origin == "$device:${it.id}" }
                ?: mine.takeIf { byName }?.find { it.remoteId == null && it.id !in kept && it.name == name }
            // Une playlist venue du compte n'est pas gardée hors-ligne d'office, sauf le mix du jour, fait pour être prêt sans réseau.
            val wanted = Playlist(match?.id ?: 0, name, match?.offline ?: (remoteId == state.optLong("mixId", -1)), p.getLong("created"), remoteId)
            val id = if (match == null) insert(wanted) else match.id.also { if (match != wanted) update(wanted) }
            kept += id
            if (remoteId == state.optLong("mixId", -1)) mix = id
            val ids = p.getJSONArray("tracks").let { a -> (0 until a.length()).map(a::getString) }
            if (linkedIds(id) != ids) { emptyPlaylist(id); insertLinks(ids.mapIndexed { i, t -> PlaylistTrack(id, t, i) }) }
        }
        // Une playlist que le serveur connaissait et ne renvoie plus a été supprimée ailleurs.
        mine.filter { it.id !in kept && it.remoteId != null }.forEach { removePlaylist(it.id) }

        clearBlocked()
        state.getJSONArray("blocked").let { a -> (0 until a.length()).map(a::getJSONObject) }
            .forEach { insertBlocked(Blocked(it.getString("key"), it.getString("label"), it.getLong("created"))) }
        return mix
    }
}

@Database(entities = [Track::class, Playlist::class, PlaylistTrack::class, Blocked::class, Wanted::class, Op::class], version = 4, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun library(): LibraryDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tracks` ADD COLUMN `loudness` REAL")
        db.execSQL("CREATE TABLE IF NOT EXISTS `blocked` (`key` TEXT NOT NULL, `label` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`key`))")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `wanted` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, " +
                "`title` TEXT NOT NULL, `artist` TEXT NOT NULL, `duration` INTEGER NOT NULL, `missing` INTEGER NOT NULL, " +
                "FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_wanted_playlistId` ON `wanted` (`playlistId`)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `playlists` ADD COLUMN `remoteId` INTEGER")
        db.execSQL("CREATE TABLE IF NOT EXISTS `outbox` (`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `json` TEXT NOT NULL)")
    }
}
