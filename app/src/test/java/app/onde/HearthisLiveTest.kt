package app.onde

import app.onde.data.Hearthis
import app.onde.data.SearchFilter
import app.onde.data.USER_AGENT
import app.onde.data.isHearthis
import app.onde.data.trackUrl
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Vérifie que hearthis.at répond toujours comme prévu. À lancer à la main avec ONDE_HEARTHIS=1, ignoré sinon. */
class HearthisLiveTest {
    @Test fun `recherche, playlist, radio et flux audio`() = runBlocking {
        assumeTrue(System.getenv("ONDE_HEARTHIS") == "1")
        val http = OkHttpClient()
        val hearthis = Hearthis(http)
        val tracks = hearthis.search("daft punk", SearchFilter.Songs).tracks
        assertTrue("Recherche vide", tracks.size >= 3)
        val track = tracks.first()
        assertTrue(isHearthis(track.id))
        assertTrue(trackUrl(track.id).startsWith("https://hearthis.at/"))
        assertTrue(track.title.isNotEmpty() && track.artist.isNotEmpty() && track.duration > 0 && track.cover.startsWith("https://"))
        assertTrue("Aucun titre long", hearthis.search("techno set", SearchFilter.Songs).tracks.any { it.duration > 12 * 60 })
        assertTrue("Entités HTML restées dans les noms", tracks.none { "&amp;" in it.title || "&amp;" in it.artist })

        val playlists = hearthis.search("techno", SearchFilter.Playlists).playlists
        assertTrue("Aucune playlist", playlists.isNotEmpty())
        val (info, songs) = hearthis.playlist(playlists.first().url)
        assertTrue("Playlist vide", songs.isNotEmpty())
        assertTrue("Playlist sans nom ni auteur", info.name.isNotEmpty() && info.name != "Playlist hearthis.at" && info.author.isNotEmpty())
        assertNotNull("Pas de photo", hearthis.picture(track.artist))

        val radio = hearthis.radio(track.id)
        assertTrue("Radio vide", radio.isNotEmpty())
        assertTrue(radio.none { it.id == track.id })

        val audio = hearthis.audio(track.id, null)
        val request = Request.Builder().url(audio.url).header("User-Agent", USER_AGENT).header("Range", "bytes=0-65535").build()
        http.newCall(request).execute().use {
            assertEquals("Flux audio refusé", 206, it.code)
            assertEquals(65536, it.body.bytes().size)
        }
        assertEquals(audio.itag, hearthis.audio(track.id, audio.itag).itag)
    }
}
