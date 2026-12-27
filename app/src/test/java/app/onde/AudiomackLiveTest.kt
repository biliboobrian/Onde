package app.onde

import app.onde.data.Audiomack
import app.onde.data.SearchFilter
import app.onde.data.USER_AGENT
import app.onde.data.isAudiomack
import app.onde.data.trackUrl
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Vérifie qu'Audiomack répond toujours comme prévu. À lancer à la main avec ONDE_AUDIOMACK=1, ignoré sinon. */
class AudiomackLiveTest {
    @Test fun `recherche, radio et flux audio`() = runBlocking {
        assumeTrue(System.getenv("ONDE_AUDIOMACK") == "1")
        val http = OkHttpClient()
        var kept: Pair<String, String>? = null
        val audiomack = Audiomack(http, { kept }, { kept = it })
        val tracks = audiomack.search("burna boy", SearchFilter.Songs).tracks
        assertTrue("Recherche vide", tracks.size >= 5)
        assertNotNull("Clé non gardée", kept)
        val albums = audiomack.search("burna boy", SearchFilter.Albums).playlists
        assertTrue("Aucun album", albums.isNotEmpty())
        val playlists = audiomack.search("afrobeats", SearchFilter.Playlists).playlists
        assertTrue("Aucune playlist", playlists.isNotEmpty())
        assertTrue("Playlist vide", audiomack.playlist(playlists.first().url).second.isNotEmpty())
        assertTrue("Album vide", albums.any { audiomack.playlist(it.url).second.isNotEmpty() })
        assertNotNull("Pas de photo", audiomack.picture("Burna Boy"))

        val track = tracks.first { it.duration in 60..600 }
        assertTrue(isAudiomack(track.id))
        assertTrue(trackUrl(track.id).startsWith("https://audiomack.com/"))
        assertTrue(track.title.isNotEmpty() && track.artist.isNotEmpty() && track.cover.startsWith("https://"))
        assertTrue("Radio vide", audiomack.radio(track.id).isNotEmpty())

        val audio = audiomack.audio(track.id, null, true)
        val request = Request.Builder().url(audio.url).header("User-Agent", USER_AGENT).header("Range", "bytes=0-65535").build()
        http.newCall(request).execute().use {
            assertEquals("Flux audio refusé", 206, it.code)
            assertEquals(65536, it.body.bytes().size)
        }
        // La qualité déjà en cache reste imposée.
        assertEquals(audio.itag, audiomack.audio(track.id, audio.itag, false).itag)
        // Une clé périmée est relue sur le site.
        val stale = Audiomack(http, { "audiomack-web" to "perimee" })
        assertTrue("Clé non renouvelée", stale.search("burna boy", SearchFilter.Songs).tracks.isNotEmpty())
    }
}
