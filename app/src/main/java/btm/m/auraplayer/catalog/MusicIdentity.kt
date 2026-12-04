package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.SongArtist
import btm.m.auraplayer.data.creditedArtists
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
    val credits: List<SongArtist> = emptyList(),
)

fun Song.recording(): Recording? =
    trackRef()?.let { Recording(it, title, artist, album, duration, isrc, recordingVersion, creditedArtists()) }

internal enum class RecordingMatch { HIGH, REVIEW, NONE }

internal data class RecordingScore(val confidence: RecordingMatch, val points: Int = 0)

internal fun compareRecordings(original: Recording, candidate: Recording): RecordingMatch =
    scoreRecording(original, candidate).confidence

internal fun scoreRecording(original: Recording, candidate: Recording): RecordingScore {
    if (original.ref == candidate.ref) return RecordingScore(RecordingMatch.HIGH, 100)
    val rejected = RecordingScore(RecordingMatch.NONE)
    val originalIsrc = validIsrc(original.isrc)
    val candidateIsrc = validIsrc(candidate.isrc)
    if (originalIsrc.isNotEmpty() && candidateIsrc.isNotEmpty() && originalIsrc != candidateIsrc) return rejected
    if (versionTags(original) != versionTags(candidate)) return rejected
    val originalEdition = edition(original.version)
    val candidateEdition = edition(candidate.version)
    if (originalEdition.isNotEmpty() && candidateEdition.isNotEmpty() && originalEdition != candidateEdition) return rejected

    val delta = if (original.durationMs > 0 && candidate.durationMs > 0) {
        abs(original.durationMs - candidate.durationMs)
    } else null
    if (delta != null && delta > 8_000) return rejected

    val title = normalizedName(original.title)
    val otherTitle = normalizedName(candidate.title)
    if (title.isEmpty() || otherTitle.isEmpty()) return rejected
    val exactTitle = title == otherTitle
    if (!exactTitle && (minOf(title.length, otherTitle.length) < 4 ||
            !(title.contains(otherTitle) || otherTitle.contains(title)))
    ) return rejected

    val artist = artistEvidence(original, candidate)
    if (artist == 0) return rejected
    val album = normalizedName(original.album)
    val sameAlbum = album.isNotEmpty() && album == normalizedName(candidate.album)
    val sameIsrc = originalIsrc.isNotEmpty() && originalIsrc == candidateIsrc
    val durationPoints = when {
        delta == null -> 0
        delta <= 3_000 -> 15
        delta <= 5_000 -> 10
        else -> 5
    }
    val points = (if (exactTitle) 40 else 25) + artist + durationPoints +
        (if (sameAlbum) 15 else 0) + (if (sameIsrc) 20 else 0)
    val automatic = exactTitle && artist >= 20 && delta != null && delta <= 5_000 &&
        (sameAlbum || sameIsrc) && originalEdition == candidateEdition && points >= 90
    return when {
        automatic -> RecordingScore(RecordingMatch.HIGH, points)
        points >= 60 -> RecordingScore(RecordingMatch.REVIEW, points)
        else -> rejected
    }
}

private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")

internal fun validIsrc(value: String): String =
    value.trim().replace("-", "").uppercase(Locale.ROOT).takeIf(isrcPattern::matches).orEmpty()

private val separators = Regex("[\\p{P}\\p{Z}\\s]+")

private fun normalizedName(value: String): String =
    separators.replace(Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT), "")

private fun Recording.artists(): List<Set<String>> = credits.ifEmpty {
    artist.split(Regex("\\s+/\\s+|[、;&；|,，]")).map { SongArtist(0, it) }
}.mapNotNull { credit ->
    (listOf(credit.name) + credit.aliases).map(::normalizedName).filter(String::isNotEmpty)
        .toSet().takeIf(Set<String>::isNotEmpty)
}.distinct()

private fun artistEvidence(original: Recording, candidate: Recording): Int {
    val left = original.artists()
    val right = candidate.artists()
    if (left.isEmpty() || right.isEmpty()) return 0
    fun subset(shorter: List<Set<String>>, longer: List<Set<String>>): Boolean {
        val remaining = longer.toMutableList()
        for (name in shorter.sortedBy(Set<String>::size)) {
            val exact = remaining.indexOf(name)
            val index = if (exact >= 0) exact else remaining.indices.singleOrNull { at ->
                remaining[at].any(name::contains)
            } ?: return false
            remaining.removeAt(index)
        }
        return true
    }
    return when {
        left.size == right.size && subset(left, right) -> 30
        left.first().any(right.first()::contains) && (subset(left, right) || subset(right, left)) -> 20
        left.any { a -> right.any { b -> a.any(b::contains) } } -> 15
        else -> 0
    }
}

private val versions = mapOf(
    "live" to "live|concert|现场|演唱会",
    "remix" to "remix|混音",
    "cover" to "cover|翻唱",
    "acoustic" to "acoustic|unplugged|不插电",
    "instrumental" to "instrumental|karaoke|伴奏|纯音乐|卡拉ok",
    "demo" to "demo|样带",
    "remaster" to "remaster(?:ed)?|重制|重新母带",
    "edit" to "radio edit|extended|电台版|加长版",
    "excerpt" to "preview|excerpt|试听|片段",
).mapValues { (_, pattern) -> Regex("(?i)(?<![A-Za-z])(?:$pattern)(?![A-Za-z])") }

private fun versionTags(recording: Recording): Set<String> {
    val text = Normalizer.normalize(listOf(recording.title, recording.album, recording.version).joinToString(" "), Normalizer.Form.NFKC)
    return versions.filterValues { it.containsMatchIn(text) }.keys
}

private fun edition(value: String): String {
    val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    val stripped = versions.values.fold(normalized) { text, marker -> marker.replace(text, "") }
    return normalizedName(stripped.replace("version", "").replace("版", ""))
}

internal fun Recording.alternateQueries(): List<String> {
    val primary = credits.firstOrNull()
    val artistName = primary?.name ?: artist.substringBefore('/').substringBefore('、').trim()
    val first = "$title $artistName".trim().take(140)
    val alternateName = primary?.aliases?.firstOrNull { normalizedName(it) != normalizedName(artistName) } ?: artistName
    val terms = separators.replace(Normalizer.normalize(title, Normalizer.Form.NFKC), " ").trim()
    val second = "$terms $alternateName".trim().take(140)
    return listOf(first, if (second == first) terms.take(140) else second).filter(String::isNotBlank).distinct()
}
