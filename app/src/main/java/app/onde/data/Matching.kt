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

private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(accents, "")

/** « Caro Emerald », « caroemerald » et « CaroEmeraldVEVO » donnent la même clé. */
fun artistKey(artist: String) = plain(artist).removeSuffix(" - topic").replace(separators, "").removeSuffix("vevo")
    .let { key -> key.removeSuffix("official").ifEmpty { key } }

/** Nom d'artiste lisible à partir d'un nom de chaîne : « CaravanPalaceVEVO » devient « Caravan Palace ». */
fun artistName(channel: String): String {
    val name = channel.trim().replace(Regex("\\s*(VEVO|Official|Officiel)$"), "").ifEmpty { return channel }
    // Les vrais noms en un mot (« OutKast », « deadmau5 ») ne sont pas touchés : seulement les chaînes nettoyées ou à longs mots collés.
    val glued = ' ' !in name && (name != channel.trim() || Regex("^(\\p{Lu}\\p{Ll}{4,}){2,}$").matches(name))
    return if (glued) name.replace(Regex("(?<=\\p{Ll})(?=\\p{Lu})"), " ") else name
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
