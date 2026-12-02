package btm.m.auraplayer.library

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.validIsrc
import btm.m.auraplayer.sources.LxQuality
import btm.m.auraplayer.sources.readLimited
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

internal data class LibraryImportPreview(
    val snapshot: PersonalLibrarySnapshot,
    val format: String = LibraryBackupCodec.FORMAT,
    val skipped: Int = 0,
    val metadataOnly: Int = 0,
)

internal object LibraryImportCodec {
    fun decode(bytes: ByteArray): LibraryImportPreview {
        require(bytes.size <= LibraryBackupCodec.LIMIT) { "Library backup exceeds the size limit" }
        val jsonBytes = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readLimited(LibraryBackupCodec.LIMIT) }
        } else bytes
        val root = JSONObject(jsonBytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
        if (root.optString("format") == LibraryBackupCodec.FORMAT) {
            val snapshot = LibraryBackupCodec.decode(root)
            return LibraryImportPreview(snapshot)
        }
        return lxLists(root)
    }

    private fun lxLists(root: JSONObject): LibraryImportPreview {
        val format = root.optString("type")
        val lists = when (format) {
            "playList_v2", "playList" -> root.getJSONArray("data")
            "playListPart_v2", "playListPart", "defautlList" -> JSONArray().put(root.getJSONObject("data"))
            "allData_v2", "allData" -> root.optJSONArray("playList")
                ?: JSONArray().put(root.getJSONObject("defaultList"))
            else -> error("Unrecognized music backup")
        }
        require(lists.length() <= 10_000) { "Too many playlists" }
        val playlists = mutableListOf<PersonalPlaylist>()
        val favorites = mutableListOf<LibraryTrack>()
        var skipped = 0
        var parsed = 0
        for (index in 0 until lists.length()) {
            val list = lists.optJSONObject(index)
            val songs = list?.optJSONArray("list")
            if (list == null || songs == null) {
                skipped++
                continue
            }
            val id = list.optString("id")
            val name = list.optString("name").trim().take(100).ifBlank {
                when (id) {
                    "love" -> "洛雪收藏"
                    "default" -> "洛雪试听列表"
                    else -> "洛雪歌单 ${index + 1}"
                }
            }
            parsed += songs.length()
            require(parsed <= 40_000) { "Too many LX tracks" }
            val mapped = (0 until songs.length()).mapNotNull { i ->
                val track = songs.optJSONObject(i)?.let(::lxTrack)
                if (track == null) skipped++
                track
            }.distinctBy(LibraryTrack::key)
            if (id == "love") favorites += mapped
            else {
                val stable = "lx-" + libraryDigest(id.ifBlank { "$name|$index|" + mapped.joinToString("|", transform = LibraryTrack::key) })
                playlists += PersonalPlaylist(stable, name, mapped)
            }
        }
        val snapshot = PersonalLibrarySnapshot(favorites.distinctBy(LibraryTrack::key), playlists.distinctBy(PersonalPlaylist::id))
        val entries = snapshot.favorites + snapshot.playlists.flatMap(PersonalPlaylist::tracks)
        return LibraryImportPreview(snapshot, format, skipped, entries.count { it.song() == null })
    }

    private fun lxTrack(raw: JSONObject): LibraryTrack? {
        val platform = MusicPlatform.fromLxId(raw.optString("source")) ?: return null
        val meta = raw.optJSONObject("meta")
        val originId = meta.text("songId").ifBlank { raw.text("songmid") }
        val key = when (platform) {
            MusicPlatform.LOCAL -> {
                val path = meta.text("filePath").ifBlank { raw.text("filePath").ifBlank { originId } }
                if (path.isBlank()) return null
                "lx-unavailable-" + libraryDigest(path)
            }
            MusicPlatform.QQ -> originId.ifBlank { raw.text("id").removePrefix("tx_") }
            MusicPlatform.KUGOU -> meta.text("hash").ifBlank { raw.text("hash") }.ifBlank { originId }
            MusicPlatform.MIGU -> meta.text("copyrightId").ifBlank { raw.text("copyrightId") }.ifBlank { originId }
            else -> originId.ifBlank { raw.text("id").removePrefix(platform.lxId + "_") }
        }
        val ref = safeTrackRef(platform, key) ?: return null
        val title = raw.optString("name").trim().take(400).takeIf(String::isNotBlank) ?: return null
        val nativeSongId = if (platform == MusicPlatform.MIGU) raw.text("songmid").ifBlank { originId } else originId
        return LibraryTrack(
            ref = ref,
            title = title,
            artist = raw.optString("singer").take(400),
            album = meta.text("albumName").ifBlank { raw.text("albumName") }.take(400),
            albumId = meta.text("albumId").ifBlank { raw.text("albumId") }.toLongOrNull() ?: 0,
            duration = lxDuration(raw.optString("interval")),
            artwork = publicArtwork(meta.text("picUrl").ifBlank { raw.text("img") }),
            qqSongId = if (platform == MusicPlatform.QQ) meta.text("id").ifBlank { raw.text("songId") }.toLongOrNull() else null,
            qqMediaMid = if (platform == MusicPlatform.QQ) mediaId(meta.text("strMediaMid").ifBlank { raw.text("strMediaMid") }) else "",
            qqAlbumMid = if (platform == MusicPlatform.QQ) mediaId(meta.text("albumMid").ifBlank { raw.text("albumMid") }) else "",
            nativeSongId = nativeSongId.takeUnless { platform == MusicPlatform.LOCAL || it == ref.id }
                ?.let { safeTrackRef(platform, it)?.id }.orEmpty(),
            isrc = validIsrc(meta.text("isrc").ifBlank { raw.text("isrc") }),
            recordingVersion = meta.text("versionName").ifBlank { raw.text("versionName") }.take(100),
            kugouQualityHashes = if (platform == MusicPlatform.KUGOU) kugouQualityHashes(meta, raw) else emptyMap(),
        )
    }

    private fun kugouQualityHashes(meta: JSONObject?, raw: JSONObject): Map<LxQuality, String> {
        val keyed = listOfNotNull(meta?.optJSONObject("_qualitys"), raw.optJSONObject("_types"))
        val rows = meta?.optJSONArray("qualitys") ?: raw.optJSONArray("types") ?: JSONArray()
        val entries = (0 until rows.length()).mapNotNull(rows::optJSONObject).associateBy { it.optString("type") }
        return LxQuality.entries.mapNotNull { quality ->
            val hash = (keyed.map { it.optJSONObject(quality.code) } + entries[quality.code])
                .firstNotNullOfOrNull { validKugouHash(it.text("hash")) }
            hash?.let { quality to it }
        }.toMap()
    }

    private fun lxDuration(value: String): Long {
        val parts = value.trim().split(':')
        if (parts.size !in 2..3) return 0
        val numbers = parts.map { it.toLongOrNull()?.takeIf { n -> n in 0..999 } ?: return 0 }
        if (numbers.drop(1).any { it >= 60 }) return 0
        return numbers.fold(0L) { total, part -> total * 60 + part } * 1000L
    }

    private fun JSONObject?.text(key: String): String = this?.optString(key)?.takeUnless { it == "null" }?.trim().orEmpty()
}

internal fun libraryDigest(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

private val mediaIdPattern = Regex("[A-Za-z0-9]{1,64}")

internal fun mediaId(value: String): String = value.takeIf(mediaIdPattern::matches).orEmpty()
