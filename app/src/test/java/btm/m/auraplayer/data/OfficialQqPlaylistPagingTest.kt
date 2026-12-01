package btm.m.auraplayer.data

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OfficialQqPlaylistPagingTest {
    @Test
    fun playlistUsesRawOffsetAndReportsServerTotal() {
        MockWebServer().use { server ->
            val base = server.url("/").toString().removeSuffix("/")
            val client = OfficialQqClient({ "" }, { "" }, OkHttpClient(), base, base)
            val parse = QqMusicApi({ "" }, { "" }, { "" })::parseSongs
            server.enqueue(MockResponse().setBody("""{"code":0,"req_0":{"code":0,"data":{"dirinfo":{"songnum":3},
                "songlist":[{"id":10,"mid":"MidOne","name":"first"},{"id":7,"mid":"MidTwo","name":"second"}]}}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"req_0":{"code":0,"data":{"dirinfo":{"songnum":3},
                "songlist":[{"id":20,"mid":"MidThree","name":"third"}]}}}"""))

            val first = client.playlistSongs(55, parse, limit = 2)
            val second = client.playlistSongs(55, parse, offset = first.nextOffset, limit = 2)
            assertEquals(listOf(10L, 7L, 20L), (first.items + second.items).map(Song::id))
            assertEquals(3, first.total)
            assertEquals(2, first.nextOffset)
            assertTrue(first.hasMore)
            assertFalse(second.hasMore)
            assertEquals(0, JSONObject(server.takeRequest().body.readUtf8()).getJSONObject("req_0").getJSONObject("param").getInt("song_begin"))
            assertEquals(2, JSONObject(server.takeRequest().body.readUtf8()).getJSONObject("req_0").getJSONObject("param").getInt("song_begin"))
        }
    }

    @Test
    fun explicitPublicPlaybackIsRequiredOnRestoredTracks() {
        MockWebServer().use { server ->
            val base = server.url("/").toString().removeSuffix("/")
            val client = OfficialQqClient({ "" }, { "" }, OkHttpClient(), base, base)
            server.enqueue(MockResponse().setBody("""{"code":0,"songinfo":{"data":{"track_info":{"pay":{"pay_play":0}}}}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"songinfo":{"data":{"track_info":{"pay":{"pay_play":1}}}}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"songinfo":{"data":{"track_info":{"file":{"size_128":1024}}}}}"""))
            assertTrue(client.confirmsPublicPlayback("TrackMID"))
            assertFalse(client.confirmsPublicPlayback("TrackMID"))
            assertFalse(client.confirmsPublicPlayback("TrackMID"))
        }
    }

    @Test
    fun unsuccessfulNestedAlbumWriteIsNotReportedAsSuccess() {
        MockWebServer().use { server ->
            val base = server.url("/").toString().removeSuffix("/")
            val client = OfficialQqClient({ "" }, { "" }, OkHttpClient(), base, base)
            server.enqueue(MockResponse().setBody("""{"code":0,"fav":{"code":101}}"""))
            try {
                client.subscribeAlbum("AlbumMID", true)
                fail("Expected platform error")
            } catch (failure: CloudApiException) {
                assertEquals(101, failure.status)
            }
        }
    }
}
