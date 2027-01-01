package app.onde.server

import app.onde.data.SongRef
import app.onde.data.Track
import java.io.File
import java.sql.DriverManager
import java.sql.ResultSet

class User(val id: Long, val name: String, val admin: Boolean)

class PlaylistSummary(val id: Long, val name: String, val offline: Boolean, val count: Int, val cover: String?)

class Wanted(val id: Long, val playlist: Long, val user: Long, val title: String, val artist: String, val duration: Int, val missing: Boolean)

class BlockedEntry(val key: String, val label: String)

class Event(val id: Long, val at: Long, val type: String, val user: String?, val detail: String)

/**
 * Base SQLite du serveur : comptes, bibliothèque de chaque compte, fichiers audio en cache.
 * Une seule connexion, un seul accès à la fois : largement assez pour une famille.
 */
class Db(file: File) {
    private val c = DriverManager.getConnection("jdbc:sqlite:${file.path}")

    init {
        c.createStatement().use { s ->
            s.execute("PRAGMA journal_mode = WAL")
            s.execute("PRAGMA foreign_keys = ON")
            SCHEMA.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(s::execute)
            // Colonnes ajoutées après coup : absentes des bases créées avant elles.
            val columns = s.executeQuery("PRAGMA table_info(invites)").use { r -> generateSequence { if (r.next()) r.getString("name") else null }.toList() }
            if ("admin" !in columns) s.execute("ALTER TABLE invites ADD COLUMN admin INTEGER NOT NULL DEFAULT 0")
            if ("token" !in columns) s.execute("ALTER TABLE invites ADD COLUMN token TEXT")
            val userColumns = s.executeQuery("PRAGMA table_info(users)").use { r -> generateSequence { if (r.next()) r.getString("name") else null }.toList() }
            val playlistColumns = s.executeQuery("PRAGMA table_info(playlists)").use { r -> generateSequence { if (r.next()) r.getString("name") else null }.toList() }
            // Appareil et numéro local de la playlist, quand c'est l'app Android qui l'a créée.
            if ("origin" !in playlistColumns) s.execute("ALTER TABLE playlists ADD COLUMN origin TEXT")
            if ("seen" !in userColumns) s.execute("ALTER TABLE users ADD COLUMN seen INTEGER NOT NULL DEFAULT 0")
        }
    }

