package btm.m.auraplayer.catalog

import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.library.safeTrackRef
import btm.m.auraplayer.library.validKugouHash
import btm.m.auraplayer.sources.LxQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalTime
import kotlin.math.roundToLong

internal val guestRecordingPlatforms = listOf(MusicPlatform.KUWO, MusicPlatform.KUGOU, MusicPlatform.MIGU)

internal class GuestRecordingCatalog(
    override val platform: MusicPlatform,
    private val fetch: suspend (HttpUrl) -> JSONObject,
) : RecordingCatalogProvider {
    override suspend fun searchRecordings(query: String, limit: Int, original: Recording): List<CatalogMatch> = when (platform) {
        MusicPlatform.KUWO -> kuwoRows(fetch(
            "https://search.kuwo.cn/r.s".toHttpUrl().newBuilder()
                .addQueryParameter("all", query)
                .addQueryParameter("pn", "0")
                .addQueryParameter("rn", limit.toString())
                .addQueryParameter("ft", "music")
                .addQueryParameter("encoding", "utf8")
                .addQueryParameter("rformat", "json")
                .build(),
        ))
        MusicPlatform.KUGOU -> kugouRows(fetch(
            "https://songsearch.kugou.com/song_search_v2".toHttpUrl().newBuilder()
                .addQueryParameter("keyword", query)
                .addQueryParameter("page", "1")
                .addQueryParameter("pagesize", limit.toString())
                .addQueryParameter("userid", "0")
                .addQueryParameter("platform", "WebFilter")
                .build(),
        ))
        MusicPlatform.MIGU -> enrichMiguRows(miguRows(fetch(
            "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/search_all.do".toHttpUrl().newBuilder()
                .addQueryParameter("text", query)
                .addQueryParameter("pageNo", "1")
                .addQueryParameter("pageSize", limit.toString())
                .addQueryParameter("isCopyright", "1")
                .addQueryParameter("isCorrect", "1")
                .addQueryParameter("sort", "0")
                .addQueryParameter("searchSwitch", """{"song":1,"album":0,"singer":0,"tagSong":0,"mvSong":0,"songlist":0,"bestShow":0}""")
                .build(),
        )), original)
        else -> throw CatalogUnavailableException()
    }

    private suspend fun enrichMiguRows(rows: List<MiguCatalogRow>, original: Recording): List<CatalogMatch> {
        val plausible = rows.filter { row ->
            row.contentId.isNotEmpty() && row.candidate.recording.durationMs <= 0 &&
                scoreRecording(original, row.candidate.recording).points >= 85
        }.take(3)
        val enriched = coroutineScope {
            plausible.map { row ->
                async {
                    val match = withTimeoutOrNull(1_250) { miguDetails(row) }
                    row.candidate.recording.ref to match
                }
            }.awaitAll()
        }.toMap()
        return rows.map { enriched[it.candidate.recording.ref] ?: it.candidate }
    }

    private suspend fun miguDetails(row: MiguCatalogRow): CatalogMatch? {
        val url = "https://app.u.nf.migu.cn/MIGUM2.0/v1.0/content/resourceinfo.do".toHttpUrl().newBuilder()
            .addQueryParameter("resourceId", row.contentId)
            .addQueryParameter("resourceType", "2")
            .build()
        val resource = try {
            val result = fetch(url)
            if (result.optString("code") != "000000") return null
            result.optJSONArray("resource").objects().firstOrNull {
                it.text("contentId") == row.contentId && it.text("copyrightId") == row.candidate.recording.ref.id
            } ?: return null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return null
        } catch (_: org.json.JSONException) {
            return null
        } catch (_: CatalogUnavailableException) {
            return null
        }
        val duration = runCatching { LocalTime.parse(resource.text("length")).toSecondOfDay() * 1000L }
            .getOrNull()?.takeIf { it > 0 } ?: return null
        val match = row.candidate
        return match.copy(recording = match.recording.copy(durationMs = duration))
    }
}

private val kuwoFormat = Regex("""bitrate:(\d+),format:(\w+),size:([\d.]+)([kmg]b)""", RegexOption.IGNORE_CASE)

private fun kuwoRows(response: JSONObject): List<CatalogMatch> {
    val rows = response.optJSONArray("abslist")
    if (rows == null && response.optLong("TOTAL", -1) != 0L) throw IOException("Missing Kuwo search results")
    return rows.objects().mapNotNull { row ->
        val sizes = kuwoFormat.findAll(row.optString("N_MINFO")).mapNotNull formats@{ format ->
            val (bitrate, codec, size, unit) = format.destructured
            val quality = when {
                codec.equals("mp3", true) && bitrate == "128" -> LxQuality.STANDARD
                codec.equals("mp3", true) && bitrate == "320" -> LxQuality.HIGH
                codec.equals("flac", true) && bitrate == "2000" -> LxQuality.FLAC
                codec.equals("flac", true) && bitrate == "4000" -> LxQuality.HI_RES
                else -> return@formats null
            }
            val multiplier = when (unit.lowercase()) {
                "kb" -> 1024L
                "mb" -> 1024L * 1024
                else -> 1024L * 1024 * 1024
            }
            val bytes = size.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }?.let { (it * multiplier).roundToLong() }
            quality.code to bytes
        }.toMap()
        catalogRow(MusicPlatform.KUWO, row.text("MUSICRID").removePrefix("MUSIC_"), row.text("SONGNAME"),
            row.text("ARTIST"), row.text("ALBUM"), row.optLong("ALBUMID"), row.seconds("DURATION"),
            qualitySizes = sizes.takeIf { it.isNotEmpty() })
    }
}

