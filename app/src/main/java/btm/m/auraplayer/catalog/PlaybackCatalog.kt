package btm.m.auraplayer.catalog

import android.database.sqlite.SQLiteException
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.library.PersonalLibrary
import btm.m.auraplayer.library.safeTrackRef
import btm.m.auraplayer.library.validKugouHash
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal class PlaybackCatalog(private val publicCatalog: PublicCatalog, private val library: PersonalLibrary) {
    val onlinePlatforms: Set<MusicPlatform> = publicCatalog.providers.mapTo(mutableSetOf()) { it.platform }

    suspend fun findOtherPlatforms(original: Recording): CatalogLookup = coroutineScope {
        val online = async { findOnline(original) }
        val saved = findSaved(original)
        val remote = online.await()
        CatalogLookup(
            (saved.matches + remote.matches).distinctBy { it.recording.ref },
            saved.outcomes + remote.outcomes,
        )
    }

    suspend fun findOnline(original: Recording, budgetMs: Long = 8_000): CatalogLookup =
        withTimeoutOrNull(budgetMs.coerceAtMost(8_000)) { publicCatalog.findOtherPlatforms(original) }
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
    val confidence = compareRecordings(original, recording)
    if (confidence == RecordingMatch.NONE) return@mapNotNull null
    CatalogMatch(null, recording, confidence, track.artwork, track.albumId.takeIf { it > 0L }?.toString().orEmpty(), track)
}.sortedWith(compareBy<CatalogMatch> { it.confidence.ordinal }.thenBy { it.recording.ref.platform.ordinal })
