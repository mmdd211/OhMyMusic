package btm.m.auraplayer.catalog

import android.net.Uri
import btm.m.auraplayer.data.CloudPage
import btm.m.auraplayer.data.NeteaseApi
import btm.m.auraplayer.data.QqMusicApi
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

internal interface CatalogProvider {
    val platform: MusicPlatform
    suspend fun songs(query: String, offset: Int, pageSize: Int): CloudPage<Song>
}

internal data class CatalogMatch(val song: Song, val recording: Recording, val confidence: RecordingMatch) {
    val choice: String get() = "alternate:" + recording.ref.platform.lxId + ":" + recording.ref.id

    fun uri(
        original: Uri,
        level: String,
        useAccount: Boolean,
    ): Uri {
        val native = Uri.parse(song.uri).buildUpon().clearQuery()
            .appendQueryParameter("quality", level)
            .appendQueryParameter("ohmyStandalone", "1")
            .appendQueryParameter("ohmyCandidateAccount", if (useAccount) "1" else "0")
        if (original.getQueryParameter("manual") == "1") native.appendQueryParameter("manual", "1")
        return native.build()
    }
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
    private val lock = Mutex()
    private val matches = LinkedHashMap<Recording, Pair<Long, List<CatalogMatch>>>()

    suspend fun findOtherPlatforms(recording: Recording): List<CatalogMatch> = lock.withLock {
        if (!online() || recording.title.isBlank() || recording.artist.isBlank()) return@withLock emptyList()
        val now = android.os.SystemClock.elapsedRealtime()
        matches[recording]?.takeIf { now - it.first <= 120_000 }?.let { return@withLock it.second }
        val target = providers.firstOrNull { it.platform != recording.ref.platform } ?: return@withLock emptyList()
        val query = (recording.title + " " + recording.artist.substringBefore('/').trim()).take(140)
        val result = try {
            target.songs(query, 0, 24).items.mapNotNull { song ->
                val candidate = song.recording() ?: return@mapNotNull null
                val match = compareRecordings(recording, candidate)
                if (match == RecordingMatch.NONE) null else CatalogMatch(song, candidate, match)
            }.distinctBy { it.recording.ref }.sortedBy { it.confidence.ordinal }.take(8)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            emptyList()
        }
        if (result.isNotEmpty()) {
            if (matches.size >= 128) matches.keys.firstOrNull()?.let(matches::remove)
            matches[recording] = now to result
        }
        result
    }
}
