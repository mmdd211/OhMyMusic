package btm.m.auraplayer.ui

import btm.m.auraplayer.catalog.CatalogDiscovery
import btm.m.auraplayer.catalog.CatalogEntry
import btm.m.auraplayer.catalog.CatalogKind
import btm.m.auraplayer.catalog.MusicPlatform.NETEASE
import btm.m.auraplayer.catalog.MusicPlatform.QQ
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AggregateHomePageTest {
    @Test
    fun discoverySectionsResolveOnlyTheirOwnRoutes() {
        val routes = AggregateDiscoverySection.entries.map { it.route }
        assertEquals(routes.size, routes.distinct().size)
        AggregateDiscoverySection.entries.forEach { section ->
            assertEquals(section, aggregateDiscoverySectionFor(section.route))
        }
        assertNull(aggregateDiscoverySectionFor(AGGREGATE_DISCOVERY_ROUTE))
        assertNull(aggregateDiscoverySectionFor("${AggregateDiscoverySection.CHARTS.route}:extra"))
    }

    @Test
    fun discoveryRetryKeepsOtherPlatformResults() {
        val state = AggregateDiscoveryState(listOf(NETEASE, QQ))
        val qq = CatalogDiscovery(listOf(CatalogEntry(QQ, CatalogKind.PLAYLIST, "1", "QQ playlist")), emptyList(), emptyList(), failed = false)
        state.complete(QQ, state.load(QQ), qq)
        state.complete(NETEASE, state.load(NETEASE), null)

        state.retry(NETEASE)
        state.retry(QQ)

        assertTrue(state.load(NETEASE).loading)
        assertEquals(1, state.load(NETEASE).attempt)
        assertFalse(state.load(QQ).loading)
        assertEquals(0, state.load(QQ).attempt)
        assertEquals(listOf(qq), state.directories)
    }

    @Test
    fun featuredPrefersArtworkAndRemainingPlaylistsAlternateByPlatform() {
        val neteaseFeatured = CatalogEntry(NETEASE, CatalogKind.PLAYLIST, "1", "NetEase featured", artwork = "cover")
        val neteaseFirst = neteaseFeatured.copy(id = "2", title = "NetEase first", artwork = "")
        val neteaseLast = neteaseFeatured.copy(id = "3", title = "NetEase last")
        val qqFeatured = CatalogEntry(QQ, CatalogKind.PLAYLIST, "1", "QQ featured", artwork = "cover")
        val qqOther = qqFeatured.copy(id = "2", title = "QQ other")
        val sections = aggregatePlaylistSections(
            listOf(
                listOf(neteaseFirst, neteaseFeatured.copy(artwork = ""), neteaseFeatured, neteaseLast, neteaseLast),
                listOf(qqFeatured, qqOther),
            ),
        )

        assertEquals(listOf(neteaseFeatured, qqFeatured), sections.featured)
        assertEquals(listOf(neteaseFirst, qqOther, neteaseLast), sections.recommendations)
    }

    @Test
    fun oneAvailablePlatformCanFeatureAPlaylistWithoutArtwork() {
        val playlist = CatalogEntry(QQ, CatalogKind.PLAYLIST, "1", "QQ featured")

        val sections = aggregatePlaylistSections(listOf(emptyList(), listOf(playlist)))

        assertEquals(listOf(playlist), sections.featured)
        assertTrue(sections.recommendations.isEmpty())
        assertTrue(aggregatePlaylistSections(listOf(emptyList(), emptyList())).featured.isEmpty())
    }

    @Test
    fun retryPreservesPreviousContentThroughPartialAndTotalFailure() {
        val playlist = CatalogEntry(NETEASE, CatalogKind.PLAYLIST, "1", "Playlist")
        val oldChart = CatalogEntry(NETEASE, CatalogKind.CHART, "2", "Old chart")
        val newChart = oldChart.copy(id = "3", title = "New chart")
        val album = CatalogEntry(NETEASE, CatalogKind.ALBUM, "4", "Album")
        val previous = CatalogDiscovery(listOf(playlist), listOf(oldChart), listOf(album), failed = true)
        val retry = AggregateDiscoveryLoad(attempt = 1, discovery = previous)

        assertFalse(retry.failed)
        val partial = retry.complete(CatalogDiscovery(emptyList(), listOf(newChart), emptyList(), failed = true))
        assertTrue(partial.failed)
        val expected = previous.copy(charts = listOf(newChart))
        assertEquals(expected, partial.discovery)
        assertEquals(expected, partial.complete(null).discovery)

        val empty = CatalogDiscovery(emptyList(), emptyList(), emptyList(), failed = false)
        assertEquals(empty, partial.complete(empty).discovery)
        assertFalse(partial.complete(empty).failed)
    }
}
