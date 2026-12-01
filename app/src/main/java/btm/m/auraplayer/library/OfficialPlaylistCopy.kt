package btm.m.auraplayer.library

import btm.m.auraplayer.data.CloudPage
import btm.m.auraplayer.data.CloudPlaylist
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class PlaylistCopyPreview(
    val playlist: CloudPlaylist,
    val tracks: List<LibraryTrack>,
    val expected: Int?,
    val omitted: Int,
    val duplicates: Int,
    val incomplete: Boolean,
)

internal suspend fun collectOfficialPlaylist(
    playlist: CloudPlaylist,
    getPage: suspend (offset: Int) -> CloudPage<Song>,
): PlaylistCopyPreview {
    val tracks = linkedMapOf<String, LibraryTrack>()
    var expected = playlist.count.takeIf { it > 0 }
    var offset = 0
    var pages = 0
    var skipped = 0
    var duplicates = 0
    var hasMore: Boolean
    val seen = hashSetOf<List<String>>()
    do {
        currentCoroutineContext().ensureActive()
        val page = getPage(offset)
        page.total?.takeIf { it >= 0 }?.let { expected = it }
        val signature = page.items.map(Song::key)
        if (page.hasMore && !seen.add(signature)) {
            hasMore = true
            break
        }
        var pageOmitted = 0
        page.items.forEach { song ->
            val track = LibraryTrack.from(song)
            if (track == null) pageOmitted++ else if (tracks.putIfAbsent(track.key, track) != null) duplicates++
        }
        if (page.nextOffset > offset) pageOmitted += (page.nextOffset - offset - page.items.size).coerceAtLeast(0)
        skipped += pageOmitted
        pages++
        hasMore = page.hasMore
        if (page.nextOffset <= offset) break
        offset = page.nextOffset
    } while (hasMore && pages < 400 && tracks.size < 40_000)
    val missing = ((expected ?: tracks.size) - tracks.size - duplicates).coerceAtLeast(0)
    val omitted = maxOf(skipped, missing)
    return PlaylistCopyPreview(playlist, tracks.values.toList(), expected, omitted, duplicates, hasMore || omitted > 0)
}
