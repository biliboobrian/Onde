package app.onde.data

import java.text.Normalizer

private val accents = Regex("\\p{Mn}+")
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val brackets = Regex("[(\\[][^)\\]]*[)\\]]")
/** Mentions qui ne changent pas le morceau, contrairement à « remix », « live » ou « acoustic ». */
private val noise = Regex(
    "\\b(official|officiel|officielle|video|clip|audio|lyrics?|paroles|visuali[sz]er|remaster(ed|ise)?|hd|hq|4k|feat|ft|featuring|with|avec|radio edit|single version|album version|explicit|stereo|mono)\\b"
)
private val changes = Regex("\\b(remix|live|acoustic|acoustique|instrumental|karaoke|cover|sped|slowed|demo)\\b")
private val featuring = Regex("\\s(feat\\.?|ft\\.?|featuring)\\s.*$")
private val spaces = Regex("\\s+")
private val channelSuffix = Regex("\\s*(VEVO|Official|Officiel)$")
private val gluedWords = Regex("^(\\p{Lu}\\p{Ll}{4,}){2,}$")
private val caseBoundary = Regex("(?<=\\p{Ll})(?=\\p{Lu})")
private val artistSeparators = Regex("\\s*[,;&]\\s*")

private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(accents, "")

/** « Caro Emerald », « caroemerald » et « CaroEmeraldVEVO » donnent la même clé. */
fun artistKey(artist: String) = plain(artist).removeSuffix(" - topic").replace(separators, "").removeSuffix("vevo")
    .let { key -> key.removeSuffix("official").ifEmpty { key } }

/** Nom d'artiste lisible à partir d'un nom de chaîne : « CaravanPalaceVEVO » devient « Caravan Palace ». */
fun artistName(channel: String): String {
    val name = channel.trim().replace(channelSuffix, "").ifEmpty { return channel }
    // Les vrais noms en un mot (« OutKast », « deadmau5 ») ne sont pas touchés : seulement les chaînes nettoyées ou à longs mots collés.
    val glued = ' ' !in name && (name != channel.trim() || gluedWords.matches(name))
    return if (glued) name.replace(caseBoundary, " ") else name
}

/** Clé commune au clip et à la version album d'un même morceau ; un remix ou un live garde la sienne. */
fun songKey(title: String, artist: String): String {
    val who = artistKey(artist)
    var name = plain(title)
    val dash = name.indexOf(" - ")
    if (dash > 0 && artistKey(name.substring(0, dash)).let { it == who || it.startsWith(who) }) name = name.substring(dash + 3)
    name = name.replace(brackets) { if (noise.containsMatchIn(it.value) && !changes.containsMatchIn(it.value)) " " else it.value }
        .replace(featuring, "")
    val tail = name.lastIndexOf(" - ")
    if (tail > 0 && name.substring(tail).let { noise.containsMatchIn(it) && !changes.containsMatchIn(it) }) name = name.substring(0, tail)
    return who + "|" + name.replace(separators, "").ifEmpty { plain(title).trim() }
}

val Track.key: String get() = songKey(title, artist)

fun blockedTrackKey(track: Track) = "t:" + track.key
fun blockedArtistKey(artist: String) = "a:" + artistKey(artist)

fun Track.isBlocked(blocked: Set<String>): Boolean {
    if (blocked.isEmpty()) return false
    if (blockedTrackKey(this) in blocked || blockedArtistKey(artist) in blocked) return true
    return artist.split(',', '&').any { it.isNotBlank() && blockedArtistKey(it) in blocked }
}

private val dash = Regex("\\s+[-–—]\\s+")
private val guests = Regex("(?i)\\s*[,&]\\s*|\\s(feat|ft|featuring)\\b")
private val clipWords = Regex("\\b(video|clip|mv|visuali[sz]er|lyrics?|paroles)\\b")

/** Dans un mix, une version audio porte un titre nu ; un clip s'appelle « Artiste - Titre » ou « Titre (Official Video) ». */
fun Track.looksLikeClip() = dash.containsMatchIn(title) || clipWords.containsMatchIn(plain(title))

/** Lieux et formats qui désignent à coup sûr un enregistrement public. */
private val stage = Regex(
    "\\b(festival|concert|unplugged|tomorrowland|coachella|glastonbury|lollapalooza|hellfest|woodstock|boiler room|tiny desk|" +
        "dj set|live set|full set|en public|en live|world tour|tournee|tour (19|20)\\d\\d)\\b"
)
/** « live » seul est ambigu (« Live Forever », « Long Live ») : il compte entre parenthèses, après un tiret ou suivi d'un lieu. */
private val liveMention = Regex(
    "[(\\[][^)\\]]*\\blive\\b[^)\\]]*[)\\]]|\\s[-–—|]\\s*live\\b|" +
        "\\blive\\s+(at|in|from|on|a|au|aux|en|@|session|sessions|version|performance|show|(19|20)\\d\\d)(\\s|$)"
)
private val liveQuery = Regex("\\b(live|lives|concert|concerts|festival|unplugged|session|sessions|set|tour|tournee|public)\\b")

