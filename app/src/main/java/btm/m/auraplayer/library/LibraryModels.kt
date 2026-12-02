package btm.m.auraplayer.library

import androidx.media3.common.MediaItem
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.catalog.trackRef
import btm.m.auraplayer.catalog.validIsrc
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.sources.LxQuality
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal enum class FavoriteTarget { PERSONAL, OFFICIAL, BOTH }

internal data class LibraryTrack(
    val ref: TrackRef,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val albumId: Long = 0,
    val artistId: Long = 0,
    val duration: Long = 0,
    val artwork: String = "",
    val qqSongId: Long? = null,
    val qqMediaMid: String = "",
    val qqAlbumMid: String = "",
    val qqArtistMid: String = "",
    val nativeSongId: String = "",
    val isrc: String = "",
    val recordingVersion: String = "",
    val kugouQualityHashes: Map<LxQuality, String> = emptyMap(),
) {
    val key: String get() = ref.libraryKey()

    fun song(): Song? {
        val (platform, id) = ref
        val uri = when (platform) {
            MusicPlatform.LOCAL -> id.takeIf { it.startsWith("content://media/") } ?: return null
            MusicPlatform.NETEASE -> "aura://netease/" + (id.toLongOrNull()?.takeIf { it > 0 } ?: return null)
            MusicPlatform.QQ -> "aura://qqmusic/" + (id.takeIf { mediaId(it).isNotBlank() && it.any(Char::isLetter) } ?: return null)
            else -> return null
        }
        val songId = if (platform == MusicPlatform.QQ) qqSongId ?: (id.hashCode().toLong() and 0x7fff_ffffL)
        else id.toLongOrNull() ?: id.substringAfterLast('/').toLongOrNull() ?: 0L
        return Song(songId, title, artist, album, albumId, artistId, duration, uri, artwork,
            cloud = platform != MusicPlatform.LOCAL, provider = if (platform == MusicPlatform.QQ) PROVIDER_QQ else "",
            qqTrackId = qqSongId, qqMediaMid = qqMediaMid, qqAlbumMid = qqAlbumMid, qqArtistMid = qqArtistMid,
            isrc = isrc, recordingVersion = recordingVersion)
    }

    fun sameLocalMedia(song: Song): Boolean = song.title.trim().equals(title.trim(), ignoreCase = true) &&
        (artist.isBlank() || song.artist.isBlank() || song.artist.trim().equals(artist.trim(), ignoreCase = true)) &&
        (duration == 0L || song.duration == 0L || kotlin.math.abs(duration - song.duration) <= 2_000)

    fun toJson(): JSONObject = JSONObject().put("platform", ref.platform.lxId).put("id", ref.id)
        .put("title", title).put("artist", artist).put("album", album)
        .put("albumId", albumId).put("artistId", artistId).put("duration", duration)
        .put("artwork", artwork).put("qqSongId", qqSongId).put("qqMediaMid", qqMediaMid).put("qqAlbumMid", qqAlbumMid)
        .put("qqArtistMid", qqArtistMid).put("nativeSongId", nativeSongId)
        .put("isrc", isrc).put("recordingVersion", recordingVersion)
        .apply {
            if (kugouQualityHashes.isNotEmpty()) {
                put("kugouQualityHashes", JSONObject(kugouQualityHashes.mapKeys { it.key.code }))
            }
        }

    companion object {
        fun from(song: Song): LibraryTrack? {
            val ref = song.trackRef() ?: return null
            val sanitized = safeTrackRef(ref.platform, ref.id) ?: return null
            return LibraryTrack(sanitized, song.title.take(400), song.artist.take(400), song.album.take(400),
                song.albumId, song.artistId, song.duration, publicArtwork(song.artwork),
                song.qqTrackId, mediaId(song.qqMediaMid), mediaId(song.qqAlbumMid), mediaId(song.qqArtistMid),
                isrc = validIsrc(song.isrc), recordingVersion = song.recordingVersion.take(100))
        }

        fun from(item: MediaItem): LibraryTrack? {
            val uri = item.localConfiguration?.uri ?: return null
            val metadata = item.mediaMetadata
            return from(Song(
                id = item.mediaId.substringAfterLast(':').toLongOrNull() ?: 0L,
                title = metadata.title?.toString().orEmpty(),
                artist = metadata.artist?.toString().orEmpty(),
                album = metadata.albumTitle?.toString().orEmpty(),
                albumId = metadata.extras?.getLong("albumId") ?: 0L,
                artistId = metadata.extras?.getLong("artistId") ?: 0L,
                duration = metadata.durationMs ?: 0L,
                uri = uri.toString(),
                artwork = metadata.artworkUri?.toString().orEmpty(),
                cloud = uri.scheme == "aura",
                provider = if (uri.host == "qqmusic") PROVIDER_QQ else "",
                qqTrackId = uri.takeIf { it.scheme == "aura" }?.getQueryParameter("lxQqSongId")?.toLongOrNull(),
                qqMediaMid = uri.takeIf { it.scheme == "aura" }?.getQueryParameter("lxMediaMid").orEmpty(),
                qqAlbumMid = uri.takeIf { it.scheme == "aura" }?.getQueryParameter("lxAlbumMid").orEmpty(),
                qqArtistMid = uri.takeIf { it.scheme == "aura" }?.getQueryParameter("ohmyArtistMid").orEmpty(),
                isrc = uri.takeIf { it.scheme == "aura" }?.getQueryParameter("ohmyIsrc").orEmpty(),
                recordingVersion = uri.takeIf { it.scheme == "aura" }?.getQueryParameter("ohmyVersion").orEmpty(),
            ))
        }

        fun decode(json: JSONObject): LibraryTrack {
            val platform = MusicPlatform.fromLxId(json.getString("platform")) ?: error("Unsupported track platform")
            val ref = safeTrackRef(platform, json.getString("id")) ?: error("Invalid track ID")
            val hashes = json.optJSONObject("kugouQualityHashes")?.takeIf { platform == MusicPlatform.KUGOU }
            return LibraryTrack(ref, json.getString("title").take(400), json.optString("artist").take(400),
                json.optString("album").take(400), json.optLong("albumId"), json.optLong("artistId"),
                json.optLong("duration").coerceAtLeast(0), publicArtwork(json.optString("artwork")),
                json.optLong("qqSongId").takeIf { it > 0 }, mediaId(json.optString("qqMediaMid")),
                mediaId(json.optString("qqAlbumMid")), mediaId(json.optString("qqArtistMid")),
                json.optString("nativeSongId").takeIf { platform != MusicPlatform.LOCAL }
                    ?.let { safeTrackRef(platform, it)?.id }.orEmpty(),
                validIsrc(json.optString("isrc")), json.optString("recordingVersion").take(100),
                hashes?.let { entries ->
                    LxQuality.entries.mapNotNull { quality ->
                        validKugouHash(entries.optString(quality.code))?.let { quality to it }
                    }.toMap()
                }.orEmpty())
        }
    }
}