private val kugouQualityFields = mapOf(
    LxQuality.STANDARD to "", LxQuality.HIGH to "HQ", LxQuality.FLAC to "SQ", LxQuality.HI_RES to "Res",
)

private fun kugouRows(response: JSONObject): List<CatalogMatch> {
    if (response.optInt("error_code", -1) != 0) throw IOException("Kugou search failed")
    val rows = response.getJSONObject("data").getJSONArray("lists")
    return rows.objects().flatMap { listOf(it) + it.optJSONArray("Grp").objects() }.mapNotNull { row ->
        val id = validKugouHash(row.text("FileHash")) ?: return@mapNotNull null
        val hashes = kugouQualityFields.mapNotNull qualities@{ (quality, prefix) ->
            val hash = validKugouHash(row.text("${prefix}FileHash")) ?: return@qualities null
            quality to hash
        }.toMap()
        val sizes = hashes.keys.associate { quality ->
            val prefix = kugouQualityFields.getValue(quality)
            quality.code to row.optLong("${prefix}FileSize").takeIf { it > 0L }
        }
        val suffix = row.text("Suffix")
        val title = row.text("OriSongName").ifBlank { row.text("SongName") }
        val name = if (suffix.isEmpty() || title.endsWith(suffix)) title else "$title $suffix"
        val singer = row.optJSONArray("Singers").objects().map { it.text("name") }
            .filter(String::isNotBlank).joinToString("、").ifBlank { row.text("SingerName") }
        catalogRow(MusicPlatform.KUGOU, id, name, singer, row.text("AlbumName"), row.optLong("AlbumID"),
            row.seconds("Duration"), nativeSongId = row.text("Audioid"), kugouHashes = hashes, qualitySizes = sizes)
    }.distinctBy { it.recording.ref }
}

private data class MiguCatalogRow(val contentId: String, val candidate: CatalogMatch)

private fun miguRows(response: JSONObject): List<MiguCatalogRow> {
    if (response.optString("code") != "000000") throw IOException("Migu search failed")
    val section = response.optJSONObject("songResultData")
        ?: if (response.isNull("songResultData")) return emptyList() else throw IOException("Missing Migu song results")
    val rows = section.optJSONArray("resultList")
    if (rows == null && section.optLong("totalCount", -1L) != 0L) throw IOException("Missing Migu search rows")
    return (0 until (rows?.length() ?: 0)).flatMap { index ->
        when (val row = rows?.opt(index)) {
            is JSONObject -> listOf(row)
            is JSONArray -> row.objects()
            else -> emptyList()
        }
    }.mapNotNull { row ->
        val album = row.optJSONArray("albums").objects().firstOrNull()
        val artist = row.optJSONArray("singers").objects().map { it.text("name") }
            .filter(String::isNotBlank).joinToString("、")
        val sizes = row.optJSONArray("newRateFormats").objects().mapNotNull formats@{ format ->
            val quality = when (format.optString("formatType")) {
                "PQ" -> LxQuality.STANDARD
                "HQ" -> LxQuality.HIGH
                "SQ" -> LxQuality.FLAC
                "ZQ", "ZQ24" -> LxQuality.HI_RES
                else -> return@formats null
            }
            val bytes = format.optLong("size").takeIf { it > 0L } ?: format.optLong("androidSize").takeIf { it > 0L }
            quality.code to bytes
        }.toMap()
        catalogRow(MusicPlatform.MIGU, row.text("copyrightId"), row.text("name"), artist,
            album?.text("name").orEmpty(), album?.optLong("id") ?: 0L, row.seconds("duration"),
            nativeSongId = row.text("songId").ifBlank { row.text("id") },
            qualitySizes = sizes.takeIf { it.isNotEmpty() })
            ?.let { MiguCatalogRow(row.text("contentId").takeIf { id -> id.length in 1..32 && id.all(Char::isDigit) }.orEmpty(), it) }
    }.distinctBy { it.candidate.recording.ref }
}

private fun catalogRow(
    platform: MusicPlatform,
    id: String,
    title: String,
    singer: String,
    album: String,
    albumId: Long,
    duration: Long,
    nativeSongId: String = "",
    kugouHashes: Map<LxQuality, String> = emptyMap(),
    qualitySizes: Map<String, Long?>? = null,
): CatalogMatch? {
    val ref = safeTrackRef(platform, id) ?: return null
    if (title.isBlank() || singer.isBlank()) return null
    val track = LibraryTrack(ref, title, singer, album, albumId, duration = duration,
        nativeSongId = nativeSongId, kugouQualityHashes = kugouHashes)
    return track.catalogCandidate()?.copy(qualitySizes = qualitySizes)
}

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

private fun JSONObject.seconds(key: String): Long = optLong(key).takeIf { it in 1..86_400 }?.times(1000) ?: 0

private fun JSONObject.text(key: String): String =
    optString(key).takeUnless { it == "null" }.orEmpty().replace("&nbsp;", " ")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&").trim().take(400)
