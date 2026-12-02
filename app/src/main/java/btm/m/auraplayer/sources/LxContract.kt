package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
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
) {
    fun selectQuality(capabilities: LxCapabilities, requested: StreamQuality, strict: Boolean): LxQuality? =
        capabilities.select(recording.ref.platform, requested, strict, kugouQualityHashes.keys.takeIf { it.isNotEmpty() })

    fun request(quality: LxQuality): JSONObject {
        val (platform, trackId) = recording.ref
        val songId = when (platform) {
            MusicPlatform.NETEASE -> trackId.toLongOrNull() ?: trackId
            MusicPlatform.KUGOU -> kugouSongId ?: trackId
            else -> trackId
        }
        fun qualityInfo(type: LxQuality) = JSONObject().put("size", JSONObject.NULL).apply {
            kugouQualityHashes[type]?.let { put("hash", it) }
        }
        val types = JSONArray(qualities.map { qualityInfo(it).put("type", it.code) })
        val typesByName = JSONObject().apply {
            qualities.forEach { put(it.code, qualityInfo(it)) }
        }
        val meta = JSONObject().put("songId", songId).put("albumName", recording.album)
            .put("picUrl", picture).put("albumId", albumId).put("qualitys", types).put("_qualitys", typesByName)
        val seconds = recording.durationMs.coerceAtLeast(0L) / 1000
        val interval = if (seconds > 0) "%02d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60) else JSONObject.NULL
        val music = JSONObject()
            .put("id", platform.lxId + "_" + trackId)
            .put("name", recording.title).put("singer", recording.artist).put("source", platform.lxId)
            .put("interval", interval).put("meta", meta)
            .put("songmid", songId).put("albumName", recording.album).put("albumId", albumId)
            .put("img", picture).put("types", types).put("_types", typesByName).put("typeUrl", JSONObject())
        when (platform) {
            MusicPlatform.QQ -> {
                val mid = qqMediaMid.ifBlank { trackId }
                meta.put("strMediaMid", mid).put("albumMid", qqAlbumMid)
                music.put("strMediaMid", mid).put("albumMid", qqAlbumMid)
                qqSongId?.let { meta.put("id", it); music.put("songId", it) }
            }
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
        return JSONObject().put("source", platform.lxId).put("action", "musicUrl")
            .put("info", JSONObject().put("type", quality.code).put("musicInfo", music))
    }
}

internal fun sourceMessage(error: Throwable): String =
    error.message?.lineSequence()?.firstOrNull().orEmpty()
        .replace(Regex("(?i)https?://\\S+"), "[URL]")
        .replace(Regex("[\\p{Cntrl}]"), " ")
        .take(160).ifBlank { "Source operation failed" }
