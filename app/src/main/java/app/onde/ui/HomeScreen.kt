package app.onde.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.Track

/** Un style est décrit par des morceaux emblématiques : bien plus fiable que de chercher « techno » ou « années 40 ». */
private class Mood(val name: String, val hue: Float, seeds: String) { val seeds = seeds.split('|') }

private val moods = listOf(
    Mood("Sur la route", 28f, "AC/DC Highway to Hell|Tom Petty Free Fallin'|Steppenwolf Born to Be Wild|Creedence Clearwater Revival Fortunate Son|Lynyrd Skynyrd Sweet Home Alabama|The Killers Mr. Brightside"),
    Mood("Rap français", 265f, "IAM Petit frère|Orelsan La pluie|Nekfeu On verra|Booba DKR|PNL Au DD|Bigflo & Oli Dommage"),
    Mood("Électro", 190f, "Daft Punk Around the World|Justice D.A.N.C.E.|Kavinsky Nightcall|Gesaffelstein Pursuit|Vitalic Poison Lips|The Chemical Brothers Galvanize"),
    Mood("Electro house", 205f, "Benny Benassi Satisfaction|Deadmau5 Ghosts 'n' Stuff|Eric Prydz Pjanoo|Avicii Levels|Swedish House Mafia One|Wolfgang Gartner Illmerica"),
    Mood("Electro swing", 50f, "Parov Stelar Booty Swing|Caravan Palace Lone Digger|Caro Emerald That Man|Jamie Berry Delight|Swingrowers Midnight|Tape Five Soulful Spirit"),
    Mood("House", 175f, "Stardust Music Sounds Better With You|Frankie Knuckles Your Love|Modjo Lady (Hear Me Tonight)|Robin S Show Me Love|Kerri Chandler Rain|Fred again.. Delilah"),
    Mood("Techno", 240f, "Laurent Garnier Crispy Bacon|Jeff Mills The Bells|Charlotte de Witte Sgadi Li Mi|Amelie Lens Follow|Paul Kalkbrenner Sky and Sand|Robert Hood Minus"),
    Mood("Rock", 0f, "Queen Don't Stop Me Now|Nirvana Smells Like Teen Spirit|The Rolling Stones Paint It Black|Led Zeppelin Whole Lotta Love|Red Hot Chili Peppers Californication|Arctic Monkeys Do I Wanna Know?"),
    Mood("Métal", 345f, "Metallica Enter Sandman|Iron Maiden Fear of the Dark|Gojira Stranded|Rammstein Du hast|System of a Down Chop Suey!|Black Sabbath Paranoid"),
    Mood("Pop", 325f, "Dua Lipa Levitating|The Weeknd Blinding Lights|Lady Gaga Bad Romance|Angèle Balance ton quoi|Harry Styles As It Was|Bruno Mars Treasure"),
    Mood("Chill", 150f, "Tame Impala The Less I Know the Better|Khruangbin White Gloves|Bon Iver Holocene|Men I Trust Show Me How|Cigarettes After Sex Apocalypse|Glass Animals Gooey"),
    Mood("Lo-fi", 100f, "Nujabes Feather|Jinsang Affection|Idealism Controlla|Tomppabeats Monday Loop|J Dilla Time: The Donut of the Heart|Kupla Owls of the Night"),
    Mood("Chanson française", 220f, "Jacques Brel Ne me quitte pas|Joe Dassin Les Champs-Élysées|Francis Cabrel Je l'aime à mourir|Georges Brassens Les copains d'abord|Charles Aznavour La bohème|Renaud Mistral gagnant"),
    Mood("Disco & funk", 310f, "Chic Good Times|Bee Gees Stayin' Alive|Earth, Wind & Fire September|Donna Summer I Feel Love|Kool & The Gang Celebration|Patrick Hernandez Born to Be Alive"),
    Mood("Soul & R'n'B", 15f, "Marvin Gaye Ain't No Mountain High Enough|Aretha Franklin Respect|Otis Redding (Sittin' On) The Dock of the Bay|Al Green Let's Stay Together|Amy Winehouse Back to Black|Bill Withers Ain't No Sunshine"),
    Mood("Reggae", 125f, "Bob Marley Is This Love|Gregory Isaacs Night Nurse|Jimmy Cliff The Harder They Come|Toots and the Maytals 54-46 Was My Number|Peter Tosh Legalize It|Tiken Jah Fakoly Plus rien ne m'étonne"),
    Mood("Jazz", 45f, "Dave Brubeck Take Five|Miles Davis So What|Nina Simone Feeling Good|John Coltrane My Favorite Things|Chet Baker My Funny Valentine|Louis Armstrong What a Wonderful World"),
    Mood("Blues", 230f, "B.B. King The Thrill Is Gone|Muddy Waters Mannish Boy|John Lee Hooker Boom Boom|Gary B.B. Coleman The Sky Is Crying|Stevie Ray Vaughan Pride and Joy|Etta James I'd Rather Go Blind"),
    Mood("Classique", 275f, "Debussy Clair de lune|Vivaldi Winter Four Seasons|Erik Satie Gymnopédie No. 1|Chopin Nocturne Op. 9 No. 2|Beethoven Moonlight Sonata|Bach Cello Suite No. 1 Prelude"),
    Mood("Années 40", 35f, "Glenn Miller In the Mood|The Andrews Sisters Boogie Woogie Bugle Boy|Édith Piaf La vie en rose|Charles Trenet La mer|The Ink Spots I Don't Want to Set the World on Fire|Django Reinhardt Nuages"),
    Mood("Années 50", 10f, "Elvis Presley Hound Dog|Chuck Berry Johnny B. Goode|Bill Haley Rock Around the Clock|Little Richard Tutti Frutti|Dean Martin That's Amore|Ritchie Valens La Bamba"),
    Mood("Années 60", 85f, "The Beatles Twist and Shout|France Gall Poupée de cire poupée de son|The Beach Boys Good Vibrations|Françoise Hardy Tous les garçons et les filles|The Supremes You Can't Hurry Love|Claude François Belles belles belles"),
    Mood("Années 70", 65f, "ABBA Dancing Queen|Fleetwood Mac Dreams|Michel Polnareff On ira tous au paradis|David Bowie Starman|Boney M. Rasputin|Véronique Sanson Amoureuse"),
    Mood("Années 80", 290f, "a-ha Take On Me|Indochine L'aventurier|Eurythmics Sweet Dreams|Jean-Jacques Goldman Quand la musique est bonne|Depeche Mode Just Can't Get Enough|Desireless Voyage voyage"),
    Mood("Années 90", 180f, "Haddaway What Is Love|MC Solaar Bouge de là|Corona The Rhythm of the Night|Oasis Wonderwall|Spice Girls Wannabe|Ophélie Winter Dieu m'a donné la foi"),
    Mood("Années 2000", 335f, "Beyoncé Crazy in Love|Diam's La boulette|OutKast Hey Ya!|Gorillaz Feel Good Inc.|Britney Spears Toxic|Superbus Lola"),
)

