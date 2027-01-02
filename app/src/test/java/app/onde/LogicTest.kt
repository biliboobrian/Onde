package app.onde

import app.onde.data.AutoBackup
import app.onde.data.Catalog
import app.onde.data.SearchFilter
import app.onde.data.interleave
import app.onde.data.isSoundCloud
import app.onde.data.isAudiomack
import app.onde.data.isBandcamp
import app.onde.data.isHearthis
import app.onde.data.isTrackId
import app.onde.data.liveTitle
import app.onde.data.trackUrl
import app.onde.data.Track
import app.onde.data.TrackSort
import app.onde.data.Updater.Companion.isNewer
import app.onde.data.Updater.Companion.summary
import app.onde.data.artistKey
import app.onde.data.artistName
import app.onde.data.audioQuery
import app.onde.data.audioVersionIn
import app.onde.data.blockedArtistKey
import app.onde.data.isBlocked
import app.onde.data.looksLikeClip
import app.onde.data.looksLive
import app.onde.data.wantsLive
import app.onde.data.matches
import app.onde.data.searchWords
import app.onde.data.songKey
import app.onde.data.sourceName
import app.onde.data.sortedBy
import app.onde.playback.EqPreset
import app.onde.playback.Equalizer
import app.onde.playback.LoudnessMeter
import app.onde.playback.volumeFor
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LogicTest {
    @Test fun `le clip et la version album sont le même morceau`() {
        val album = songKey("Wake Up Romeo", "Caro Emerald")
        assertEquals(album, songKey("Caro Emerald - Wake Up Romeo (Official Live Video)".replace("Live ", ""), "caroemerald"))
        assertEquals(songKey("L'enfer", "Stromae"), songKey("Stromae - L’enfer (Official Video)", "StromaeVEVO"))
        assertEquals(songKey("Instant Crush", "Daft Punk"), songKey("Instant Crush (feat. Julian Casablancas)", "Daft Punk"))
        assertEquals(songKey("Dreams", "Fleetwood Mac"), songKey("Dreams (2004 Remaster)", "Fleetwood Mac"))
        assertEquals(songKey("Dreams", "Fleetwood Mac"), songKey("Dreams - 2004 Remaster", "Fleetwood Mac"))
    }

    @Test fun `un remix, un live ou une reprise restent distincts`() {
        val original = songKey("Dreams", "Fleetwood Mac")
        assertNotEquals(original, songKey("Dreams (Gigamesh Remix)", "Fleetwood Mac"))
        assertNotEquals(original, songKey("Dreams (Official Live Video)", "Fleetwood Mac"))
        assertNotEquals(original, songKey("Dreams", "The Cranberries"))
        assertNotEquals(songKey("Rock & Roll (Part 1)", "X"), songKey("Rock & Roll (Part 2)", "X"))
    }

    @Test fun `les titres entièrement entre parenthèses ou non latins gardent une clé`() {
        assertNotEquals(songKey("(Official Video)", "X"), songKey("(Audio)", "X"))
        assertNotEquals(songKey("夜に駆ける", "YOASOBI"), songKey("アイドル", "YOASOBI"))
        assertEquals("beyonce", artistKey("Beyoncé"))
        assertEquals(artistKey("Modjo"), artistKey("ModjoOfficial"))
    }

    @Test fun `nom d'artiste d'après la chaîne`() {
        assertEquals("Modjo", artistName("ModjoOfficial"))
        assertEquals("Caravan Palace", artistName("CaravanPalace"))
        assertEquals("Daft Punk", artistName("DaftPunkVEVO"))
        for (name in listOf("OutKast", "Daft Punk", "MGMT", "deadmau5", "VEVO")) assertEquals(name, artistName(name))
    }

    @Test fun `bloquer un artiste couvre ses duos`() {
        val blocked = setOf(blockedArtistKey("Pharrell Williams"))
        assertTrue(Track("1", "Happy", "Pharrell Williams", 200, "").isBlocked(blocked))
        assertTrue(Track("2", "Get Lucky", "Daft Punk & Pharrell Williams", 200, "").isBlocked(blocked))
        assertFalse(Track("3", "Da Funk", "Daft Punk", 200, "").isBlocked(blocked))
    }

    private fun t(title: String, artist: String, duration: Int, id: String = title) = Track(id, title, artist, duration, "")

    @Test fun `un clip est remplacé par sa version audio`() {
        val gala = t("GALA - Freed from desire [Official 4K Video]", "DO IT YOURSELF", 214)
        assertTrue(gala.looksLikeClip())
        assertEquals("GALA Freed from desire", gala.audioQuery())
        assertEquals("ok", gala.audioVersionIn(listOf(t("Freed from Desire", "Gala", 211, "ok")))?.id)

        // Plusieurs versions : la durée la plus proche l'emporte.
        val floor = t("Jennifer Lopez, Pitbull - On The Floor (Official Music Video)", "Jennifer Lopez", 267)
        val versions = listOf(t("On The Floor (Radio Edit)", "Jennifer Lopez", 231, "radio"), t("On The Floor", "Jennifer Lopez", 285, "album"))
        assertEquals("album", floor.audioVersionIn(versions)?.id)

        assertEquals("ok", t("Caravan Palace – Miracle (official audio)", "CaravanPalace", 220).audioVersionIn(listOf(t("Miracle", "Caravan Palace", 220, "ok")))?.id)
        assertEquals("ok", t("ANOTR ft. 54 Ultra - Talk To You", "Une chaîne", 190).audioVersionIn(listOf(t("Talk To You (feat. 54 Ultra)", "ANOTR", 192, "ok")))?.id)
        assertFalse(t("Titanium (feat. Sia)", "David Guetta", 246).looksLikeClip())
    }

    @Test fun `un live, un remix, une reprise ou une autre durée ne sont pas remplacés`() {
        val studio = listOf(t("Lone Digger", "Caravan Palace", 230))
        assertNull(t("Caravan Palace - Lone Digger (Live)", "CaravanPalace", 226).audioVersionIn(studio))
        assertNull(t("Caravan Palace - Lone Digger (Someone Remix)", "CaravanPalace", 230).audioVersionIn(studio))
        assertNull(t("Caravan Palace - Lone Digger (Cover)", "Quelqu'un", 230).audioVersionIn(studio))
        assertNull(t("Caravan Palace - Lone Digger (Official MV)", "CaravanPalace", 400).audioVersionIn(studio))
        assertNull(t("Caravan Palace - Lone Digger (Official MV)", "CaravanPalace", 0).audioVersionIn(studio))
        assertNull(t("Lone Digger (Official Video)", "Un homonyme", 230).audioVersionIn(studio))
    }

    @Test fun `titre annoncé par une radio en direct`() {
        assertEquals("Dire Straits - The Man's Too Strong", liveTitle(" Dire Straits - The Man's Too Strong ", "Radio Paradise"))
        assertEquals("Nova - Bossa Nova", liveTitle("Nova - Bossa Nova", "Nova"))
        // Vide, ou le nom de la station : rien à afficher.
        assertEquals(null, liveTitle(" - ", "Radio Nasaem"))
        assertEquals(null, liveTitle("", "FIP"))
        assertEquals(null, liveTitle(null, "FIP"))
        assertEquals(null, liveTitle("VRT Studio Brussel", "Studio Brussel"))
        assertEquals(null, liveTitle("Sham FM", "sham fm"))
    }

    @Test fun `recherche et tri dans la bibliothèque`() {
        val list = listOf(t("Été 90", "Thérapie Taxi", 200), t("Alors on danse", "Stromae", 208), t("L'enfer", "Stromae", 190))
        assertEquals(listOf("Été 90"), list.filter { it.matches(searchWords("taxi ETE")) }.map { it.title })
        assertEquals(2, list.count { it.matches(searchWords("strom")) })
        assertEquals(0, list.count { it.matches(searchWords("stromae taxi")) })
        assertEquals(listOf("Alors on danse", "Été 90", "L'enfer"), list.sortedBy(TrackSort.Title).map { it.title })
        assertEquals(listOf("Alors on danse", "L'enfer", "Été 90"), list.sortedBy(TrackSort.Artist).map { it.title })
        assertEquals(list, list.sortedBy(TrackSort.Default))
    }

    @Test fun `seules les vieilles sauvegardes automatiques sont supprimées`() {
        val names = listOf("onde-sauvegarde.json", "photo.jpg", "onde-sauvegarde-2026-12-01 (copie).json") + (1..6).map { "onde-sauvegarde-2026-12-0$it.json" }
        assertEquals(listOf("onde-sauvegarde-2026-12-02.json", "onde-sauvegarde-2026-12-01.json"), AutoBackup.outdated(names))
        assertEquals(emptyList<String>(), AutoBackup.outdated(names.take(4)))
    }

    @Test fun `une sauvegarde garde ses titres SoundCloud`() {
        assertTrue(isTrackId("dQw4w9WgXcQ"))
        assertTrue(isTrackId("sc:dj-kb:get-lucky-original-version"))
        assertFalse(isTrackId("sc:dj-kb"))
        assertTrue(isTrackId("am:18375365:burna-boy:last-last-africa"))
        assertTrue(isTrackId("bc:khruangbin:first-class"))
        assertFalse(isTrackId("bc:khruangbin"))
        assertFalse(isTrackId("am:burna-boy:last-last-africa"))
        assertFalse(isTrackId("sc:"))
        assertFalse(isTrackId("trop-court"))
        assertFalse(isTrackId(""))
    }

    @Test fun `comparaison des versions`() {
        assertTrue(isNewer("1.10.0", "1.9.2"))
        assertTrue(isNewer("1.0.1", "1.0"))
        assertFalse(isNewer("1.0.0", "1.0"))
        assertFalse(isNewer("1.2.0", "1.2.1"))
        assertTrue(isNewer("1.2.0", "1.2.0-beta1"))
    }

    @Test fun `résumé des versions manquées`() {
        val releases = listOf(
            "1.0.9" to "- Neuf", "1.0.10" to "## Titre\n- **Dix**\n", "1.0.8" to "- Huit",
            "1.0.11" to "**Full Changelog**: https://exemple",
        )
        assertEquals("Version 1.0.10\nTitre\n• Dix\n\nVersion 1.0.9\n• Neuf", summary(releases, "1.0.8"))
        assertEquals("Titre\n• Dix", summary(releases, "1.0.9"))
        assertEquals("", summary(releases, "1.0.10"))
    }

    /** Niveau de sortie, en décibels, d'un sinus à pleine échelle passé dans l'égaliseur. */
    private fun level(gains: List<Int>, hz: Int, rate: Int = 48000): Double {
        val eq = Equalizer(rate, 2, gains)
        val out = FloatArray(rate) { i -> val x = sin(2 * PI * hz * i / rate).toFloat(); eq.process(-x, 1); eq.process(x, 0) }
        return 20 * Math.log10(out.drop(rate / 2).maxOf { Math.abs(it) }.toDouble())
    }

    @Test fun `égaliseur`() {
        for (hz in listOf(60, 1000, 14000)) assertEquals(0.0, level(EqPreset.Flat.gains, hz), 0.05)
        // La bande poussée ressort de 6 dB par rapport au reste, sans dépasser la pleine échelle.
        val bass = listOf(6, 0, 0, 0, 0)
        assertEquals(6.0, level(bass, 60) - level(bass, 5000), 0.3)
        assertEquals(-6.0, level(listOf(0, 0, -6, 0, 0), 910), 0.3)
        for (p in EqPreset.entries.map { it.gains } + listOf(List(5) { 10 })) for (hz in listOf(40, 60, 120, 230, 500, 910, 2000, 3600, 8000, 14000)) {
            assertTrue("$p à $hz Hz", level(p, hz) < 0.1)
            assertTrue("$p à $hz Hz", level(p, hz, 44100) < 0.1)
        }
    }

    /** Référence de la norme : un sinus stéréo de 997 Hz à -23 dBFS mesure -23 LUFS. */
    @Test fun `mesure du volume`() {
        val amplitude = Math.pow(10.0, -23 / 20.0)
        val samples = FloatArray(48000 * 5 * 2) { (amplitude * sin(2 * PI * 997 * (it / 2) / 48000)).toFloat() }
        val lufs = LoudnessMeter().apply { add(samples, 2, 48000) }.result()!!
        assertEquals(-23f, lufs, 0.1f)
        assertNull(LoudnessMeter().apply { add(FloatArray(96000), 2, 48000) }.result())
        assertEquals(1f, volumeFor(-20f), 0.001f)
        assertEquals(0.5f, volumeFor(-10f), 0.01f)
    }

    @Test fun `fournisseurs entrelacés et liens de partage`() {
        assertEquals(listOf(1, 10, 2, 20, 3), interleave(listOf(listOf(1, 2, 3), listOf(10, 20))))
        assertEquals(emptyList<Int>(), interleave(emptyList<List<Int>>()))
        assertTrue(isSoundCloud("sc:artiste:titre"))
        assertFalse(isSoundCloud("dQw4w9WgXcQ"))
        assertEquals("https://soundcloud.com/artiste/titre", trackUrl("sc:artiste:titre"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", trackUrl("dQw4w9WgXcQ"))
        assertEquals(listOf(SearchFilter.Songs, SearchFilter.Playlists, SearchFilter.Long), Catalog.filters(youtube = false, soundcloud = true, audiomack = false, bandcamp = false))
        assertEquals(listOf(SearchFilter.Songs, SearchFilter.Albums, SearchFilter.Playlists, SearchFilter.Long), Catalog.filters(youtube = false, soundcloud = false, audiomack = true, bandcamp = false))
        assertEquals(listOf(SearchFilter.Songs, SearchFilter.Albums), Catalog.filters(youtube = false, soundcloud = false, audiomack = false, bandcamp = true))
        assertEquals(listOf(SearchFilter.Songs, SearchFilter.Albums, SearchFilter.Playlists, SearchFilter.Long), Catalog.filters(youtube = false, soundcloud = true, audiomack = false, bandcamp = true))
        assertEquals(SearchFilter.entries, Catalog.filters(youtube = true, soundcloud = false, audiomack = false, bandcamp = false))
        assertTrue(isBandcamp("bc:khruangbin:first-class"))
        assertEquals("https://khruangbin.bandcamp.com/track/first-class", trackUrl("bc:khruangbin:first-class"))
        assertEquals("Bandcamp", sourceName("bc:khruangbin:first-class"))
        assertEquals("Bandcamp", sourceName("https://khruangbin.bandcamp.com/album/mordechai"))
        assertEquals(listOf(SearchFilter.Songs, SearchFilter.Playlists, SearchFilter.Long), Catalog.filters(youtube = false, soundcloud = false, audiomack = false, bandcamp = false, hearthis = true))
        assertTrue(isHearthis("ha:ianbang:tease-me-909"))
        assertTrue(isTrackId("ha:tconev65mail.bg-ro:09-t-ark-count-on-me-remix-ne8"))
        assertEquals("https://hearthis.at/ianbang/tease-me-909/", trackUrl("ha:ianbang:tease-me-909"))
        assertEquals("hearthis.at", sourceName("ha:ianbang:tease-me-909"))
        assertEquals("hearthis.at", sourceName("https://hearthis.at/set/165502-503082/"))
        assertTrue(isAudiomack("am:18375365:burna-boy:last-last-africa"))
        assertFalse(isAudiomack("sc:artiste:titre"))
        assertEquals("https://audiomack.com/burna-boy/song/last-last-africa", trackUrl("am:18375365:burna-boy:last-last-africa"))
        assertEquals("Audiomack", sourceName("am:18375365:burna-boy:last-last-africa"))
        assertEquals("Audiomack", sourceName("https://audiomack.com/burna-boy/album/love-damini"))
        assertEquals("SoundCloud", sourceName("sc:artiste:titre"))
        assertEquals("SoundCloud", sourceName("https://soundcloud.com/artiste/sets/album"))
        assertEquals("YouTube", sourceName("dQw4w9WgXcQ"))
    }

    @Test fun `les concerts ne sortent que sur demande`() {
        for (title in listOf(
            "One More Time (Live at Coachella 2006)", "Alive 2007 - Live", "Creep [Live]", "Around the World - Live in Paris",
            "Fred again.. | Boiler Room: London", "Martin Garrix - Tomorrowland 2023", "Nirvana - MTV Unplugged", "Stromae en concert",
            "Daft Punk live at Wireless Festival", "Angèle - Tiny Desk Concert", "Indochine - Central Tour 2022", "Solomun DJ set",
        )) assertTrue(title, looksLive(title))
        for (title in listOf(
            "Live Forever", "Long Live", "Live and Let Die", "Live Your Life (feat. Rihanna)", "Tour de France", "One More Time",
            "Get Lucky (Radio Edit)", "Titanium (feat. Sia)", "Alive", "Concerto pour une voix", "We Live for Love",
        )) assertFalse(title, looksLive(title))
        assertTrue(looksLive("Around the World", "Tomorrowland"))
        assertTrue(wantsLive("daft punk live"))
        assertTrue(wantsLive("stromae concert bercy"))
        assertTrue(wantsLive("tomorrowland 2023"))
        assertFalse(wantsLive("daft punk"))
        assertFalse(wantsLive("oasis live forever").not()) // « live » dans la recherche suffit à tout montrer
    }
}
