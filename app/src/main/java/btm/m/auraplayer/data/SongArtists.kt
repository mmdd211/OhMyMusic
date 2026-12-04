package btm.m.auraplayer.data

import org.json.JSONArray
import org.json.JSONObject

data class SongArtist(val id: Long, val name: String, val artwork: String = "", val aliases: List<String> = emptyList())

internal fun JSONObject.artistAliases(): List<String> {
    val array = optJSONArray("alias") ?: optJSONArray("alia") ?: return emptyList()
    return (0 until array.length().coerceAtMost(6)).map { array.optString(it, "").take(80) }
        .filter(String::isNotBlank)
}

/** Keep credits separate from the display string, which may contain slashes in artist names. */
fun Song.creditedArtists(): List<SongArtist> = artists.ifEmpty {
    val names = artist.split(Regex("\\s+/\\s+|\\s*[;；、]\\s*")).map(String::trim).filter(String::isNotBlank)
    names.map { name -> SongArtist(if (names.size == 1) artistId else 0, name) }
}

fun encodeSongArtists(artists: List<SongArtist>): String = JSONArray().apply {
    artists.forEach { artist ->
        val entry = JSONObject().put("id", artist.id).put("name", artist.name).put("artwork", artist.artwork)
        if (artist.aliases.isNotEmpty()) entry.put("alias", JSONArray(artist.aliases))
        put(entry)
    }
}.toString()

fun decodeSongArtists(raw: String?): List<SongArtist> = runCatching {
    val array = JSONArray(raw ?: "[]")
    List(array.length()) { index -> array.getJSONObject(index).let {
        SongArtist(it.optLong("id"), it.optString("name"), it.optString("artwork"), it.artistAliases())
    } }.filter { it.name.isNotBlank() }
}.getOrDefault(emptyList())
