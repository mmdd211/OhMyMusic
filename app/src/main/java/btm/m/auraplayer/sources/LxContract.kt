package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.trackRef
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.creditedArtists
import btm.m.auraplayer.library.mediaId
import btm.m.auraplayer.library.publicArtwork
import java.util.Locale
import btm.m.auraplayer.catalog.Recording
import btm.m.auraplayer.playback.StreamQuality
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal const val MAX_SOURCE_BYTES = 1_048_576
internal const val MAX_RESULT_BYTES = 393_216
internal const val MAX_LINK_LENGTH = 2_048
internal const val LX_API_VERSION = "2.0.0"
internal const val LX_RESOLVE_TIMEOUT_MS = 20_000L

internal enum class LxQuality(val code: String, val aura: StreamQuality) {
    STANDARD("128k", StreamQuality.STANDARD),
    HIGH("320k", StreamQuality.HIGH),
    FLAC("flac", StreamQuality.LOSSLESS),
    HI_RES("flac24bit", StreamQuality.HIRES);

    companion object {
        fun target(quality: StreamQuality, strict: Boolean): LxQuality? = when (quality) {
            StreamQuality.STANDARD -> STANDARD
            StreamQuality.HIGHER -> if (strict) null else STANDARD
            StreamQuality.HIGH -> HIGH
            StreamQuality.LOSSLESS -> FLAC
            StreamQuality.HIRES -> HI_RES
            else -> if (strict) null else HI_RES
        }
    }
}

internal fun lxQualityCeiling(requested: StreamQuality, authorized: StreamQuality?): StreamQuality? =
    authorized?.let { minOf(requested, it) }

internal data class LxMetadata(
    val name: String,
    val author: String,
    val version: String,
    val description: String,
    val homepage: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("author", author).put("version", version)
        .put("description", description).put("homepage", homepage)

    companion object {
        fun fromJson(json: JSONObject) = LxMetadata(
            json.optString("name"), json.optString("author"), json.optString("version"),
            json.optString("description"), json.optString("homepage"),
        )
    }
}

internal data class LxScript(val text: String, val metadata: LxMetadata, val sha256: String) {
    companion object {
        private val header = Regex("^\\s*/\\*[\\s\\S]*?\\*/")
        private val property = Regex("(?m)^\\s*\\*?\\s*@([A-Za-z]+)[ \\t]+([^\\r\\n]+)")

        fun read(bytes: ByteArray, fallbackName: String): LxScript {
            require(bytes.isNotEmpty() && bytes.size <= MAX_SOURCE_BYTES) { "Source file size is invalid" }
            val text = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            val annotation = header.find(text)?.value ?: throw IOException("Missing LX source metadata")
            val fields = property.findAll(annotation).associate {
                it.groupValues[1] to it.groupValues[2].removeSuffix("*/").trim()
            }
            val metadata = LxMetadata(
                fields["name"].orEmpty().ifBlank { fallbackName }.trim().take(80),
                fields["author"].orEmpty().take(100),
                fields["version"].orEmpty().take(60),
                fields["description"].orEmpty().take(240),
                fields["homepage"].orEmpty().take(MAX_LINK_LENGTH),
            )
            require(metadata.name.isNotBlank()) { "Missing source name" }
            val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            return LxScript(text, metadata, hash)
        }
    }
}

internal data class LxCapabilities(val qualities: Map<MusicPlatform, Set<LxQuality>>) {
    fun toJson(): JSONObject = JSONObject().apply {
        qualities.forEach { (platform, options) ->
            put(platform.lxId, JSONObject()
                .put("type", "music").put("actions", JSONArray(listOf("musicUrl")))
                .put("qualitys", JSONArray(options.map(LxQuality::code))))
        }
    }

