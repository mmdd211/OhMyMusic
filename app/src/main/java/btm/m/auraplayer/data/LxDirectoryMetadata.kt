package btm.m.auraplayer.data

import org.json.JSONObject

private val qqFileSizes = linkedMapOf(
    "128k" to "size_128mp3",
    "320k" to "size_320mp3",
    "flac" to "size_flac",
    "flac24bit" to "size_hires",
)
private val wyFileSizes = linkedMapOf(
    "128k" to "l",
    "320k" to "h",
    "flac" to "sq",
    "flac24bit" to "hr",
)

internal fun qqLxQualitySizes(file: JSONObject?): Map<String, Long?>? {
    if (file == null || qqFileSizes.values.none(file::has)) return null
    return buildMap {
        for ((quality, field) in qqFileSizes) {
            file.optLong(field).takeIf { it > 0 }?.let { put(quality, it) }
        }
    }
}

internal fun neteaseLxQualitySizes(track: JSONObject, permission: JSONObject?): Map<String, Long?>? {
    val maxBr = permission?.optInt("maxbr", -1) ?: -1
    val maxLevel = permission?.optString("maxBrLevel").orEmpty()
    if (maxBr < 0 && maxLevel.isBlank() && wyFileSizes.values.none(track::has)) return null
    return buildMap {
        for ((quality, field) in wyFileSizes) {
            val size = track.optJSONObject(field)?.optLong("size")?.takeIf { it > 0 }
            val advertised = when (quality) {
                "flac24bit" -> maxLevel == "hires"
                "flac" -> maxBr == 999_000
                "320k" -> maxBr in setOf(320_000, 999_000)
                else -> maxBr in setOf(128_000, 192_000, 320_000, 999_000)
            }
            if (advertised || (maxBr < 0 && (quality != "flac24bit" || maxLevel.isBlank()) && size != null)) {
                put(quality, size)
            }
        }
    }
}

internal fun encodeLxQualitySizes(sizes: Map<String, Long?>): String = JSONObject().apply {
    sizes.forEach { (quality, size) -> put(quality, size ?: JSONObject.NULL) }
}.toString()

internal fun decodeLxQualitySizes(value: String?): Map<String, Long?>? {
    if (value == null || value.length > 256) return null
    return runCatching {
        val raw = JSONObject(value)
        buildMap {
            for (quality in qqFileSizes.keys) {
                if (raw.has(quality)) put(quality, raw.optLong(quality).takeIf { it > 0 })
            }
        }
    }.getOrNull()
}
