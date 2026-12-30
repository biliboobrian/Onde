package app.onde.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tracks")
data class Track(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    /** Durée en secondes, 0 si inconnue. */
    val duration: Int,
    val cover: String,
    val likedAt: Long = 0,
    val offline: Boolean = false,
    val playedAt: Long = 0,
    val plays: Int = 0,
    /** Volume perçu en LUFS, mesuré une fois le titre en cache. */
    val loudness: Float? = null,
)

/** Fournisseurs que l'utilisateur a activés. */
interface Providers {
    val youtube: Boolean
    val soundcloud: Boolean
    val audiomack: Boolean
    val bandcamp: Boolean
    val hearthis: Boolean
}

/** Un identifiant de titre lisible : les 11 caractères d'une vidéo YouTube, « sc:artiste:titre » pour SoundCloud, « bc:artiste:titre » pour Bandcamp, « ha:artiste:titre » pour hearthis.at, ou « am:numéro:artiste:titre » pour Audiomack. */
fun isTrackId(id: String) =
    Regex("[\\w-]{11}").matches(id) || Regex("(sc|bc|ha):[^:\\s]+:[^:\\s]+").matches(id) || Regex("am:\\d+:[^:\\s]+:[^:\\s]+").matches(id)
