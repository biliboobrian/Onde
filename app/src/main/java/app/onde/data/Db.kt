package app.onde.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tracks")
data class Track(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    /** Durée en secondes, 0 si inconnue. */
    val duration: Int,
    val cover: String,
    val likedAt: Long = 0,
    val offline: Boolean = false,
    val playedAt: Long = 0,
    val plays: Int = 0,
    /** Volume perçu en LUFS, mesuré une fois le titre en cache. */
    val loudness: Float? = null,
)

/** Titre ou artiste à ne plus proposer dans les radios ; voir [blockedTrackKey] et [blockedArtistKey]. */
@Entity(tableName = "blocked")
data class Blocked(@PrimaryKey val key: String, val label: String, val createdAt: Long = System.currentTimeMillis())

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val offline: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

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
    abstract suspend fun markPlayed(id: String, at: Long = System.currentTimeMillis())

    @Query("UPDATE tracks SET playedAt = 0, plays = 0")
    abstract suspend fun clearHistory()

    @Transaction
    open suspend fun setLiked(track: Track, liked: Boolean) {
        remember(listOf(track))
        setLikedAt(track.id, if (liked) System.currentTimeMillis() else 0)
    }

    @Transaction
    open suspend fun setOffline(track: Track, offline: Boolean) {
        remember(listOf(track))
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
    abstract suspend fun block(blocked: Blocked)

    @Query("DELETE FROM blocked WHERE `key` = :key")
    abstract suspend fun unblock(key: String)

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
    abstract suspend fun insert(playlist: Playlist): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    abstract suspend fun rename(id: Long, name: String)

    @Query("UPDATE playlists SET offline = :offline WHERE id = :id")
    abstract suspend fun setPlaylistOffline(id: Long, offline: Boolean)

    @Query("DELETE FROM playlists WHERE id = :id")
    abstract suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id AND trackId = :trackId")
    abstract suspend fun removeFromPlaylist(id: Long, trackId: String)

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
    open suspend fun reorder(id: Long, trackIds: List<String>) =
        trackIds.forEachIndexed { i, trackId -> setPosition(id, trackId, i) }
}

@Database(entities = [Track::class, Playlist::class, PlaylistTrack::class, Blocked::class, Wanted::class], version = 3, exportSchema = false)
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