internal fun TrackRef.libraryKey(): String = platform.lxId + ":" + id

private val kugouHashPattern = Regex("[a-fA-F0-9]{32}")
internal fun validKugouHash(value: String): String? = value.takeIf(kugouHashPattern::matches)

internal fun safeTrackRef(platform: MusicPlatform, id: String): TrackRef? {
    val valid = when (platform) {
        MusicPlatform.LOCAL -> id.substringBefore('?').substringBefore('#').takeIf {
            it.matches(Regex("lx-unavailable-[a-f0-9]{64}")) ||
                (it.length <= 2048 && it.startsWith("content://") && it.substringAfter("content://").contains('/'))
        }
        else -> id.takeIf { it.length in 1..256 && it.all { ch -> ch.isLetterOrDigit() || ch in "_-." } }
    }
    return valid?.takeIf(String::isNotBlank)?.let { TrackRef(platform, it) }
}

private val artworkDomains = setOf("music.126.net", "music.163.com", "y.qq.com", "qqmusic.qq.com",
    "kugou.com", "kuwo.cn", "migu.cn", "migu.com", "139.com")

internal fun publicArtwork(value: String): String = runCatching {
    val parsed = URI.create(value)
    val host = parsed.host?.lowercase().orEmpty()
    val official = artworkDomains.any { host == it || host.endsWith("." + it) }
    if (parsed.scheme !in setOf("https", "http") || !official || parsed.userInfo != null || parsed.port !in setOf(-1, 443)) ""
    else URI("https", null, host, -1, parsed.path, null, null).toString().take(2048)
}.getOrDefault("")

