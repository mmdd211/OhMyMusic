package btm.m.auraplayer.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.CatalogDetail
import btm.m.auraplayer.catalog.CatalogDiscovery
import btm.m.auraplayer.catalog.CatalogEntry
import btm.m.auraplayer.catalog.CatalogKind
import btm.m.auraplayer.catalog.CatalogSearchPage
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.catalogResult
import btm.m.auraplayer.catalog.detail
import btm.m.auraplayer.catalog.discover
import btm.m.auraplayer.catalog.search
import btm.m.auraplayer.catalog.trackRef
import btm.m.auraplayer.data.AGGREGATE_HOME
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.homeContentSources
import btm.m.auraplayer.library.LibraryBookmark
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.icon.symbol.Layers

internal const val AGGREGATE_SEARCH_ROUTE = "aggregate_search"
internal const val CATALOG_DETAIL_ROUTE = "public_catalog"

internal fun CatalogEntry.route(): String =
    listOf(CATALOG_DETAIL_ROUTE, platform.lxId, kind.name, Uri.encode(id), Uri.encode(title.take(160))).joinToString(":")

internal fun catalogEntryForRoute(route: String): CatalogEntry? {
    val parts = route.split(':', limit = 5)
    if (parts.size != 5 || parts.first() != CATALOG_DETAIL_ROUTE) return null
    val platform = MusicPlatform.fromLxId(parts[1]) ?: return null
    val kind = CatalogKind.entries.firstOrNull { it.name == parts[2] } ?: return null
    val id = Uri.decode(parts[3])
    if (id.length !in 1..80 || !id.all(Char::isLetterOrDigit)) return null
    if (platform == MusicPlatform.NETEASE && id.toLongOrNull()?.let { it > 0 } != true) return null
    return CatalogEntry(platform, kind, id, Uri.decode(parts[4]).take(160))
}

internal fun LibraryBookmark.catalogEntry(): CatalogEntry? {
    val platform = MusicPlatform.fromLxId(platform) ?: return null
    val kind = CatalogKind.entries.firstOrNull { it.name.equals(type, true) } ?: return null
    if (platform !in setOf(MusicPlatform.NETEASE, MusicPlatform.QQ)) return null
    return CatalogEntry(platform, kind, id, name)
}

internal fun homeModeLabel(mode: String): String = when (mode) {
    AGGREGATE_HOME -> tr("aggregate_music", "聚合音乐")
    "netease" -> tr("netease", "网易云音乐")
    "qq" -> tr("qq_music", "QQ音乐")
    else -> tr("home_content_local", "本地")
}

@Composable
internal fun MusicModeMenu(model: AuraViewModel) {
    val backdrop = LocalToolbarBackdrop.current
    val modes = homeContentSources.map { mode ->
        DropdownItem(homeModeLabel(mode), selected = model.homeMode == mode, onClick = { model.selectHomeMode(mode) })
    }
    GlassIconDropdownMenu(DropdownEntry(modes), backdrop, trigger = { click, _ ->
        GlassToolbarIconButton(MiuixIcons.Symbol.Layers.toImageVector(), tr("music_mode", "音乐模式"), onClick = click)
    })
}