/** Enregistrement public (concert, festival, session), d'après son intitulé et son auteur. */
fun looksLive(title: String, author: String = ""): Boolean {
    val name = plain(title)
    return liveMention.containsMatchIn(name) || stage.containsMatchIn(name) || stage.containsMatchIn(plain(author))
}

fun Track.isLive() = looksLive(title, artist)

/** Vrai si la recherche [query] demande elle-même un concert, un festival ou une session. */
fun wantsLive(query: String) = plain(query).let { liveQuery.containsMatchIn(it) || stage.containsMatchIn(it) }

/** Lectures possibles d'un clip, en couples artiste-titre : la chaîne n'est pas toujours celle de l'artiste. */
private fun Track.readings(): List<Pair<String, String>> {
    val parts = title.split(dash, limit = 2)
    if (parts.size < 2) return listOf(artist to title)
    return listOf(artist to parts.joinToString(" - "), parts[0] to parts[1], parts[0].split(guests).first() to parts[1])
}

/** Recherche à faire pour trouver la version audio d'un clip. */
fun Track.audioQuery(): String {
    val parts = title.split(dash, limit = 2)
    val name = parts.last().replace(brackets) { if (noise.containsMatchIn(plain(it.value))) " " else it.value }
    return "${if (parts.size == 2) parts[0] else artistName(artist)} $name".replace(spaces, " ").trim()
}

/**
 * Version audio de ce clip parmi [songs] : même artiste, même titre, durée voisine. Un clip peut avoir une longue
 * introduction, d'où plus de marge dans ce sens. Un remix ou un live garde sa clé, donc n'est pas confondu.
 */
fun Track.audioVersionIn(songs: List<Track>): Track? {
    if (duration == 0 || songs.any { it.id == id }) return null // durée inconnue, ou déjà une version audio
    val keys = readings().mapTo(HashSet()) { (who, name) -> songKey(name, who) }
    return songs.filter { it.key in keys && it.duration > 0 && duration - it.duration in -20..60 }
        .minByOrNull { kotlin.math.abs(it.duration - duration) }
}

private fun SongRef.artists() = listOf(artist) + artist.split(artistSeparators).filter { it.isNotBlank() }

/** Recherche à faire pour un titre venu d'un autre service. */
fun SongRef.searchText() = "${artists().getOrElse(1) { "" }} ${title.replace(brackets) { if (noise.containsMatchIn(plain(it.value))) " " else it.value }}"
    .replace(spaces, " ").trim()

/** Titre réduit à l'essentiel, ou null si une mention le distingue (remix, live…). */
private fun bareKey(title: String, artist: String): String? =
    if (changes.containsMatchIn(plain(title))) null else songKey(title.replace(brackets, " ").split(dash).first(), artist)

/**
 * Ce titre parmi [songs] : même artiste et même titre, la durée départageant les versions. À défaut, on accepte un titre
 * sans ses mentions entre parenthèses (« From the Film… ») si la durée est presque identique.
 */
fun SongRef.matchIn(songs: List<Track>): Track? {
    fun gap(t: Track) = if (duration == 0 || t.duration == 0) 0 else kotlin.math.abs(t.duration - duration)
    val keys = artists().mapTo(HashSet()) { songKey(title, it) }
    songs.filter { it.key in keys && gap(it) <= 60 }.minByOrNull(::gap)?.let { return it }
    if (duration == 0) return null
    val bare = artists().mapNotNullTo(HashSet()) { bareKey(title, it) }
    return songs.filter { it.duration > 0 && gap(it) <= 4 && bareKey(it.title, it.artist) in bare }.minByOrNull(::gap)
}

/** Mots d'une recherche dans la bibliothèque, sans accents ni majuscules. */
fun searchWords(query: String) = plain(query).split(separators).filter { it.isNotEmpty() }

/** Vrai si tous les mots figurent dans [text], même en partie. */
fun matches(text: String, words: List<String>): Boolean = plain(text).let { t -> words.all { it in t } }

fun Track.matches(words: List<String>) = matches("$title $artist", words)

enum class TrackSort(val label: String) { Default("Ordre d'origine"), Title("Titre"), Artist("Artiste"), Duration("Durée") }

fun List<Track>.sortedBy(sort: TrackSort): List<Track> = when (sort) {
    TrackSort.Default -> this
    // Les clés sont calculées une fois par titre, et non à chaque comparaison du tri.
    TrackSort.Title -> map { plain(it.title) to it }.sortedBy { it.first }.map { it.second }
    TrackSort.Artist -> map { Triple(plain(it.artist), plain(it.title), it) }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
    TrackSort.Duration -> sortedBy { it.duration }
}
