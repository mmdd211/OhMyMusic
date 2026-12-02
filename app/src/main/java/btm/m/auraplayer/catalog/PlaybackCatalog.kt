package btm.m.auraplayer.catalog

import android.database.sqlite.SQLiteException
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.library.PersonalLibrary
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal class PlaybackCatalog(private val publicCatalog: PublicCatalog, private val library: PersonalLibrary) {
    suspend fun findOtherPlatforms(original: Recording): List<CatalogMatch> = coroutineScope {
        val online = async { findOnline(original) }
        (findSaved(original) + online.await()).distinctBy { it.recording.ref }
    }

    suspend fun findOnline(original: Recording): List<CatalogMatch> =
        withTimeoutOrNull(8_000) { publicCatalog.findOtherPlatforms(original) }.orEmpty()

    suspend fun findSaved(original: Recording): List<CatalogMatch> = try {
        withTimeoutOrNull(2_000) { library.tracksForPlatform(MusicPlatform.KUWO).matchSavedKuwo(original) }.orEmpty()
    } catch (_: SQLiteException) {
        emptyList()
    }
}

internal fun List<LibraryTrack>.matchSavedKuwo(original: Recording): List<CatalogMatch> = mapNotNull { track ->
    if (track.ref.platform != MusicPlatform.KUWO || track.ref.platform == original.ref.platform ||
        (track.ref.id.toLongOrNull() ?: 0L) <= 0L
    ) return@mapNotNull null
    val recording = Recording(track.ref, track.title, track.artist, track.album, track.duration,
        track.isrc, track.recordingVersion)
    val confidence = compareRecordings(original, recording)
    if (confidence == RecordingMatch.NONE) return@mapNotNull null
    CatalogMatch(null, recording, confidence, track.artwork, track.albumId.takeIf { it > 0L }?.toString().orEmpty())
}.sortedBy { it.confidence.ordinal }