@Composable
fun HomeScreen(onSettings: () -> Unit, onPlaylist: (Long) -> Unit, onLibrary: () -> Unit) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val history by remember { app.library.history(30) }.collectAsStateWithLifecycle(emptyList())
    val most by remember { app.library.mostPlayed(18) }.collectAsStateWithLifecycle(emptyList())
    val liked by remember { app.library.liked() }.collectAsStateWithLifecycle(emptyList())
    val playlists by remember { app.library.playlists() }.collectAsStateWithLifecycle(emptyList())
    val network by app.network.flow.collectAsStateWithLifecycle()
    val radioLoading by app.player.radioLoading.collectAsStateWithLifecycle()
    // Une radio par artiste écouté ou aimé.
    val seeds = remember(history, most, liked) { (most + liked.take(20) + history).filter { it.duration < 15 * 60 }.distinctBy { it.artist }.take(12) }

    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        item {
            ScreenTitle("Onde") {
                if (!network.online) Icon(Icons.Rounded.CloudOff, "Sans réseau", Modifier.padding(12.dp), MaterialTheme.colorScheme.primary)
                FilledTonalIconButton(onSettings) { Icon(Icons.Rounded.Settings, "Réglages") }
            }
        }
        if (radioLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Gutter)) }
        if (seeds.isNotEmpty()) item {
            ShelfHeader("Tes radios", "Des titres similaires à ce que tu écoutes")
            Shelf(seeds) { t ->
                MediaCard("Radio ${t.artist}", "D'après « ${t.title} »", t.cover, { app.player.startRadio(t) },
                    onMenu = { sheets.open(t) }, badge = Icons.Rounded.Sensors)
            }
        }
        if (playlists.isNotEmpty()) item {
            ShelfHeader("Tes playlists", onMore = onLibrary)
            Shelf(playlists) { p -> MediaCard(p.name, titles(p.count), p.cover, { onPlaylist(p.id) }, stacked = true) }
        }
        if (history.isNotEmpty()) item { TrackPages("Écoutés récemment", history) }
        if (most.size >= 3) item { TrackPages("Les plus écoutés", most) }
        item { ShelfHeader("Radios par ambiance", if (seeds.isEmpty()) "Choisis un style, la musique démarre toute seule" else null) }
        items(moods.chunked(2)) { pair ->
            Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { mood ->
                    Box(
                        Modifier.weight(1f).height(72.dp).clip(CoverShape)
                            .background(Brush.linearGradient(listOf(Color.hsl(mood.hue, 0.5f, 0.42f), Color.hsl((mood.hue + 40) % 360, 0.5f, 0.22f))))
                            .clickable(enabled = !radioLoading) { app.player.startRadio(mood.name, mood.seeds) }.padding(16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(mood.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun <T> Shelf(list: List<T>, content: @Composable (T) -> Unit) =
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter - 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(list) { content(it) }
    }

/** Titres par pages de trois, à faire défiler horizontalement. */
@Composable
private fun TrackPages(title: String, tracks: List<Track>) {
    val app = LocalApp.current
    val sheets = LocalSheets.current
    val pages = tracks.chunked(3)
    ShelfHeader(title, onShuffle = { app.player.play(tracks, shuffle = true) })
    HorizontalPager(rememberPagerState { pages.size }, contentPadding = PaddingValues(end = 40.dp), verticalAlignment = Alignment.Top) { page ->
        Column {
            pages.getOrNull(page)?.forEachIndexed { i, t ->
                TrackRow(t, { app.player.play(tracks, page * 3 + i) }, onMenu = { sheets.open(t) })
            }
        }
    }
}
