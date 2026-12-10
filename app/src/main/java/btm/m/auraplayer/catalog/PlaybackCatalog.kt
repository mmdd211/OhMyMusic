package btm.m.auraplayer.catalog

import android.database.sqlite.SQLiteException
import android.os.SystemClock
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.library.PersonalLibrary
import btm.m.auraplayer.library.safeTrackRef
import btm.m.auraplayer.library.validKugouHash
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal class PlaybackCatalog(private val publicCatalog: PublicCatalog, private val library: PersonalLibrary) {
    val onlinePlatforms: Set<MusicPlatform> = publicCatalog.providers.mapTo(mutableSetOf()) { it.platform }
    private val details = CatalogTrackDetails(SystemClock::elapsedRealtime, publicCatalog::trackDetails)

    suspend fun trackDetails(ref: TrackRef, budgetMs: Long): Song? = details.get(ref, budgetMs)

    suspend fun recheckConfirmed(original: Recording, choice: String?, budgetMs: Long): CatalogMatch? {
        val target = confirmedTrack(choice)?.takeIf { it.platform != original.ref.platform } ?: return null
        val song = trackDetails(target, budgetMs) ?: return null
        val recording = song.recording() ?: return null
        val result = scoreRecording(original, recording)
        if (result.confidence == RecordingMatch.NONE) return null
        return CatalogMatch(song, recording, result.confidence, score = result.points)
    }

    suspend fun findOtherPlatforms(original: Recording): CatalogLookup = coroutineScope {
        val online = async { findOnline(original) }
        val saved = findSaved(original)
        val remote = online.await()
        CatalogLookup(
            mergeCatalogMatches(saved.matches, remote.matches),
            saved.outcomes + remote.outcomes,
        )
    }

    suspend fun findOnline(original: Recording, budgetMs: Long = 8_000): CatalogLookup =
        withTimeoutOrNull(budgetMs.coerceAtMost(8_000)) { publicCatalog.findOtherPlatforms(original, budgetMs.coerceAtMost(8_000)) }
            ?: CatalogLookup(outcomes = (onlinePlatforms - original.ref.platform).associateWith { CatalogSearchOutcome.TIMEOUT })

    suspend fun findSaved(
        original: Recording,
        platforms: Set<MusicPlatform> = MusicPlatform.entries.toSet(),
        budgetMs: Long = 2_000,
    ): CatalogLookup {
        val searched = platforms - original.ref.platform - MusicPlatform.LOCAL
        return try {
            withTimeoutOrNull(budgetMs.coerceAtMost(2_000)) {
                CatalogLookup(library.tracksForPlatforms(searched).matchSavedRecordings(original))
            } ?: CatalogLookup(outcomes = searched.associateWith { CatalogSearchOutcome.TIMEOUT })
        } catch (_: SQLiteException) {
            CatalogLookup(outcomes = searched.associateWith { CatalogSearchOutcome.FAILED })
        }
    }
}

internal fun List<LibraryTrack>.matchSavedRecordings(original: Recording): List<CatalogMatch> = mapNotNull { track ->
    val (platform, id) = track.ref
    if (platform == original.ref.platform) return@mapNotNull null
    val hasPlatformId = when (platform) {
        MusicPlatform.NETEASE, MusicPlatform.QQ -> track.song() != null
        MusicPlatform.KUWO -> (id.toLongOrNull() ?: 0L) > 0L
        MusicPlatform.KUGOU -> validKugouHash(id) != null && (track.nativeSongId.toLongOrNull() ?: 0L) > 0L
        MusicPlatform.MIGU -> safeTrackRef(platform, id) != null
        MusicPlatform.LOCAL -> false
    }
    if (!hasPlatformId) return@mapNotNull null
    val recording = Recording(track.ref, track.title, track.artist, track.album, track.duration,
        track.isrc, track.recordingVersion)
    val result = scoreRecording(original, recording)
    if (result.confidence == RecordingMatch.NONE) return@mapNotNull null
    CatalogMatch(null, recording, result.confidence, track.artwork, track.albumId.takeIf { it > 0L }?.toString().orEmpty(),
        track, result.points)
}.sortedWith(compareBy<CatalogMatch> { it.confidence.ordinal }.thenByDescending { it.score }.thenBy { it.recording.ref.platform.ordinal })

internal class CatalogTrackDetails(
    private val clock: () -> Long,
    private val fetch: suspend (TrackRef) -> Song?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val cached = LinkedHashMap<TrackRef, Pair<Long, Song>>()
    private val pending = mutableMapOf<TrackRef, Deferred<Song?>>()

    suspend fun get(ref: TrackRef, budgetMs: Long = 3_000): Song? = withTimeoutOrNull(budgetMs.coerceAtMost(3_000)) {
        val inFlight = lock.withLock {
            val cachedValue = cached[ref]
            if (cachedValue != null && clock() - cachedValue.first < 90_000) return@withTimeoutOrNull cachedValue.second
            pending[ref] ?: scope.async(start = CoroutineStart.LAZY) {
                try {
                    val result = withTimeoutOrNull(3_000) { fetch(ref)?.takeIf { it.trackRef() == ref } }
                    if (result != null) lock.withLock {
                        cached.remove(ref)
                        if (cached.size == 64) cached.remove(cached.keys.first())
                        cached[ref] = clock() to result
                    }
                    result
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } finally {
                    lock.withLock { pending.remove(ref) }
                }
            }.also {
                pending[ref] = it
                it.start()
            }
        }
        inFlight.await()
    }
}
