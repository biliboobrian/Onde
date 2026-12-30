package app.onde

import app.onde.data.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ImportTest {
    @Test fun `liens reconnus dans un texte partagé`() {
        assertEquals(Link.Deezer("playlist", "908622995"), findLink("Écoute ça : https://www.deezer.com/fr/playlist/908622995?utm=x"))
        assertEquals(Link.Deezer("album", "302127"), findLink("https://www.deezer.com/album/302127"))
        assertEquals(Link.Spotify("playlist", "37i9dQZF1DXcBWIGoYBM5M"), findLink("https://open.spotify.com/intl-fr/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertEquals(Link.YouTube("PLabc_-1"), findLink("https://music.youtube.com/playlist?list=PLabc_-1&si=x"))
        assertEquals(Link.YouTube("PLabc"), findLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLabc&index=2"))
        assertEquals(Link.YouTube("PLabc"), findLink("https://youtu.be/dQw4w9WgXcQ?list=PLabc"))
        assertEquals(Link.Audiomack("https://audiomack.com/burna-boy/album/love-damini"), findLink("Écoute https://audiomack.com/burna-boy/album/love-damini?share=1"))
        assertEquals(Link.Audiomack("https://www.audiomack.com/john/playlist/best-of-2026"), findLink("https://www.audiomack.com/john/playlist/best-of-2026"))
        assertEquals(Link.NotAPlaylist, findLink("https://audiomack.com/burna-boy/song/last-last-africa"))
        assertEquals(Link.Bandcamp("https://khruangbin.bandcamp.com/album/mordechai"), findLink("https://khruangbin.bandcamp.com/album/mordechai?from=search"))
        assertEquals(Link.NotAPlaylist, findLink("https://khruangbin.bandcamp.com/track/first-class"))
        assertEquals(Link.Hearthis("https://hearthis.at/set/165502-503082"), findLink("Écoute https://hearthis.at/set/165502-503082/?x=1"))
        assertEquals(Link.Hearthis("https://hearthis.at/technofrequencyrecords/set/light-list-for-peace-in-the-family"), findLink("https://hearthis.at/technofrequencyrecords/set/light-list-for-peace-in-the-family/"))
        assertEquals(Link.NotAPlaylist, findLink("https://hearthis.at/ianbang/tease-me-909/"))
        assertEquals(Link.Short("https://link.deezer.com/s/30abc"), findLink("Ma playlist https://link.deezer.com/s/30abc !"))
        assertEquals(Link.NotAPlaylist, findLink("https://open.spotify.com/track/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(findLink("bonjour https://exemple.com/playlist/1"))
    }

    @Test fun `lecture de Deezer et de Spotify`() {
        val deezer = deezerSongs(JSONArray("""[{"title":"Hey Jude (Remastered 2015)","duration":429,"artist":{"name":"The Beatles"}}]"""))
        assertEquals(listOf(SongRef("Hey Jude (Remastered 2015)", "The Beatles", 429)), deezer)
        val page = """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Ma liste",
            "trackList":[{"title":"BbY WOW","subtitle":"KAROL G,${'\u00a0'}Judeline","duration":225834}]}}}}}}</script>"""
        val list = spotifyList(page)
        assertEquals("Ma liste", list.name)
        assertEquals(listOf(SongRef("BbY WOW", "KAROL G, Judeline", 225)), list.songs)
        assertFalse(list.truncated)
        assertThrows(ImportException::class.java) { spotifyList("""<script id="__NEXT_DATA__">{"props":{"pageProps":{}}}</script>""") }
    }

    @Test fun `lecture des fichiers CSV`() {
        val exportify = "\uFEFF\"Track URI\",\"Track Name\",\"Album Name\",\"Artist Name(s)\",\"Duration (ms)\"\r\n" +
            "\"x\",\"Say \"\"Hi\"\", now\",\"A\",\"Un, Deux\",\"201500\"\r\n"
        assertEquals(listOf(ImportedList("Été", listOf(SongRef("Say \"Hi\", now", "Un, Deux", 201)))), csvLists(exportify, "Été"))
        val tune = "Track name,Artist name,Album,Playlist name,Type,ISRC\nA,X,,Rock,Playlist,\nB,Y,,Pop,Playlist,\nC,Z,,Rock,Playlist,\n"
        assertEquals(listOf("Rock" to 2, "Pop" to 1), csvLists(tune, "f").map { it.name to it.songs.size })
        assertEquals(225, csvLists("Titre;Artiste;Durée\nA;X;3:45", "f").single().songs.single().duration)
        assertThrows(ImportException::class.java) { csvLists("a,b\n1,2", "f") }
    }

    private fun t(title: String, artist: String, duration: Int) = Track(title + duration, title, artist, duration, "")

    @Test fun `correspondance avec YouTube`() {
        val jude = SongRef("Hey Jude (Remastered 2015)", "The Beatles", 429)
        assertEquals("The Beatles Hey Jude", jude.searchText())
        assertNotNull(jude.matchIn(listOf(t("Hey Jude", "The Beatles", 431))))
        assertNull(jude.matchIn(listOf(t("Hey Jude", "Wilson Pickett", 429), t("Hey Jude (Live)", "The Beatles", 429))))
        // Le remix est écrit avec un tiret chez Spotify, entre parenthèses sur YouTube.
        val remix = SongRef("Dreams - Gigamesh Remix", "Fleetwood Mac, Gigamesh", 300)
        assertEquals("Dreams (Gigamesh Remix)", remix.matchIn(listOf(t("Dreams", "Fleetwood Mac", 300), t("Dreams (Gigamesh Remix)", "Fleetwood Mac", 301)))?.title)
        // La durée départage les versions ; une mention secondaire est ignorée si la durée est identique.
        assertEquals(231, SongRef("On The Floor", "Jennifer Lopez, Pitbull", 232).matchIn(listOf(t("On The Floor", "Jennifer Lopez", 285), t("On The Floor (Radio Edit)", "Jennifer Lopez", 231)))?.duration)
        assertNotNull(SongRef("Skyfall (From the Film)", "Adele", 286).matchIn(listOf(t("Skyfall", "Adele", 287))))
        assertNull(SongRef("Skyfall (From the Film)", "Adele", 286).matchIn(listOf(t("Skyfall", "Adele", 200))))
        assertNotNull(SongRef("Skyfall", "Adele", 0).matchIn(listOf(t("Skyfall", "Adele", 287))))
    }
}
