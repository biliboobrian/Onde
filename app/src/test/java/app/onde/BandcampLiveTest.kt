package app.onde

import app.onde.data.Bandcamp
import app.onde.data.SearchFilter
import app.onde.data.USER_AGENT
import app.onde.data.isBandcamp
import app.onde.data.trackUrl
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Vérifie que Bandcamp répond toujours comme prévu. À lancer à la main avec ONDE_BANDCAMP=1, ignoré sinon. */
class BandcampLiveTest {
    @Test fun `recherche, radio et flux audio`() = runBlocking {
        assumeTrue(System.getenv("ONDE_BANDCAMP") == "1")
        val http = OkHttpClient()
        val bandcamp = Bandcamp(http)
        val tracks = bandcamp.search("caravan palace lone digger", SearchFilter.Songs).tracks
        assertTrue("Recherche vide", tracks.size >= 3)
        val track = tracks.first { it.artist == "Caravan Palace" }
        assertTrue(isBandcamp(track.id))
        assertTrue(trackUrl(track.id).startsWith("https://caravanpalace.bandcamp.com/track/"))
        assertTrue(track.title.isNotEmpty() && track.cover.startsWith("https://"))

        val albums = bandcamp.search("khruangbin", SearchFilter.Albums).playlists
        assertTrue("Aucun album", albums.isNotEmpty())
        val (info, songs) = bandcamp.playlist(albums.first().url)
        assertTrue("Album vide", songs.isNotEmpty())
        assertTrue(info.name.isNotEmpty() && info.author.isNotEmpty())
        assertTrue("Titres d'album incomplets", songs.all { it.artist.isNotEmpty() && it.duration > 0 && isBandcamp(it.id) })
        assertNotNull("Pas de photo", bandcamp.picture("Khruangbin"))

        val radio = bandcamp.radio(track.id)
        assertTrue("Radio vide", radio.isNotEmpty())
        assertTrue(radio.none { it.id == track.id })

        val audio = bandcamp.audio(track.id, null)
        val request = Request.Builder().url(audio.url).header("User-Agent", USER_AGENT).header("Range", "bytes=0-65535").build()
        http.newCall(request).execute().use {
            assertEquals("Flux audio refusé", 206, it.code)
            assertEquals(65536, it.body.bytes().size)
        }
        // Le débit déjà en cache reste imposé.
        assertEquals(audio.itag, bandcamp.audio(track.id, audio.itag).itag)
    }
}