internal data class PersonalPlaylist(val id: String, val name: String, val tracks: List<LibraryTrack>)
internal data class LibraryPlay(val track: LibraryTrack, val lastPlayed: Long, val count: Int)
internal data class LibraryBookmark(val type: String, val platform: String, val id: String, val name: String) {
    val key: String get() = type + ":" + platform + ":" + id

    fun toJson(): JSONObject = JSONObject().put("type", type).put("platform", platform).put("id", id).put("name", name)
}

internal data class PersonalLibrarySnapshot(
    val favorites: List<LibraryTrack> = emptyList(),
    val playlists: List<PersonalPlaylist> = emptyList(),
    val history: List<LibraryPlay> = emptyList(),
    val bookmarks: List<LibraryBookmark> = emptyList(),
)

internal object LibraryBackupCodec {
    const val FORMAT = "ohmymusic-library"
    const val LIMIT = 24 * 1024 * 1024

    fun encode(snapshot: PersonalLibrarySnapshot): ByteArray = JSONObject().put("format", FORMAT).put("version", 1)
        .put("favorites", trackJson(snapshot.favorites))
        .put("playlists", JSONArray(snapshot.playlists.map {
            JSONObject().put("id", it.id).put("name", it.name).put("tracks", trackJson(it.tracks))
        })).put("history", JSONArray(snapshot.history.map {
            JSONObject().put("track", it.track.toJson()).put("lastPlayed", it.lastPlayed).put("count", it.count)
        })).put("bookmarks", JSONArray(snapshot.bookmarks.map(LibraryBookmark::toJson)))
        .toString().toByteArray(Charsets.UTF_8).also { require(it.size <= LIMIT) { "Library backup exceeds the size limit" } }

    fun decode(bytes: ByteArray): PersonalLibrarySnapshot {
        require(bytes.size <= LIMIT) { "Library backup exceeds the size limit" }
        return decode(JSONObject(bytes.toString(Charsets.UTF_8)))
    }

    fun decode(root: JSONObject): PersonalLibrarySnapshot {
        require(root.optString("format") == FORMAT && root.optInt("version") == 1) { "Unsupported library backup format" }
        return PersonalLibrarySnapshot(
            favorites = objects(root.optJSONArray("favorites")).map(LibraryTrack::decode).distinctBy(LibraryTrack::key),
            playlists = objects(root.optJSONArray("playlists")).map { item ->
                val id = item.getString("id")
                require(id.length in 1..128)
                val name = item.getString("name").trim().take(100)
                require(name.isNotBlank())
                PersonalPlaylist(id, name,
                    objects(item.getJSONArray("tracks")).map(LibraryTrack::decode).distinctBy(LibraryTrack::key))
            }.distinctBy(PersonalPlaylist::id),
            history = objects(root.optJSONArray("history")).map {
                LibraryPlay(LibraryTrack.decode(it.getJSONObject("track")), it.getLong("lastPlayed").coerceAtLeast(0),
                    it.getInt("count").coerceAtLeast(1))
            }.distinctBy { it.track.key },
            bookmarks = objects(root.optJSONArray("bookmarks")).map {
                LibraryBookmark(it.getString("type").take(24), it.getString("platform").take(24),
                    it.getString("id").take(256), it.getString("name").take(400))
            }.distinctBy(LibraryBookmark::key),
        )
    }

    private fun trackJson(tracks: List<LibraryTrack>) = JSONArray(tracks.map(LibraryTrack::toJson))
    private fun objects(list: JSONArray?): List<JSONObject> {
        if (list == null) return emptyList()
        require(list.length() <= 40_000) { "Too many library entries" }
        return (0 until list.length()).map(list::getJSONObject)
    }
}
