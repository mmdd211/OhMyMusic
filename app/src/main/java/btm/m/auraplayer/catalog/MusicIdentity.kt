package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

enum class MusicPlatform(val lxId: String) {
    NETEASE("wy"), QQ("tx"), KUGOU("kg"), KUWO("kw"), MIGU("mg"), LOCAL("local");

    companion object {
        fun fromLxId(id: String): MusicPlatform? = entries.firstOrNull { it.lxId == id }
    }
}

data class TrackRef(val platform: MusicPlatform, val id: String) {
    init {
        require(id.isNotBlank())
    }
}

fun Song.trackRef(): TrackRef? {
    if (!cloud) return uri.takeIf { it.isNotBlank() }?.let { TrackRef(MusicPlatform.LOCAL, it) }
    val path = uri.substringBefore('?')
    val provider = when {
        path.startsWith("aura://netease/") -> MusicPlatform.NETEASE
        path.startsWith("aura://qqmusic/") -> MusicPlatform.QQ
        path.startsWith("aura://kg/") -> MusicPlatform.KUGOU
        path.startsWith("aura://kw/") -> MusicPlatform.KUWO
        path.startsWith("aura://mg/") -> MusicPlatform.MIGU
        else -> return null
    }
    return path.substringAfterLast('/').takeIf { it.isNotBlank() }?.let { TrackRef(provider, it) }
}

data class Recording(
    val ref: TrackRef,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val isrc: String = "",
    val version: String = "",
)

fun Song.recording(): Recording? =
    trackRef()?.let { Recording(it, title, artist, album, duration) }

internal enum class RecordingMatch { HIGH, REVIEW, NONE }

internal fun compareRecordings(original: Recording, candidate: Recording): RecordingMatch {
    if (original.ref == candidate.ref) return RecordingMatch.HIGH
    val title = canonical(original.title)
    val artists = artists(original.artist)
    if (title.isEmpty() || title != canonical(candidate.title) ||
        artists.isEmpty() || artists != artists(candidate.artist)
    ) return RecordingMatch.NONE

    val originalVersion = versionOf(original)
    val candidateVersion = versionOf(candidate)
    if (originalVersion != candidateVersion) return RecordingMatch.NONE
    val originalIsrc = canonical(original.isrc).replace("-", "")
    val candidateIsrc = canonical(candidate.isrc).replace("-", "")
    if (originalIsrc.isNotEmpty() && candidateIsrc.isNotEmpty() && originalIsrc != candidateIsrc) {
        return RecordingMatch.NONE
    }

    val delta = if (original.durationMs > 0 && candidate.durationMs > 0) {
        abs(original.durationMs - candidate.durationMs)
    } else null
    if (delta != null && delta > 8_000) return RecordingMatch.NONE
    val album = canonical(original.album)
    return if (album.isNotEmpty() && album == canonical(candidate.album) && delta != null && delta <= 2_000) {
        RecordingMatch.HIGH
    } else RecordingMatch.REVIEW
}

private fun canonical(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .trim()
        .replace(Regex("\\s+"), " ")

private fun artists(value: String): Set<String> =
    value.split(Regex("\\s*(?:/|、|[&|])\\s*"))
        .map(::canonical)
        .filter(String::isNotEmpty)
        .toSet()

private val versionMarkers = Regex(
    "(?i)\\b(?:live|remix|cover|acoustic|instrumental|demo|remaster(?:ed)?)\\b|现场|演唱会|翻唱|混音|伴奏|纯音乐|试听|重制",
)

private fun versionOf(recording: Recording): Set<String> =
    versionMarkers.findAll(canonical(recording.title + " " + recording.album + " " + recording.version))
        .map { it.value }
        .toSet() + listOfNotNull(canonical(recording.version).ifBlank { null })
