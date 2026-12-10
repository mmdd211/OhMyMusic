package btm.m.auraplayer.catalog

import android.net.Uri
import btm.m.auraplayer.data.CloudPage
import btm.m.auraplayer.data.NeteaseApi
import btm.m.auraplayer.data.QqMusicApi
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.library.LibraryTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal interface RecordingCatalogProvider {
    val platform: MusicPlatform
    suspend fun searchRecordings(query: String, limit: Int, original: Recording): List<CatalogMatch>
}

internal interface CatalogProvider : RecordingCatalogProvider {
    suspend fun songs(query: String, offset: Int, pageSize: Int): CloudPage<Song>

    override suspend fun searchRecordings(query: String, limit: Int, original: Recording): List<CatalogMatch> =
        songs(query, 0, limit).items.mapNotNull { song ->
            song.recording()?.let { CatalogMatch(song, it, RecordingMatch.NONE) }
        }
}

internal enum class CatalogSearchOutcome { MATCHED, EMPTY, FILTERED, UNAVAILABLE, FAILED, TIMEOUT }

internal class CatalogUnavailableException : Exception("Recording catalog is unavailable")

internal data class CatalogLookup(
    val matches: List<CatalogMatch> = emptyList(),
    val outcomes: Map<MusicPlatform, CatalogSearchOutcome> = emptyMap(),
)

internal data class CatalogMatch(
    val song: Song?,
    val recording: Recording,
    val confidence: RecordingMatch,
    val picture: String = song?.artwork.orEmpty(),
    val albumId: String = song?.albumId?.takeIf { it > 0L }?.toString().orEmpty(),
    val trackInfo: LibraryTrack? = null,
    val score: Int = 0,
    val qualitySizes: Map<String, Long?>? = null,
) {
    val choice: String get() = recording.ref.alternateChoice()

    fun uri(
        original: Uri,
        level: String,
        useAccount: Boolean,
    ): Uri? {
        val song = song ?: return null
        val native = Uri.parse(song.uri).buildUpon().clearQuery()
            .appendQueryParameter("quality", level)
            .appendQueryParameter("ohmyStandalone", "1")
            .appendQueryParameter("ohmyCandidateAccount", if (useAccount) "1" else "0")
        if (original.getQueryParameter("manual") == "1") native.appendQueryParameter("manual", "1")
        if (song.qqPublicPlayback) native.appendQueryParameter("lxQqPublic", "1")
        return native.build()
    }
}

internal fun List<CatalogMatch>.automaticAlternates(confirmed: String?): List<CatalogMatch> {
    val preferred = firstOrNull { it.choice == confirmed && it.confidence != RecordingMatch.NONE }
    val unambiguous = filter { it.confidence == RecordingMatch.HIGH }
        .distinctBy { it.recording.ref }
        .groupBy { it.recording.ref.platform }.values.mapNotNull { alternatives ->
            val ranked = alternatives.sortedByDescending { it.score }
            ranked.first().takeIf { first -> ranked.size == 1 || first.score - ranked[1].score >= 10 }
        }
    return listOfNotNull(preferred) + unambiguous.filter { it.recording.ref.platform != preferred?.recording?.ref?.platform }
}

internal fun mergeCatalogMatches(saved: List<CatalogMatch>, remote: List<CatalogMatch>): List<CatalogMatch> =
    (remote + saved).distinctBy { it.recording.ref }
        .sortedWith(compareBy<CatalogMatch> { it.confidence.ordinal }.thenByDescending { it.score })

internal fun TrackRef.alternateChoice(): String = "alternate:${platform.lxId}:$id"

internal fun confirmedTrack(choice: String?): TrackRef? {
    val parts = choice?.split(':', limit = 3) ?: return null
    if (parts.size != 3 || parts[0] != "alternate") return null
    val platform = MusicPlatform.entries.firstOrNull { it.lxId == parts[1] && it != MusicPlatform.LOCAL } ?: return null
    return parts[2].takeIf(String::isNotBlank)?.let { TrackRef(platform, it) }
}

