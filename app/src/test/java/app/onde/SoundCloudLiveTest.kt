package app.onde

import app.onde.data.SearchFilter
import app.onde.data.SoundCloud
import app.onde.data.USER_AGENT
import app.onde.data.isSoundCloud
import app.onde.data.trackUrl
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Vérifie que SoundCloud répond toujours comme prévu. À lancer à la main avec ONDE_SOUNDCLOUD=1, ignoré sinon. */
class SoundCloudLiveTest {
    @Test fun `recherche, radio et flux audio`() = runBlocking {
        assumeTrue(System.getenv("ONDE_SOUNDCLOUD") == "1")
        val http = OkHttpClient()
        val soundcloud = SoundCloud(http)
        val tracks = soundcloud.search("lofi hip hop", SearchFilter.Songs).tracks
        assertTrue("Recherche vide", tracks.size >= 5)
        val playlists = soundcloud.search("lofi hip hop", SearchFilter.Playlists).playlists
        assertTrue("Aucune playlist", playlists.isNotEmpty())
        assertTrue("Aucune suggestion", soundcloud.suggestions("lofi").isNotEmpty())
        val track = tracks.first { it.duration in 60..600 }
        assertTrue(isSoundCloud(track.id))
        assertTrue(trackUrl(track.id).startsWith("https://soundcloud.com/"))
        assertTrue("Radio vide", soundcloud.radio(track.id).isNotEmpty())
        assertTrue("Playlist vide", soundcloud.playlist(playlists.first().url).second.isNotEmpty())

        val audio = soundcloud.audio(track.id, null, true)
        assertEquals(audio.urls.size, audio.sizes.size)
        // L'en-tête se termine par l'index, qui décrit chaque segment.
        val index = audio.header.size - (32 + 12 * audio.sizes.size)
        assertEquals("ftyp", audio.header.decodeToString(4, 8))
        assertEquals("sidx", audio.header.decodeToString(index + 4, index + 8))
        val request = Request.Builder().url(audio.urls.first()).header("User-Agent", USER_AGENT).header("Range", "bytes=0-").build()
        http.newCall(request).execute().use {
            assertTrue("Segment refusé", it.isSuccessful)
            assertEquals(audio.sizes.first(), it.body.bytes().size.toLong())
        }
        // Le débit déjà en cache reste imposé.
        assertEquals(audio.quality, soundcloud.audio(track.id, audio.quality, false).quality)
    }
}