    fun select(
        platform: MusicPlatform, requested: StreamQuality, strict: Boolean, available: Set<LxQuality>? = null,
    ): LxQuality? {
        val target = LxQuality.target(requested, strict) ?: return null
        val declared = qualities[platform].orEmpty()
        val supported = if (available == null) declared else declared.intersect(available)
        return if (strict) target.takeIf(supported::contains)
        else supported.filter { it.ordinal <= target.ordinal }.maxByOrNull { it.ordinal }
    }

    companion object {
        fun fromJson(sources: JSONObject): LxCapabilities = LxCapabilities(
            MusicPlatform.entries.filter { it != MusicPlatform.LOCAL }.mapNotNull { platform ->
                val entry = sources.optJSONObject(platform.lxId) ?: return@mapNotNull null
                val actions = entry.optJSONArray("actions") ?: return@mapNotNull null
                if (entry.optString("type") != "music" ||
                    (0 until actions.length()).none { actions.optString(it) == "musicUrl" }
                ) return@mapNotNull null
                val qualities = entry.optJSONArray("qualitys") ?: return@mapNotNull null
                val declared = LxQuality.entries.filter { quality ->
                    (0 until qualities.length()).any { qualities.optString(it) == quality.code }
                }.toSet()
                if (declared.isEmpty()) null else platform to declared
            }.toMap(),
        )
    }
}

