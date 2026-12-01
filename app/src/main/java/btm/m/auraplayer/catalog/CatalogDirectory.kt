package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.CloudPage
import btm.m.auraplayer.data.NeteaseChartCatalog
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.library.LibraryBookmark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal enum class CatalogKind { PLAYLIST, CHART, ALBUM, ARTIST }

internal data class CatalogEntry(
    val platform: MusicPlatform,
    val kind: CatalogKind,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val artwork: String = "",
) {
    val key: String get() = "${platform.lxId}:${kind.name}:$id"

    fun bookmark() = LibraryBookmark(
        if (kind == CatalogKind.CHART) "playlist" else kind.name.lowercase(),
        platform.lxId, id, title,
    )
}

internal data class CatalogSearchPage(
    val songs: List<Song> = emptyList(),
    val entries: List<CatalogEntry> = emptyList(),
    val nextOffset: Int,
    val hasMore: Boolean,
)

internal data class CatalogDiscovery(
    val playlists: List<CatalogEntry>,
    val charts: List<CatalogEntry>,
    val newAlbums: List<CatalogEntry>,
    val failed: Boolean,
)

internal data class CatalogDetail(
    val title: String,
    val tracks: CloudPage<Song> = CloudPage(emptyList(), 0, false),
    val entries: List<CatalogEntry> = emptyList(),
)

internal fun Song.catalogEntry(kind: CatalogKind): CatalogEntry? {
    val platform = trackRef()?.platform ?: return null
    val id = when (kind) {
        CatalogKind.ALBUM -> if (platform == MusicPlatform.QQ) qqAlbumMid else albumId.takeIf { it > 0 }?.toString().orEmpty()
        CatalogKind.ARTIST -> if (platform == MusicPlatform.QQ) qqArtistMid else artistId.takeIf { it > 0 }?.toString().orEmpty()
        else -> return null
    }
    val label = if (kind == CatalogKind.ALBUM) album else artist.substringBefore(" / ")
    if (id.isBlank() || label.isBlank()) return null
    return CatalogEntry(platform, kind, id, label, if (kind == CatalogKind.ALBUM) artist else "", artwork)
}

internal suspend fun PublicCatalog.search(platform: MusicPlatform, query: String, category: SearchCategory, offset: Int): CatalogSearchPage {
    requireOnline()
    require(query.length in 1..140 && offset >= 0)
    require(category in setOf(SearchCategory.SONG, SearchCategory.ALBUM, SearchCategory.ARTIST))
    val provider = providers.firstOrNull { it.platform == platform } ?: error("Directory not connected")
    if (category == SearchCategory.SONG || platform == MusicPlatform.QQ) {
        val page = provider.songs(query, offset, 30)
        if (category == SearchCategory.SONG) return CatalogSearchPage(songs = page.items, nextOffset = page.nextOffset, hasMore = page.hasMore)
        val kind = if (category == SearchCategory.ALBUM) CatalogKind.ALBUM else CatalogKind.ARTIST
        return CatalogSearchPage(
            entries = page.items.mapNotNull { it.catalogEntry(kind) }.distinctBy(CatalogEntry::key),
            nextOffset = page.nextOffset, hasMore = page.hasMore,
        )
    }
    val page = netease.searchCategory(query, category, offset)
    val kind = if (category == SearchCategory.ALBUM) CatalogKind.ALBUM else CatalogKind.ARTIST
    return CatalogSearchPage(entries = page.items.filter { it.id > 0 }.map {
        CatalogEntry(platform, kind, it.id.toString(), it.title, it.subtitle, it.artwork)
    }, nextOffset = page.nextOffset, hasMore = page.hasMore)
}

internal suspend fun PublicCatalog.discover(platform: MusicPlatform, refresh: Boolean): CatalogDiscovery = coroutineScope {
    requireOnline()
    when (platform) {
        MusicPlatform.QQ -> {
            val playlists = catalogResult {
                qq.recommendedPlaylists(refresh).map {
                    CatalogEntry(platform, CatalogKind.PLAYLIST, it.id.toString(), it.name, artwork = it.artwork)
                }
            }
            CatalogDiscovery(playlists.getOrDefault(emptyList()), emptyList(), emptyList(), playlists.isFailure)
        }
        MusicPlatform.NETEASE -> {
            val playlists = async {
                catalogResult { netease.recommendedPlaylists(limit = 12, personalized = false).map {
                    CatalogEntry(platform, CatalogKind.PLAYLIST, it.actionId.toString(), it.title, it.subtitle, it.artwork)
                } }
            }
            val charts = async {
                catalogResult {
                    val metadata = netease.toplistMetaMap(refresh)
                    val preferred = NeteaseChartCatalog.featuredSpecs.map { it.id }
                    val ordered = (preferred + metadata.keys).distinct().mapNotNull(metadata::get).take(24)
                    ordered.map { CatalogEntry(platform, CatalogKind.CHART, it.id.toString(), it.name, it.updateFrequency, it.artwork) }
                }
            }
            val albums = async {
                catalogResult { netease.discoverAlbums(limit = 8).map {
                    CatalogEntry(platform, CatalogKind.ALBUM, it.actionId.toString(), it.title, it.subtitle, it.artwork)
                } }
            }
            val lists = playlists.await()
            val rankings = charts.await()
            val releases = albums.await()
            CatalogDiscovery(lists.getOrDefault(emptyList()), rankings.getOrDefault(emptyList()),
                releases.getOrDefault(emptyList()), lists.isFailure || rankings.isFailure || releases.isFailure)
        }
        else -> error("Directory not connected")
    }
}

internal suspend fun PublicCatalog.detail(entry: CatalogEntry, offset: Int): CatalogDetail {
    requireOnline()
    require(offset >= 0)
    return when (entry.platform) {
        MusicPlatform.NETEASE -> {
            val id = entry.id.toLong()
            when (entry.kind) {
                CatalogKind.PLAYLIST, CatalogKind.CHART -> CatalogDetail(entry.title, netease.playlistSongs(id, offset))
                CatalogKind.ALBUM -> netease.albumPage(id).let { CatalogDetail(it.title.ifBlank { entry.title }, it.page) }
                CatalogKind.ARTIST -> netease.artistPage(id, offset).let { result ->
                    CatalogDetail(result.title.ifBlank { entry.title }, result.page, result.info?.albums.orEmpty().map {
                        CatalogEntry(entry.platform, CatalogKind.ALBUM, it.id.toString(), it.title, it.artist, it.artwork)
                    })
                }
            }
        }
        MusicPlatform.QQ -> when (entry.kind) {
            CatalogKind.PLAYLIST -> CatalogDetail(entry.title, qq.playlistSongs(entry.id.toLong(), offset = offset))
            CatalogKind.ALBUM -> qq.albumTracks(entry.id).let { CatalogDetail(entry.title, CloudPage(it, it.size, false)) }
            CatalogKind.ARTIST -> qq.artistAlbums(entry.id, offset).let { result ->
                CatalogDetail(entry.title, CloudPage(emptyList(), result.nextOffset, result.hasMore, result.total),
                    result.items.map {
                        CatalogEntry(entry.platform, CatalogKind.ALBUM, it.platformId.ifBlank { it.id.toString() }, it.title, it.artist, it.artwork)
                    })
            }
            CatalogKind.CHART -> error("Chart directory not connected")
        }
        else -> error("Directory not connected")
    }
}

internal suspend fun <T> catalogResult(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
