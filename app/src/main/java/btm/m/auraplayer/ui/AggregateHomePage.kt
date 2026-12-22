// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.catalog.CatalogEntry
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.catalogResult
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.library.LibraryTrack
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class AggregatePlaylistSections(
    val featured: List<CatalogEntry>,
    val recommendations: List<CatalogEntry>,
)

internal fun aggregatePlaylistSections(byPlatform: List<List<CatalogEntry>>): AggregatePlaylistSections {
    val featured = byPlatform.mapNotNull { entries ->
        entries.firstOrNull { it.artwork.isNotBlank() } ?: entries.firstOrNull()
    }
    val featuredKeys = featured.mapTo(hashSetOf(), CatalogEntry::key)
    val remaining = byPlatform.map { entries ->
        entries.filterNot { it.key in featuredKeys }.distinctBy(CatalogEntry::key)
    }
    val rowCount = remaining.maxOfOrNull { it.size } ?: 0
    val recommendations = (0 until rowCount).flatMap { index ->
        remaining.mapNotNull { it.getOrNull(index) }
    }
    return AggregatePlaylistSections(featured, recommendations)
}

@Composable
internal fun AggregateHomePage(
    model: AuraViewModel,
    discovery: AggregateDiscoveryState,
    padding: PaddingValues,
    open: (String) -> Unit,
) {
    val directories = discovery.directories
    val playlists = aggregatePlaylistSections(directories.map { it.playlists })
    val featuredByPlatform = playlists.featured.associateBy { it.platform }
    val featuredSlots = discovery.platforms.filter { platform ->
        platform in featuredByPlatform || discovery.load(platform).loading
    }
    val charts = directories.flatMap { it.charts }.distinctBy(CatalogEntry::key)
    val albums = directories.flatMap { it.newAlbums }.distinctBy(CatalogEntry::key)
    val direction = LocalLayoutDirection.current
    val startPadding = padding.calculateStartPadding(direction)
    val endPadding = padding.calculateEndPadding(direction)
    val horizontalPadding = PaddingValues(start = startPadding, end = endPadding)
    val openEntry: (CatalogEntry) -> Unit = { open(it.route()) }

    LazyColumn(
        modifier = pageContentModifier(),
        contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (featuredSlots.isNotEmpty()) item("featured") {
            AggregateHomeSection(AggregateDiscoverySection.FEATURED, horizontalPadding, open) {
                BoxWithConstraints {
                    val fraction = if (featuredSlots.size > 1) .82f else 1f
                    val cardWidth = ((maxWidth - startPadding - endPadding) * fraction).coerceIn(1.dp, 400.dp)
                    LazyRow(contentPadding = horizontalPadding, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(featuredSlots, key = { it.lxId }) { platform ->
                            val entry = featuredByPlatform[platform]
                            val card = Modifier.width(cardWidth).height(196.dp)
                            if (entry != null) {
                                CloudFeatureCard(entry.title, entry.artwork, card, subtitle = platformName(platform)) {
                                    openEntry(entry)
                                }
                            } else {
                                Box(
                                    card.clip(RoundedCornerShape(18.dp)).background(MiuixTheme.colorScheme.surfaceContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${platformName(platform)} · ${tr("loading", "加载中…")}",
                                        Modifier.padding(12.dp),
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        style = MiuixTheme.textStyles.body2,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item("recent") {
            AggregateRecentTracks(model, horizontalPadding) {
                open("$PERSONAL_COLLECTION_ROUTE:recent")
            }
        }

        discoveryRow(AggregateDiscoverySection.RECOMMENDED, playlists.recommendations, horizontalPadding, open) {
            AggregateCoverTile(it) { openEntry(it) }
        }
        discoveryRow(AggregateDiscoverySection.CHARTS, charts, horizontalPadding, open) {
            AggregateChartTile(it) { openEntry(it) }
        }
        discoveryRow(AggregateDiscoverySection.NEW_ALBUMS, albums, horizontalPadding, open) {
            AggregateCoverTile(it, artist = it.subtitle) { openEntry(it) }
        }

        aggregateDiscoveryStatus(discovery, padding = horizontalPadding)
        if (model.cloudEnabled && discovery.platforms.none { discovery.load(it).loading || discovery.load(it).failed } &&
            playlists.featured.isEmpty() && charts.isEmpty() && albums.isEmpty()
        ) item("empty") {
            Text(
                tr("aggregate_discovery_no_content", "暂无公开发现内容"),
                Modifier.padding(horizontalPadding),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun AggregateRecentTracks(model: AuraViewModel, padding: PaddingValues, openHistory: () -> Unit) {
    val library = model.personalLibrary
    val revision by library.revision.collectAsState()
    val tracks by produceState(emptyList<LibraryTrack>(), library, revision) {
        catalogResult { library.recentTracks(limit = 18) }.onSuccess { value = it }
    }
    val playable = rememberPlayableLibraryTracks(model, tracks)
    val songsByKey = remember(playable) { playable.toMap() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.padding(padding)) {
            HomeSectionHeader(tr("recently_played", "最近播放"), arrow = true, onClick = openHistory)
        }
        if (tracks.isNotEmpty()) {
            val columns = tracks.chunked(minOf(3, (tracks.size + 1) / 2))
            val direction = LocalLayoutDirection.current
            val columnSpacing = 12.dp
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val contentWidth = maxWidth - padding.calculateStartPadding(direction) - padding.calculateEndPadding(direction)
                val columnWidth = ((contentWidth - columnSpacing) / 2).coerceAtLeast(1.dp)
                LazyRow(contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(columnSpacing)) {
                    items(columns) { column ->
                        Column(Modifier.width(columnWidth), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            column.forEach { track ->
                                val song = songsByKey[track.key]
                                val selected = song != null && model.current?.key == song.key
                                AggregateRecentTrack(track, song, selected, Modifier.fillMaxWidth()) {
                                    val start = playable.indexOfFirst { it.first == track.key }
                                    if (start >= 0) model.play(playable.map { it.second }, start)
                                    else openHistory()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AggregateRecentTrack(
    track: LibraryTrack,
    song: Song?,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val artwork = song?.artwork.orEmpty().ifBlank { track.artwork }
    val artist = song?.artist.orEmpty().ifBlank { track.artist }
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Artwork(
            artwork, Modifier.size(36.dp), cornerRadius = 8.dp,
            adaptIrregular = false, useLocalThumbnail = track.ref.platform == MusicPlatform.LOCAL,
        )
        Column(Modifier.weight(1f)) {
            Text(
                song?.title ?: track.title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium,
                color = if (selected) colors.primary else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (artist.isNotBlank()) {
                Text(
                    artist, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun LazyListScope.discoveryRow(
    section: AggregateDiscoverySection,
    entries: List<CatalogEntry>,
    padding: PaddingValues,
    open: (String) -> Unit,
    tile: @Composable (CatalogEntry) -> Unit,
) {
    if (entries.isEmpty()) return
    item(section.id) {
        AggregateHomeSection(section, padding, open) {
            LazyRow(contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(entries, key = CatalogEntry::key) { tile(it) }
            }
        }
    }
}

@Composable
private fun AggregateHomeSection(
    section: AggregateDiscoverySection,
    padding: PaddingValues,
    open: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(padding)) {
            HomeSectionHeader(section.title(), arrow = true) { open(section.route) }
        }
        content()
    }
}

@Composable
private fun AggregateCoverTile(entry: CatalogEntry, artist: String = "", onClick: () -> Unit) {
    Column(
        Modifier.width(124.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick),
    ) {
        Artwork(entry.artwork, Modifier.fillMaxWidth().aspectRatio(1f), cornerRadius = 14.dp, adaptIrregular = false)
        Text(
            entry.title, Modifier.padding(top = 7.dp),
            style = MiuixTheme.textStyles.body2, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (artist.isNotBlank()) {
            Text(
                artist, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            platformName(entry.platform),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AggregateChartTile(entry: CatalogEntry, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val coverTheme = rememberHomeBannerTheme(entry.artwork)
    val tint = if (coverTheme.isCustom) coverTheme.accent else colors.primary
    val frequency = chartFrequencyText(entry.subtitle)
    SeamlessCard(
        modifier = Modifier.width(228.dp),
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(12.dp),
        colors = CardDefaults.defaultColors(color = lerp(colors.surfaceContainer, tint, .09f)),
        showIndication = true,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Artwork(entry.artwork, Modifier.size(60.dp), cornerRadius = 12.dp, adaptIrregular = false)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (frequency.isNotBlank()) {
                    Text(frequency, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(platformName(entry.platform), style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
