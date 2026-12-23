package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.AGGREGATE_HOME
import btm.m.auraplayer.data.NeteaseApi
import btm.m.auraplayer.data.QqMusicApi
import btm.m.auraplayer.data.REMEMBER_HOME
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.startupHomeContent
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class CatalogDirectoryTest {
    @Test
    fun startupPreferencePreservesOldAndRememberedModes() {
        assertEquals(AGGREGATE_HOME, startupHomeContent(AGGREGATE_HOME, "qq"))
        assertEquals(AGGREGATE_HOME, startupHomeContent(REMEMBER_HOME, AGGREGATE_HOME))
        assertEquals("netease", startupHomeContent(REMEMBER_HOME, "cloud"))
        assertEquals("local", startupHomeContent(null, "unknown"))
        assertEquals("workshop:server", startupHomeContent(REMEMBER_HOME, "workshop:server"))
        assertEquals("local", startupHomeContent(REMEMBER_HOME, "workshop:"))
    }

    @Test
    fun anonymousDirectoryKeepsNativeIdsAndEachPlatformsResults() = runBlocking {
        MockWebServer().use { netease ->
            MockWebServer().use { qq ->
                netease.enqueue(json("""{"code":200,"result":{"songs":[{"id":42,"name":"Test song","ar":[{"id":32,"name":"Demo Artist"}],"al":{"id":33,"name":"Demo Album"},"dt":122000}]}}"""))
                qq.enqueue(json("""{"result":100,"data":{"list":[{"songid":42,"songmid":"TrackMID","songname":"Test song","singer":[{"name":"Demo Artist","mid":"SingerMID"}],"album":{"mid":"AlbumMID","name":"Demo Album"},"interval":122}],"total":1}}"""))

                val directory = PublicCatalog(NeteaseApi({ netease.url("/").toString() }, { "" }),
                    QqMusicApi({ qq.url("/").toString() }, { "" }, { "" })) { true }
                val wy = directory.search(MusicPlatform.NETEASE, "Test song", SearchCategory.SONG, 0)
                val tx = directory.search(MusicPlatform.QQ, "Test song", SearchCategory.SONG, 0)

                assertEquals(TrackRef(MusicPlatform.NETEASE, "42"), wy.songs.single().trackRef())
                assertEquals(TrackRef(MusicPlatform.QQ, "TrackMID"), tx.songs.single().trackRef())
                assertEquals("SingerMID", tx.songs.single().catalogEntry(CatalogKind.ARTIST)?.id)
                assertEquals("AlbumMID", tx.songs.single().catalogEntry(CatalogKind.ALBUM)?.id)
                assertFalse(tx.hasMore)
                assertTrue(netease.takeRequest(2, TimeUnit.SECONDS)?.getHeader("Cookie").isNullOrBlank())
                assertTrue(qq.takeRequest(2, TimeUnit.SECONDS)?.getHeader("Cookie").isNullOrBlank())
            }
        }
    }

    @Test
    fun cloudDisabledBlocksAnonymousRequestsBeforeTransport() = runBlocking {
        MockWebServer().use { server ->
            val directory = PublicCatalog(NeteaseApi({ server.url("/").toString() }, { "" }),
                QqMusicApi({ "" }, { "" }, { "" })) { false }
            val search = catalogResult { directory.search(MusicPlatform.NETEASE, "test", SearchCategory.SONG, 0) }
            val discovery = catalogResult { directory.discover(MusicPlatform.NETEASE, refresh = true) }
            assertTrue(search.isFailure)
            assertTrue(discovery.isFailure)
            assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS))
        }
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
}