internal class PublicCatalog(
    val netease: NeteaseApi,
    val qq: QqMusicApi,
    private val recordingProviders: List<RecordingCatalogProvider> = emptyList(),
    private val online: () -> Boolean,
) {
    internal fun requireOnline() = check(online()) { "Cloud features are disabled" }

    val providers: List<CatalogProvider> = listOf(
        object : CatalogProvider {
            override val platform = MusicPlatform.NETEASE
            override suspend fun songs(query: String, offset: Int, pageSize: Int): CloudPage<Song> {
                val songs = netease.search(query, offset)
                // The existing endpoint pages fifty tracks per request.
                return CloudPage(songs, offset + 50, songs.size >= 50)
            }
        },
        object : CatalogProvider {
            override val platform = MusicPlatform.QQ
            override suspend fun songs(query: String, offset: Int, pageSize: Int): CloudPage<Song> =
                qq.search(query, offset, pageSize)
        },
    )
    val nativePlatforms: Set<MusicPlatform> = providers.mapTo(mutableSetOf()) { it.platform }
    private val allRecordingProviders = providers + recordingProviders
    val onlinePlatforms: Set<MusicPlatform> = allRecordingProviders.mapTo(mutableSetOf()) { it.platform }

    suspend fun trackDetails(ref: TrackRef): Song? {
        if (!online()) return null
        val song = when (ref.platform) {
            MusicPlatform.NETEASE -> ref.id.toLongOrNull()?.takeIf { it > 0 }?.let { netease.songDetail(it) }
            MusicPlatform.QQ -> qq.publicSongDetail(ref.id)
            else -> null
        }
        return song?.takeIf { online() }
    }

    private val lock = Mutex()
    private val matches = LinkedHashMap<Pair<Recording, Set<MusicPlatform>>, Pair<Long, CatalogLookup>>()

    suspend fun findOtherPlatforms(
        recording: Recording,
        budgetMs: Long,
        platforms: Set<MusicPlatform> = onlinePlatforms,
    ): CatalogLookup {
        if (!online() || recording.title.isBlank() || recording.artist.isBlank()) return CatalogLookup()
        val targets = platforms.intersect(onlinePlatforms) - recording.ref.platform
        if (targets.isEmpty()) return CatalogLookup()
        val key = recording to targets
        val now = android.os.SystemClock.elapsedRealtime()
        lock.withLock {
            matches[key]?.takeIf { now - it.first <= 120_000 }?.let { return it.second }
        }
        val results = coroutineScope {
            allRecordingProviders.filter { it.platform in targets }.map { provider ->
                async { provider.lookupRecording(recording, budgetMs) }
            }.awaitAll()
        }
        if (!online()) return CatalogLookup()
        val result = CatalogLookup(results.flatMap { it.matches }, results.flatMap { it.outcomes.entries }.associate { it.toPair() })
        if (result.matches.isNotEmpty() && result.outcomes.values.none {
            it in setOf(CatalogSearchOutcome.UNAVAILABLE, CatalogSearchOutcome.FAILED, CatalogSearchOutcome.TIMEOUT)
        }) lock.withLock {
            if (matches.size >= 128) matches.keys.firstOrNull()?.let(matches::remove)
            matches[key] = now to result
        }
        return result
    }
}

internal suspend fun RecordingCatalogProvider.lookupRecording(original: Recording, budgetMs: Long): CatalogLookup {
    val candidates = linkedMapOf<TrackRef, CatalogMatch>()
    val queries = original.alternateQueries()
    val perRound = ((budgetMs - 100) / queries.size.coerceAtLeast(1)).coerceAtLeast(1)
    var sawSongs = false
    var failed = false
    var timedOut = false
    for (query in queries) {
        val rows = try {
            withTimeoutOrNull(perRound) { searchRecordings(query, 24, original) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: CatalogUnavailableException) {
            return CatalogLookup(outcomes = mapOf(platform to CatalogSearchOutcome.UNAVAILABLE))
        } catch (_: Exception) {
            failed = true
            continue
        }
        if (rows == null) {
            timedOut = true
            continue
        }
        sawSongs = sawSongs || rows.isNotEmpty()
        for (row in rows) {
            val recording = row.recording.takeIf { it.ref.platform == platform } ?: continue
            val score = scoreRecording(original, recording)
            if (score.confidence == RecordingMatch.NONE) continue
            if (score.points > (candidates[recording.ref]?.score ?: -1)) {
                candidates[recording.ref] = row.copy(confidence = score.confidence, score = score.points)
            }
        }
        if (candidates.values.toList().automaticAlternates(null).isNotEmpty()) break
    }
    val outcome = when {
        candidates.isNotEmpty() -> CatalogSearchOutcome.MATCHED
        timedOut -> CatalogSearchOutcome.TIMEOUT
        failed -> CatalogSearchOutcome.FAILED
        sawSongs -> CatalogSearchOutcome.FILTERED
        else -> CatalogSearchOutcome.EMPTY
    }
    val ranked = mergeCatalogMatches(emptyList(), candidates.values.toList()).take(8)
    return CatalogLookup(ranked, mapOf(platform to outcome))
}