internal data class LxTrack(
    val recording: Recording,
    val picture: String = "",
    val albumId: String = "",
    val qqSongId: Long? = null,
    val qqMediaMid: String = "",
    val qqAlbumMid: String = "",
    val kugouHash: String = "",
    val qualities: Set<LxQuality> = emptySet(),
    val kugouSongId: Long? = null,
    val kugouQualityHashes: Map<LxQuality, String> = emptyMap(),
    val miguSongMid: String = "",
    val qualitySizes: Map<String, Long?>? = null,
) {
    private val mobilePlatform get() = recording.ref.platform in setOf(MusicPlatform.NETEASE, MusicPlatform.QQ)

    val hasRequiredMetadata: Boolean get() = when (recording.ref.platform) {
        MusicPlatform.QQ -> mediaId(recording.ref.id).isNotEmpty() && mediaId(qqMediaMid).isNotEmpty() &&
            qqSongId?.let { it > 0 } == true
        MusicPlatform.NETEASE -> (recording.ref.id.toLongOrNull() ?: 0) > 0
        else -> true
    }

    val needsMobileDetails: Boolean get() = mobilePlatform &&
        (!hasRequiredMetadata || qualitySizes == null || picture.isBlank() ||
            recording.durationMs <= 0 || recording.album.isBlank())

    fun withDetails(song: Song?): LxTrack {
        if (song == null || song.trackRef() != recording.ref || !mobilePlatform) return this
        val credits = song.creditedArtists().joinToString("、") { it.name }
        return copy(
            recording = recording.copy(
                title = recording.title.ifBlank { song.title },
                artist = credits.ifBlank { recording.artist },
                album = recording.album.ifBlank { song.album },
                durationMs = recording.durationMs.takeIf { it > 0 } ?: song.duration,
            ),
            picture = publicArtwork(song.artwork).ifBlank { picture },
            albumId = song.albumId.takeIf { it > 0 }?.toString() ?: albumId,
            qqSongId = song.qqTrackId?.takeIf { it > 0 } ?: qqSongId,
            qqMediaMid = mediaId(song.qqMediaMid).ifBlank { mediaId(qqMediaMid) },
            qqAlbumMid = mediaId(song.qqAlbumMid).ifBlank { mediaId(qqAlbumMid) },
            qualitySizes = song.lxQualitySizes ?: qualitySizes,
        )
    }

    fun selectQuality(capabilities: LxCapabilities, requested: StreamQuality, strict: Boolean): LxQuality? {
        val inventory = qualitySizes?.let { sizes -> LxQuality.entries.filterTo(mutableSetOf()) { it.code in sizes } }
        val available = when {
            mobilePlatform -> inventory.orEmpty()
            inventory != null -> inventory
            else -> kugouQualityHashes.keys.takeIf { it.isNotEmpty() }
        }
        return capabilities.select(recording.ref.platform, requested, strict, available)
    }

    fun request(quality: LxQuality): JSONObject {
        val (platform, trackId) = recording.ref
        val songId = when (platform) {
            MusicPlatform.NETEASE -> requireNotNull(trackId.toLongOrNull())
            MusicPlatform.KUGOU -> kugouSongId ?: trackId
            else -> trackId
        }
        val requestQualities = if (mobilePlatform || qualitySizes != null) {
            LxQuality.entries.filter { qualitySizes?.containsKey(it.code) == true }
        } else qualities
        fun qualityInfo(type: LxQuality) = JSONObject()
            .put("size", qualitySizes?.get(type.code)?.let(::formatLxSize) ?: JSONObject.NULL).apply {
            kugouQualityHashes[type]?.let { put("hash", it) }
        }
        val types = JSONArray(requestQualities.map { qualityInfo(it).put("type", it.code) })
        val typesByName = JSONObject().apply {
            requestQualities.forEach { put(it.code, qualityInfo(it)) }
        }
        val seconds = recording.durationMs.coerceAtLeast(0L) / 1000
        val interval = when {
            seconds > 0 -> "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
            platform == MusicPlatform.NETEASE -> "--/--"
            else -> JSONObject.NULL
        }
        val scriptAlbum = when (platform) {
            MusicPlatform.NETEASE -> albumId.toLongOrNull()?.takeIf { it > 0 }
            MusicPlatform.QQ -> mediaId(qqAlbumMid)
            else -> albumId
        }
        val artist = if (mobilePlatform) recording.artist.replace(" / ", "、") else recording.artist
        val music = JSONObject()
            .put("name", recording.title).put("singer", artist).put("source", platform.lxId)
            .put("interval", interval).put("songmid", songId).put("albumName", recording.album)
            .put("img", picture).put("types", types).put("_types", typesByName).put("typeUrl", JSONObject())
        if (scriptAlbum != null) music.put("albumId", scriptAlbum)
        if (platform == MusicPlatform.QQ) {
            require(hasRequiredMetadata) { "Missing QQ song or media MID" }
            music.put("songId", qqSongId).put("albumMid", mediaId(qqAlbumMid)).put("strMediaMid", mediaId(qqMediaMid))
        }
        if (mobilePlatform) return requestFor(platform, quality, music)

        val meta = JSONObject().put("songId", songId).put("albumName", recording.album)
            .put("picUrl", picture).put("albumId", albumId).put("qualitys", types).put("_qualitys", typesByName)
        music.put("id", platform.lxId + "_" + trackId).put("meta", meta)
        when (platform) {
            MusicPlatform.KUGOU -> {
                meta.put("hash", kugouHash)
                music.put("hash", kugouHash)
            }
            MusicPlatform.MIGU -> {
                meta.put("copyrightId", trackId)
                music.put("copyrightId", trackId)
                if (miguSongMid.isNotBlank()) music.put("songmid", miguSongMid)
            }
            else -> Unit
        }
        return requestFor(platform, quality, music)
    }

    private fun requestFor(platform: MusicPlatform, quality: LxQuality, music: JSONObject): JSONObject =
        JSONObject().put("source", platform.lxId).put("action", "musicUrl")
            .put("info", JSONObject().put("type", quality.code).put("musicInfo", music))
}

private fun formatLxSize(bytes: Long): String {
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var size = bytes.toDouble()
    var unit = 0
    while (size >= 1024 && unit < units.lastIndex) {
        size /= 1024
        unit++
    }
    return "%.2f %s".format(Locale.ROOT, size, units[unit])
}

internal fun sourceMessage(error: Throwable): String =
    error.message?.lineSequence()?.firstOrNull().orEmpty()
        .replace(Regex("(?i)https?://\\S+"), "[URL]")
        .replace(Regex("[\\p{Cntrl}]"), " ")
        .take(160).ifBlank { "Source operation failed" }