@Composable
internal fun AggregateHomePage(model: AuraViewModel, padding: PaddingValues, open: (String) -> Unit) {
    val catalog = model.app.publicCatalog
    val platforms = remember(catalog) { catalog.providers.map { it.platform } }
    val discovery = remember { mutableStateMapOf<MusicPlatform, Result<CatalogDiscovery>>() }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh, model.cloudEnabled) {
        discovery.clear()
        if (!model.cloudEnabled) return@LaunchedEffect
        coroutineScope {
            platforms.forEach { platform ->
                launch { discovery[platform] = catalogResult { catalog.discover(platform, refresh > 0) } }
            }
        }
    }
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Group(tr("aggregate_music", "聚合音乐")) {
                Preference(tr("aggregate_search", "多平台搜索"), tr("aggregate_search_summary", "按平台或同时搜索已接入的目录")) { open(AGGREGATE_SEARCH_ROUTE) }
                Preference(tr("personal_library", "独立音乐库")) { open(PERSONAL_LIBRARY_ROUTE) }
                Preference(tr("recently_played", "最近播放")) { open("$PERSONAL_COLLECTION_ROUTE:recent") }
            }
        }
        platforms.forEach { platform ->
            val result = discovery[platform]
            val data = result?.getOrNull()
            val label = platformName(platform)
            if (data != null) {
                if (data.charts.isNotEmpty()) item(key = "charts:${platform.lxId}") {
                    Group(tr("aggregate_charts", "%s 排行榜").format(label)) {
                        data.charts.forEach { entry -> CatalogRow(entry, open) }
                    }
                }
                if (data.newAlbums.isNotEmpty()) item(key = "releases:${platform.lxId}") {
                    Group(tr("aggregate_releases", "%s 新发行").format(label)) {
                        data.newAlbums.forEach { entry -> CatalogRow(entry, open) }
                    }
                }
                if (data.playlists.isNotEmpty()) item(key = "recommended:${platform.lxId}") {
                    Group(tr("aggregate_recommendations", "%s 公开推荐歌单").format(label)) {
                        data.playlists.forEach { entry -> CatalogRow(entry, open) }
                    }
                }
            }
            if (result == null || result.isFailure || data?.failed == true) item(key = "status:${platform.lxId}") {
                CloudPagingFooter(result == null, result?.isFailure == true || data?.failed == true, label) { refresh++ }
            } else if (data != null && data.playlists.isEmpty() && data.newAlbums.isEmpty() && data.charts.isEmpty()) item(key = "status:${platform.lxId}") {
                Preference(tr("aggregate_discovery_empty", "%s 暂无公开发现内容").format(label)) { refresh++ }
            }
        }
        item {
            Text(tr("aggregate_unavailable", "QQ音乐的排行榜和新发行暂未接入。酷狗、酷我及咪咕目录暂不可用。"),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}

private data class SearchResults(
    val songs: List<Song> = emptyList(),
    val entries: List<CatalogEntry> = emptyList(),
    val offset: Int = 0,
    val hasMore: Boolean = false,
    val failed: Boolean = false,
) {
    fun append(next: CatalogSearchPage) = SearchResults(
        (songs + next.songs).distinctBy { it.trackRef() },
        (entries + next.entries).distinctBy(CatalogEntry::key),
        next.nextOffset,
        next.hasMore && next.nextOffset > offset,
    )
}

@Composable
internal fun AggregateSearchPage(model: AuraViewModel, padding: PaddingValues, open: (String) -> Unit) {
    val catalog = model.app.publicCatalog
    val platforms = remember(catalog) { catalog.providers.map { it.platform } }
    val categories = remember { listOf(SearchCategory.SONG, SearchCategory.ARTIST, SearchCategory.ALBUM) }
    var query by rememberSaveable { mutableStateOf("") }
    var platformIndex by rememberSaveable { mutableIntStateOf(0) }
    var categoryIndex by rememberSaveable { mutableIntStateOf(0) }
    val platform = platforms.getOrNull(platformIndex - 1)
    val category = categories[categoryIndex.coerceIn(categories.indices)]
    val active = if (platform == null) platforms else listOf(platform)
    val phrase = query.trim()
    val result = remember(phrase, platform, category, model.cloudEnabled) { mutableStateMapOf<MusicPlatform, SearchResults>() }
    val pending = remember(phrase, platform, category, model.cloudEnabled) { mutableStateMapOf<MusicPlatform, Boolean>() }
    val pageNumbers = remember(phrase, platform, category, model.cloudEnabled) { mutableStateMapOf<MusicPlatform, Int>() }

    active.forEach { provider ->
        LaunchedEffect(phrase, active, category, model.cloudEnabled, pageNumbers[provider] ?: 0) {
            if (phrase.isBlank() || !model.cloudEnabled) return@LaunchedEffect
            val previous = result[provider] ?: SearchResults()
            pending[provider] = true
            try {
                if (previous.offset == 0 && !previous.failed) delay(300)
                result[provider] = catalogResult { catalog.search(provider, phrase, category, previous.offset) }
                    .fold(previous::append) { previous.copy(failed = true) }
            } finally {
                pending[provider] = false
            }
        }
    }
    val queue = remember(active.map { result[it] }) {
        active.flatMap { result[it]?.songs.orEmpty() }.map(model::standaloneSong)
    }

    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            AuraTextField(query, { query = it.take(140) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                label = tr("aggregate_search_hint", "搜索歌曲、歌手或专辑"), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
            Group(tr("search", "搜索")) {
                GlassDropdownPreference(tr("aggregate_search_provider", "搜索平台"),
                    listOf(tr("aggregate_all_platforms", "全部已接入平台")) + platforms.map(::platformName),
                    platformIndex, backdrop = LocalToolbarBackdrop.current) { platformIndex = it }
                GlassDropdownPreference(tr("aggregate_search_category", "搜索类型"),
                    listOf(tr("song", "歌曲"), tr("artist", "艺术家"), tr("album", "专辑")),
                    categoryIndex, backdrop = LocalToolbarBackdrop.current) { categoryIndex = it }
                if (category != SearchCategory.SONG && MusicPlatform.QQ in active) {
                    Text(tr("aggregate_qq_entities", "QQ音乐的歌手和专辑来自相关曲目的目录信息。"),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
        }
        if (!model.cloudEnabled) item {
            CatalogStatus(tr("aggregate_cloud_disabled", "云端功能已关闭"))
        }
        if (phrase.isNotBlank() && model.cloudEnabled) active.forEach { provider ->
            val page = result[provider]
            item(key = "search-heading:${provider.lxId}") { CatalogStatus(platformName(provider)) }
            items(page?.songs.orEmpty(), key = { it.trackRef()?.toString() ?: it.key }) { song ->
                val standalone = model.standaloneSong(song)
                SongRow(standalone, model, {
                    model.play(queue, queue.indexOfFirst { it.trackRef() == song.trackRef() }, fromSearch = true)
                })
            }
            items(page?.entries.orEmpty(), key = CatalogEntry::key) { entry -> CatalogRow(entry, open) }
            item(key = "search-status:${provider.lxId}") {
                val load = { pageNumbers[provider] = (pageNumbers[provider] ?: 0) + 1 }
                when {
                    pending[provider] == true || page == null -> CloudPagingFooter(true, false, platformName(provider)) {}
                    page.failed -> CloudPagingFooter(false, true, platformName(provider), load)
                    page.hasMore -> Preference(tr("load_more", "加载更多")) { load() }
                    page.songs.isEmpty() && page.entries.isEmpty() -> CatalogStatus(tr("aggregate_search_empty", "没有匹配的结果"))
                }
            }
        }
    }
}

@Composable
internal fun PublicCatalogPage(model: AuraViewModel, entry: CatalogEntry?, padding: PaddingValues, open: (String) -> Unit) {
    if (entry == null || !model.cloudEnabled) {
        Column(pageContentModifier().padding(padding)) {
            CatalogStatus(tr("aggregate_detail_unavailable", "目录详情不可用"))
        }
        return
    }
    val catalog = model.app.publicCatalog
    val scope = rememberCoroutineScope()
    var page by remember(entry) { mutableStateOf<CatalogDetail?>(null) }
    var loading by remember(entry) { mutableStateOf(true) }
    var failed by remember(entry) { mutableStateOf(false) }
    var bookFailed by remember(entry) { mutableStateOf(false) }
    var request by remember(entry) { mutableIntStateOf(0) }
    var writingBookmark by remember(entry) { mutableStateOf(false) }
    val (snapshot, _) = rememberPersonalSnapshot(model)
    val bookmark = remember(entry) { entry.bookmark() }
    val saved = snapshot?.bookmarks?.any { it.key == bookmark.key } == true
    LaunchedEffect(entry, request) {
        val old = page
        val offset = old?.tracks?.nextOffset ?: 0
        loading = true
        failed = false
        try {
            catalogResult { catalog.detail(entry, offset) }.fold(
                onSuccess = { next ->
                    page = next.copy(
                        tracks = next.tracks.copy(
                            items = (old?.tracks?.items.orEmpty() + next.tracks.items).distinctBy { it.trackRef() },
                            hasMore = next.tracks.hasMore && next.tracks.nextOffset > offset,
                        ),
                        entries = (old?.entries.orEmpty() + next.entries).distinctBy(CatalogEntry::key),
                    )
                },
                onFailure = { failed = true },
            )
        } finally { loading = false }
    }
    val songs = remember(page?.tracks?.items) { page?.tracks?.items.orEmpty().map(model::standaloneSong) }
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Group(page?.title ?: entry.title) {
                Preference(
                    if (saved) tr("library_delete_bookmark", "取消独立目录收藏") else tr("library_add_bookmark", "添加到独立目录收藏"),
                    summary = platformName(entry.platform), enabled = snapshot != null && !writingBookmark,
                ) {
                    writingBookmark = true
                    scope.launch {
                        try {
                            bookFailed = catalogResult { model.personalLibrary.toggleBookmark(bookmark) }.isFailure
                        } finally { writingBookmark = false }
                    }
                }
                if (bookFailed) CatalogStatus(tr("library_action_failed", "操作失败，请重试"))
            }
        }
        if (page?.entries?.isNotEmpty() == true) item { CatalogStatus(tr("albums", "专辑")) }
        items(page?.entries.orEmpty(), key = CatalogEntry::key) { CatalogRow(it, open) }
        items(songs, key = { it.trackRef()?.toString() ?: it.key }) { song ->
            SongRow(song, model, { model.play(songs, songs.indexOf(song)) })
        }
        item {
            when {
                failed -> CloudPagingFooter(false, true) { request++ }
                loading -> CloudPagingFooter(true, false) {}
                page?.tracks?.hasMore == true -> Preference(tr("load_more", "加载更多")) { request++ }
                page?.tracks?.total?.let { it > songs.size && entry.kind == CatalogKind.PLAYLIST } == true ->
                    CatalogStatus(tr("aggregate_tracks_incomplete", "平台只返回部分歌曲"))
                songs.isEmpty() && page?.entries.isNullOrEmpty() -> CatalogStatus(tr("library_tracks_empty", "暂无曲目"))
            }
        }
    }
}

@Composable
private fun CatalogRow(entry: CatalogEntry, open: (String) -> Unit) {
    BasicComponent(
        title = entry.title,
        summary = entry.subtitle.ifBlank { platformName(entry.platform) },
        startAction = { Artwork(entry.artwork, Modifier.padding(end = 12.dp).size(46.dp), cornerRadius = ListArtworkCornerRadius) },
        onClick = { open(entry.route()) },
    )
}

@Composable
private fun CatalogStatus(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
}
