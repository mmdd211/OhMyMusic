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

internal interface CatalogProvider {
    val platform: MusicPlatform
    suspend fun songs(query: String, offset: Int, pageSize: Int): CloudPage<Song>
}

internal enum class CatalogSearchOutcome { MATCHED, EMPTY, FILTERED, FAILED, TIMEOUT }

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
    val savedTrack: LibraryTrack? = null,
) {
    val choice: String get() = "alternate:" + recording.ref.platform.lxId + ":" + recording.ref.id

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
        .groupBy { it.recording.ref.platform }.values.mapNotNull { it.singleOrNull() }
    return listOfNotNull(preferred) + unambiguous.filter { it.recording.ref.platform != preferred?.recording?.ref?.platform }
}

internal class PublicCatalog(
    val netease: NeteaseApi,
    val qq: QqMusicApi,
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
    private val matches = LinkedHashMap<Recording, Pair<Long, CatalogLookup>>()

    suspend fun findOtherPlatforms(recording: Recording): CatalogLookup = lock.withLock {
        if (!online() || recording.title.isBlank() || recording.artist.isBlank()) return@withLock CatalogLookup()
        val now = android.os.SystemClock.elapsedRealtime()
        matches[recording]?.takeIf { now - it.first <= 120_000 }?.let { return@withLock it.second }
        val query = (recording.title + " " + recording.artist.substringBefore('/').trim()).take(140)
        val results = coroutineScope {
            providers.filter { it.platform != recording.ref.platform }.map { provider ->
                async {
                    val platform = provider.platform
                    try {
                        val songs = provider.songs(query, 0, 24).items
                        val candidates = songs.mapNotNull { song ->
                            val candidate = song.recording()?.takeIf { it.ref.platform == platform }
                                ?: return@mapNotNull null
                            val match = compareRecordings(recording, candidate)
                            if (match == RecordingMatch.NONE) null else CatalogMatch(song, candidate, match)
                        }.distinctBy { it.recording.ref }.sortedBy { it.confidence.ordinal }.take(8)
                        val outcome = when {
                            candidates.isNotEmpty() -> CatalogSearchOutcome.MATCHED
                            songs.isEmpty() -> CatalogSearchOutcome.EMPTY
                            else -> CatalogSearchOutcome.FILTERED
                        }
                        CatalogLookup(candidates, mapOf(platform to outcome))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        CatalogLookup(outcomes = mapOf(platform to CatalogSearchOutcome.FAILED))
                    }
                }
            }.awaitAll()
        }
        if (!online()) return@withLock CatalogLookup()
        val result = CatalogLookup(results.flatMap { it.matches }, results.flatMap { it.outcomes.entries }.associate { it.toPair() })
        if (result.matches.isNotEmpty() && CatalogSearchOutcome.FAILED !in result.outcomes.values) {
            if (matches.size >= 128) matches.keys.firstOrNull()?.let(matches::remove)
            matches[recording] = now to result
        }
        result
    }
}