    @Synchronized
    fun <T> query(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> = c.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, a -> s.setObject(i + 1, if (a is Boolean) (if (a) 1 else 0) else a) }
        s.executeQuery().use { r -> buildList { while (r.next()) add(map(r)) } }
    }

    @Synchronized
    fun update(sql: String, vararg args: Any?): Int = c.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, a -> s.setObject(i + 1, if (a is Boolean) (if (a) 1 else 0) else a) }
        s.executeUpdate()
    }

    @Synchronized
    fun insert(sql: String, vararg args: Any?): Long {
        update(sql, *args)
        return query("SELECT last_insert_rowid()") { it.getLong(1) }.first()
    }

    @Synchronized
    fun <T> tx(block: () -> T): T {
        if (!c.autoCommit) return block() // déjà dans une transaction
        c.autoCommit = false
        try { return block().also { c.commit() } } catch (e: Throwable) { c.rollback(); throw e } finally { c.autoCommit = true }
    }

    // --- Titres ---

    private fun track(r: ResultSet) = Track(
        r.getString("id"), r.getString("title"), r.getString("artist"), r.getInt("duration"), r.getString("cover"),
        r.getLong("liked_at"), r.getInt("offline") != 0, r.getLong("played_at"), r.getInt("plays"),
    )

    fun remember(tracks: List<Track>) = tx {
        tracks.forEach { update("INSERT OR IGNORE INTO tracks(id, title, artist, duration, cover) VALUES (?, ?, ?, ?, ?)", it.id, it.title, it.artist, it.duration, it.cover) }
    }

    private fun mine(user: Long, track: Track) {
        remember(listOf(track))
        update("INSERT OR IGNORE INTO user_tracks(user, track) VALUES (?, ?)", user, track.id)
    }

    private fun tracks(user: Long, where: String, vararg args: Any?) = query("$TRACKS $where", user, *args, map = ::track)

    fun liked(user: Long) = tracks(user, "WHERE u.liked_at > 0 ORDER BY u.liked_at DESC")
    fun history(user: Long, limit: Int) = tracks(user, "WHERE u.played_at > 0 ORDER BY u.played_at DESC LIMIT ?", limit)
    fun mostPlayed(user: Long, limit: Int) = tracks(user, "WHERE u.plays > 1 ORDER BY u.plays DESC, u.played_at DESC LIMIT ?", limit)

    /** Tout ce que le compte a écouté, aimé ou rangé. */
    fun libraryTracks(user: Long) = tracks(
        user, """WHERE u.liked_at > 0 OR u.played_at > 0 OR u.offline = 1 OR t.id IN (
            SELECT pt.track FROM playlist_tracks pt JOIN playlists p ON p.id = pt.playlist WHERE p.user = ?) ORDER BY u.plays DESC, t.title""", user,
    )

    fun setLiked(user: Long, track: Track, liked: Boolean) = tx {
        mine(user, track)
        update("UPDATE user_tracks SET liked_at = ? WHERE user = ? AND track = ?", if (liked) System.currentTimeMillis() else 0, user, track.id)
    }

    fun setOffline(user: Long, track: Track, offline: Boolean) = tx {
        mine(user, track)
        update("UPDATE user_tracks SET offline = ? WHERE user = ? AND track = ?", offline, user, track.id)
    }

    fun markPlayed(user: Long, track: Track) = tx {
        mine(user, track)
        update("UPDATE user_tracks SET played_at = ?, plays = plays + 1 WHERE user = ? AND track = ?", System.currentTimeMillis(), user, track.id)
    }

    fun clearHistory(user: Long) = update("UPDATE user_tracks SET played_at = 0, plays = 0 WHERE user = ?", user)

    fun likedIds(user: Long) = query("SELECT track FROM user_tracks WHERE user = ? AND liked_at > 0", user) { it.getString(1) }

    /** Titres que ce compte garde hors-ligne : épinglés, dans une playlist hors-ligne, ou favoris si [withLiked]. */
    fun pinnedIds(user: Long, withLiked: Boolean) = query(
        """SELECT track FROM user_tracks WHERE user = ? AND (offline = 1 OR (? AND liked_at > 0))
           UNION SELECT pt.track FROM playlist_tracks pt JOIN playlists p ON p.id = pt.playlist WHERE p.user = ? AND p.offline = 1""",
        user, withLiked, user,
    ) { it.getString(1) }

    /** Titres que le cache du serveur ne doit pas évincer : ceux qu'un compte garde hors-ligne. */
    fun protectedIds() = query(
        """SELECT track FROM user_tracks WHERE offline = 1
           UNION SELECT pt.track FROM playlist_tracks pt JOIN playlists p ON p.id = pt.playlist WHERE p.offline = 1""",
    ) { it.getString(1) }.toHashSet()

    // --- Titres et artistes écartés ---

    fun block(user: Long, key: String, label: String) =
        update("INSERT OR IGNORE INTO blocked(user, key, label, created) VALUES (?, ?, ?, ?)", user, key, label, System.currentTimeMillis())

    fun unblock(user: Long, key: String) = update("DELETE FROM blocked WHERE user = ? AND key = ?", user, key)
    fun blocked(user: Long) = query("SELECT key, label FROM blocked WHERE user = ? ORDER BY created DESC", user) { BlockedEntry(it.getString(1), it.getString(2)) }
    fun blockedKeys(user: Long) = query("SELECT key FROM blocked WHERE user = ?", user) { it.getString(1) }

    // --- Playlists ---

    fun playlists(user: Long) = query(
        """SELECT p.id, p.name, p.offline,
             (SELECT COUNT(*) FROM playlist_tracks WHERE playlist = p.id) AS count,
             (SELECT t.cover FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track WHERE pt.playlist = p.id ORDER BY pt.position LIMIT 1) AS cover
           FROM playlists p WHERE p.user = ? ORDER BY p.created DESC""", user,
    ) { PlaylistSummary(it.getLong(1), it.getString(2), it.getInt(3) != 0, it.getInt(4), it.getString(5)) }

    fun owns(user: Long, playlist: Long) = query("SELECT 1 FROM playlists WHERE id = ? AND user = ?", playlist, user) { 1 }.isNotEmpty()

    fun playlistTracks(user: Long, id: Long) = query(
        "$TRACKS JOIN playlist_tracks pt ON pt.track = t.id WHERE pt.playlist = ? ORDER BY pt.position", user, id, map = ::track,
    )

    fun createPlaylist(user: Long, name: String, tracks: List<Track> = emptyList(), offline: Boolean = false): Long = tx {
        val id = insert("INSERT INTO playlists(user, name, offline, created) VALUES (?, ?, ?, ?)", user, name, offline, System.currentTimeMillis())
        addToPlaylist(id, tracks)
        id
    }

    /** Ajoute les titres et renvoie combien ne s'y trouvaient pas déjà. */
    fun addToPlaylist(id: Long, tracks: List<Track>): Int = tx {
        remember(tracks)
        val start = query("SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_tracks WHERE playlist = ?", id) { it.getInt(1) }.first()
        tracks.withIndex().sumOf { (i, t) -> update("INSERT OR IGNORE INTO playlist_tracks(playlist, track, position) VALUES (?, ?, ?)", id, t.id, start + i) }
    }

    fun rename(id: Long, name: String) = update("UPDATE playlists SET name = ? WHERE id = ?", name, id)
    fun setPlaylistOffline(id: Long, offline: Boolean) = update("UPDATE playlists SET offline = ? WHERE id = ?", offline, id)
    fun deletePlaylist(id: Long) = update("DELETE FROM playlists WHERE id = ?", id)
    fun removeFromPlaylist(id: Long, track: String) = update("DELETE FROM playlist_tracks WHERE playlist = ? AND track = ?", id, track)

    fun reorder(id: Long, tracks: List<String>) = tx {
        tracks.forEachIndexed { i, t -> update("UPDATE playlist_tracks SET position = ? WHERE playlist = ? AND track = ?", i, id, t) }
    }

    /** Remplace d'un coup le contenu du mix [id], recréé s'il a été supprimé. Renvoie son identifiant. */
    fun replaceMix(user: Long, id: Long, name: String, tracks: List<Track>): Long = tx {
        val kept = update("UPDATE playlists SET created = ?, offline = 1 WHERE id = ? AND user = ?", System.currentTimeMillis(), id, user) > 0
        val target = if (kept) id else createPlaylist(user, name, offline = true)
        update("DELETE FROM playlist_tracks WHERE playlist = ?", target)
        addToPlaylist(target, tracks)
        target
    }

    // --- Imports ---

    fun createImported(user: Long, name: String, tracks: List<Track>, songs: List<SongRef>): Long = tx {
        val id = createPlaylist(user, name, tracks)
        songs.forEach { update("INSERT INTO wanted(playlist, title, artist, duration) VALUES (?, ?, ?, ?)", id, it.title, it.artist, it.duration) }
        id
    }

    private fun wanted(where: String, vararg args: Any?) = query(
        "SELECT w.id, w.playlist, p.user, w.title, w.artist, w.duration, w.missing FROM wanted w JOIN playlists p ON p.id = w.playlist $where", *args,
    ) { Wanted(it.getLong(1), it.getLong(2), it.getLong(3), it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) != 0) }

    fun nextWanted() = wanted("WHERE w.missing = 0 ORDER BY w.id LIMIT 1").firstOrNull()
    fun wantedOf(playlist: Long) = wanted("WHERE w.playlist = ? ORDER BY w.id", playlist)
    fun wantedCount(user: Long) = query("SELECT COUNT(*) FROM wanted w JOIN playlists p ON p.id = w.playlist WHERE p.user = ? AND w.missing = 0", user) { it.getInt(1) }.first()

    /** Range le titre trouvé dans sa playlist, sauf si elle a été supprimée entre-temps. */
    fun resolveWanted(wanted: Wanted, track: Track) = tx {
        if (update("DELETE FROM wanted WHERE id = ?", wanted.id) > 0) addToPlaylist(wanted.playlist, listOf(track))
    }

    fun setMissing(id: Long) = update("UPDATE wanted SET missing = 1 WHERE id = ?", id)
    fun retryMissing(playlist: Long) = update("UPDATE wanted SET missing = 0 WHERE playlist = ?", playlist)
    fun forgetMissing(playlist: Long) = update("DELETE FROM wanted WHERE playlist = ? AND missing = 1", playlist)

    // --- Journal du serveur ---

    /** Note un événement dans le journal que lit l'administrateur. [user] est le nom du compte, absent si le serveur agit seul. */
    fun event(type: String, user: String?, detail: String = "") {
        runCatching {
            val id = insert("INSERT INTO events(at, type, user, detail) VALUES (?, ?, ?, ?)", System.currentTimeMillis(), type, user, detail.take(300))
            if (id % 500 == 0L) update("DELETE FROM events WHERE id <= ?", id - MAX_EVENTS)
        }
    }

    /** Événements plus anciens que [before], les plus récents d'abord ; tous les types si [types] est vide. */
    fun events(before: Long, types: List<String>, limit: Int) = query(
        "SELECT id, at, type, user, detail FROM events WHERE id < ?" + (if (types.isEmpty()) "" else " AND type IN (${types.joinToString { "?" }})") + " ORDER BY id DESC LIMIT ?",
        before, *types.toTypedArray(), limit,
    ) { Event(it.getLong(1), it.getLong(2), it.getString(3), it.getString(4), it.getString(5)) }

    // --- Erreurs des clients (site et app Android) ---

    /**
     * Compile une erreur signalée par un client : la même erreur du même compte sur le même client ne fait qu'une
     * ligne, avec son nombre d'occurrences, sa première et sa dernière date, et le dernier contexte connu.
     */
    fun clientError(user: String, client: String, version: String, device: String, kind: String, message: String, detail: String, at: Long, count: Int) {
        runCatching {
            update(
                """INSERT INTO client_errors(first, at, user, client, version, device, kind, message, detail, count) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT(user, client, kind, message) DO UPDATE SET at = max(at, excluded.at), first = min(first, excluded.first),
                   count = count + excluded.count, version = excluded.version, device = excluded.device, detail = excluded.detail""",
                at, at, user, client, version, device, kind, message, detail, count,
            )
            update("DELETE FROM client_errors WHERE id NOT IN (SELECT id FROM client_errors ORDER BY at DESC LIMIT $MAX_CLIENT_ERRORS)")
        }
    }

    class ClientError(val id: Long, val first: Long, val at: Long, val user: String, val client: String, val version: String, val device: String,
        val kind: String, val message: String, val detail: String, val count: Int)

    /** Erreurs compilées, la plus récente d'abord ; toutes les sortes si [kinds] est vide. */
    fun clientErrors(kinds: List<String>) = query(
        "SELECT id, first, at, user, client, version, device, kind, message, detail, count FROM client_errors" +
            (if (kinds.isEmpty()) "" else " WHERE kind IN (${kinds.joinToString { "?" }})") + " ORDER BY at DESC LIMIT 300", *kinds.toTypedArray(),
    ) { ClientError(it.getLong(1), it.getLong(2), it.getLong(3), it.getString(4), it.getString(5), it.getString(6), it.getString(7), it.getString(8), it.getString(9), it.getString(10), it.getInt(11)) }

    fun clearClientErrors() = update("DELETE FROM client_errors")

    fun userName(id: Long) = query("SELECT name FROM users WHERE id = ?", id) { it.getString(1) }.firstOrNull()

    /** « Titre · Artiste » si le titre est connu, son identifiant sinon. */
    fun trackLabel(id: String) = query("SELECT title, artist FROM tracks WHERE id = ?", id) { "${it.getString(1)} · ${it.getString(2)}" }.firstOrNull() ?: id

    private companion object {
        const val MAX_EVENTS = 20_000
        const val MAX_CLIENT_ERRORS = 2_000

        /** Un titre et ce que le compte en a fait ; le premier paramètre est le compte. */
        const val TRACKS = """SELECT t.id, t.title, t.artist, t.duration, t.cover, COALESCE(u.liked_at, 0) AS liked_at,
            COALESCE(u.offline, 0) AS offline, COALESCE(u.played_at, 0) AS played_at, COALESCE(u.plays, 0) AS plays
            FROM tracks t LEFT JOIN user_tracks u ON u.track = t.id AND u.user = ?"""

        const val SCHEMA = """
            CREATE TABLE IF NOT EXISTS users(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE, pass TEXT NOT NULL,
                admin INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, settings TEXT NOT NULL DEFAULT '{}',
                mix_id INTEGER NOT NULL DEFAULT -1, mix_at INTEGER NOT NULL DEFAULT 0, seen INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS sessions(hash TEXT PRIMARY KEY, user INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, expires INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS invites(hash TEXT PRIMARY KEY, creator INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created INTEGER NOT NULL, expires INTEGER NOT NULL, used_by TEXT, admin INTEGER NOT NULL DEFAULT 0, token TEXT);
            CREATE TABLE IF NOT EXISTS tracks(id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, cover TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS user_tracks(user INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, track TEXT NOT NULL REFERENCES tracks(id),
                liked_at INTEGER NOT NULL DEFAULT 0, offline INTEGER NOT NULL DEFAULT 0, played_at INTEGER NOT NULL DEFAULT 0, plays INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(user, track));
            CREATE TABLE IF NOT EXISTS playlists(id INTEGER PRIMARY KEY AUTOINCREMENT, user INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                name TEXT NOT NULL, offline INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS playlist_tracks(playlist INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                track TEXT NOT NULL REFERENCES tracks(id), position INTEGER NOT NULL, PRIMARY KEY(playlist, track));
            CREATE TABLE IF NOT EXISTS wanted(id INTEGER PRIMARY KEY AUTOINCREMENT, playlist INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, missing INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS blocked(user INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, key TEXT NOT NULL, label TEXT NOT NULL,
                created INTEGER NOT NULL, PRIMARY KEY(user, key));
            CREATE TABLE IF NOT EXISTS audio(id TEXT PRIMARY KEY, size INTEGER NOT NULL, mime TEXT NOT NULL, date INTEGER NOT NULL, loudness REAL);
            CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS client_errors(id INTEGER PRIMARY KEY AUTOINCREMENT, first INTEGER NOT NULL, at INTEGER NOT NULL, user TEXT NOT NULL,
                client TEXT NOT NULL, version TEXT NOT NULL, device TEXT NOT NULL, kind TEXT NOT NULL, message TEXT NOT NULL, detail TEXT NOT NULL,
                count INTEGER NOT NULL, UNIQUE(user, client, kind, message));
            CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, type TEXT NOT NULL, user TEXT, detail TEXT NOT NULL);
            CREATE INDEX IF NOT EXISTS user_tracks_user ON user_tracks(user);
            CREATE INDEX IF NOT EXISTS playlist_tracks_track ON playlist_tracks(track)
        """
    }
}
