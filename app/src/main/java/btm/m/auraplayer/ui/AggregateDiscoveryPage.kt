// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.CatalogDiscovery
import btm.m.auraplayer.catalog.CatalogEntry
import btm.m.auraplayer.catalog.CatalogKind
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.catalogResult
import btm.m.auraplayer.catalog.discover
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val AGGREGATE_DISCOVERY_ROUTE = "aggregate_discovery"

internal enum class AggregateDiscoverySection(val id: String) {
    FEATURED("featured"),
    RECOMMENDED("recommended"),
    CHARTS("charts"),
    NEW_ALBUMS("new-albums");

    val route: String get() = "$AGGREGATE_DISCOVERY_ROUTE:$id"

    fun title(): String = when (this) {
        FEATURED -> tr("aggregate_featured_playlists", "精选歌单")
        RECOMMENDED -> tr("recommended_playlists", "推荐歌单")
        CHARTS -> tr("charts", "排行榜")
        NEW_ALBUMS -> tr("aggregate_new_releases", "新发行")
    }
}

internal fun aggregateDiscoverySectionFor(route: String): AggregateDiscoverySection? =
    AggregateDiscoverySection.entries.firstOrNull { it.route == route }

internal data class AggregateDiscoveryLoad(
    val attempt: Int = 0,
    val loading: Boolean = true,
    val discovery: CatalogDiscovery? = null,
) {
    val failed: Boolean get() = !loading && discovery?.failed != false

    fun complete(next: CatalogDiscovery?): AggregateDiscoveryLoad {
        val previous = discovery
        val resolved = when {
            next == null -> previous?.copy(failed = true)
            next.failed && previous != null -> next.copy(
                playlists = next.playlists.ifEmpty { previous.playlists },
                charts = next.charts.ifEmpty { previous.charts },
                newAlbums = next.newAlbums.ifEmpty { previous.newAlbums },
            )
            else -> next
        }
        return copy(loading = false, discovery = resolved)
    }
}

internal class AggregateDiscoveryState(val platforms: List<MusicPlatform>) {
    private val loads = mutableStateMapOf<MusicPlatform, AggregateDiscoveryLoad>()

    fun load(platform: MusicPlatform): AggregateDiscoveryLoad = loads[platform] ?: AggregateDiscoveryLoad()

    fun complete(platform: MusicPlatform, load: AggregateDiscoveryLoad, result: CatalogDiscovery?) {
        loads[platform] = load.complete(result)
    }

    fun retry(platform: MusicPlatform) {
        val current = load(platform)
        if (current.failed) loads[platform] = current.copy(attempt = current.attempt + 1, loading = true)
    }

    val directories: List<CatalogDiscovery>
        get() = platforms.mapNotNull { loads[it]?.discovery }
}

@Composable
internal fun rememberAggregateDiscovery(model: AuraViewModel, active: Boolean): AggregateDiscoveryState {
    val catalog = model.app.publicCatalog
    val cloudEnabled = model.cloudEnabled
    val state = remember(catalog, cloudEnabled) {
        AggregateDiscoveryState(if (cloudEnabled) catalog.providers.map { it.platform } else emptyList())
    }
    if (active) state.platforms.forEach { platform ->
        val load = state.load(platform)
        if (load.loading) LaunchedEffect(state, platform, load.attempt) {
            val result = catalogResult { catalog.discover(platform, refresh = load.attempt > 0) }
            state.complete(platform, load, result.getOrNull())
        }
    }
    return state
}

@Composable
internal fun AggregateDiscoveryPage(
    section: AggregateDiscoverySection?,
    state: AggregateDiscoveryState,
    padding: PaddingValues,
    open: (String) -> Unit,
) {
    if (section == null) {
        Column(pageContentModifier().padding(padding)) {
            Text(tr("aggregate_detail_unavailable", "目录详情不可用"))
        }
        return
    }
    val directories = state.directories
    val playlists = aggregatePlaylistSections(directories.map { it.playlists })
    val featured = if (section == AggregateDiscoverySection.FEATURED) playlists.featured else emptyList()
    val entries = when (section) {
        AggregateDiscoverySection.FEATURED, AggregateDiscoverySection.RECOMMENDED -> playlists.recommendations
        AggregateDiscoverySection.CHARTS -> directories.flatMap { it.charts }.distinctBy(CatalogEntry::key)
        AggregateDiscoverySection.NEW_ALBUMS -> directories.flatMap { it.newAlbums }.distinctBy(CatalogEntry::key)
    }
    val platforms = when (section) {
        AggregateDiscoverySection.CHARTS, AggregateDiscoverySection.NEW_ALBUMS ->
            state.platforms.filter { it == MusicPlatform.NETEASE }
        else -> state.platforms
    }
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(featured, key = CatalogEntry::key) { AggregateDiscoveryListItem(it, open) }
        if (featured.isNotEmpty() && entries.isNotEmpty()) item("recommendations-heading") {
            HomeSectionHeader(AggregateDiscoverySection.RECOMMENDED.title())
        }
        items(entries, key = CatalogEntry::key) { AggregateDiscoveryListItem(it, open) }
        aggregateDiscoveryStatus(state, platforms, showLoading = true)
        if (featured.isEmpty() && entries.isEmpty() && platforms.none { state.load(it).loading || state.load(it).failed }) {
            item("empty") {
                Text(
                    if (state.platforms.isEmpty()) tr("aggregate_cloud_disabled", "云端功能已关闭")
                    else tr("aggregate_discovery_no_content", "暂无公开发现内容"),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun AggregateDiscoveryListItem(entry: CatalogEntry, open: (String) -> Unit) {
    val detail = if (entry.kind == CatalogKind.CHART) chartFrequencyText(entry.subtitle) else entry.subtitle
    val summary = listOf(platformName(entry.platform), detail).filter { it.isNotBlank() }.joinToString(" · ")
    CloudHomeListItem(entry.title, entry.artwork, summary) { open(entry.route()) }
}

internal fun LazyListScope.aggregateDiscoveryStatus(
    state: AggregateDiscoveryState,
    platforms: List<MusicPlatform> = state.platforms,
    padding: PaddingValues = PaddingValues(0.dp),
    showLoading: Boolean = false,
) {
    platforms.forEach { platform ->
        val load = state.load(platform)
        if (load.failed) item(key = "retry:${platform.lxId}") {
            Box(Modifier.fillMaxWidth().padding(padding), contentAlignment = Alignment.CenterStart) {
                GlassDialogButton({ state.retry(platform) }) {
                    Text(tr("aggregate_discovery_retry", "%s 加载失败，点击重试").format(platformName(platform)))
                }
            }
        } else if (showLoading && load.loading) item(key = "loading:${platform.lxId}") {
            CloudPagingFooter(loading = true, failed = false, detail = platformName(platform)) {}
        }
    }
}
