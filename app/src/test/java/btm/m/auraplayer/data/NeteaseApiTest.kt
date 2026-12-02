package btm.m.auraplayer.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test

class NeteaseApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: NeteaseApi
    @Before fun setup() {
        server = MockWebServer().apply { start(java.net.InetAddress.getByName("127.0.0.1"), 0) }
        api = NeteaseApi({ "http://127.0.0.1:${server.port}/api" }, { "MUSIC_U=secret-session" })
    }
    @After fun cleanup() { server.shutdown() }
    private fun reply(json: String) { server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(json)) }

    @Test fun smsDoesNotSendExistingSessionAndUsesCorrectCountryParameter() = runBlocking {
        reply("""{"code":200,"data":true}""")
        api.sendCaptcha("13800000000", "86")
        val request = server.takeRequest()
        assertEquals("/api/captcha/sent", request.path)
        val form = request.body.readUtf8()
        assertTrue(form.contains("ctcode=86"))
        assertFalse(form.contains("cookie"))
        assertFalse(request.path!!.contains("13800000000"))
    }
    @Test fun loginReturnsSessionAndAccountWithoutRequestingPassword() = runBlocking {
        reply("""{"code":200,"cookie":"MUSIC_U=test","profile":{"userId":42,"nickname":"Aura","avatarUrl":"https://example.org/a.jpg"}}""")
        val (cookie, account) = api.login("13800000000", "86", "123456")
        assertEquals("MUSIC_U=test", cookie)
        assertEquals(42L, account.userId)
        val request = server.takeRequest()
        assertEquals("/api/login/cellphone", request.path)
        val form = request.body.readUtf8()
        assertTrue(form.contains("countrycode=86"))
        assertTrue(form.contains("captcha=123456"))
        assertFalse(form.contains("password"))
        assertFalse(form.contains("secret-session"))
    }
    @Test fun loadsOnePlaylistPageAtATimeAndKeepsServerOffset() = runBlocking {
        reply("""{"code":200,"more":true,"playlist":[{"id":1,"name":"One","trackCount":2}]}""")
        reply("""{"code":200,"more":false,"playlist":[{"id":2,"name":"Two","trackCount":3}]}""")
        val firstPage = api.playlists(42)
        assertEquals(listOf(1L), firstPage.items.map { it.id })
        assertTrue(firstPage.hasMore)
        assertEquals(1, server.requestCount)
        val secondPage = api.playlists(42, firstPage.nextOffset)
        assertEquals(listOf(2L), secondPage.items.map { it.id })
        assertFalse(secondPage.hasMore)
        val first = server.takeRequest().body.readUtf8()
        val second = server.takeRequest().body.readUtf8()
        assertTrue(first.contains("offset=0"))
        assertTrue(first.contains("limit=30"))
        assertTrue(second.contains("offset=1"))
        assertTrue(first.contains("cookie=MUSIC_U%3Dsecret-session"))
    }
    @Test fun privatePlaylistCreationVerifiesTheServerAssignedIdNameOwnerAndPrivacy() = runBlocking {
        reply("""{"code":200,"id":700}""")
        reply("""{"code":200,"playlist":{"id":700,"name":"Fixture","creator":{"userId":42},"privacy":10}}""")

        val created = api.createOfficialPlaylist(42, "  Fixture  ", isPrivate = true)

        assertEquals(700L, created.id)
        assertEquals(42L, created.creatorId)
        assertEquals("Fixture", created.name)
        val create = server.takeRequest()
        assertEquals("/api/playlist/create", create.path)
        val form = create.body.readUtf8()
        assertTrue(form.contains("name=Fixture"))
        assertTrue(form.contains("privacy=10"))
        assertTrue(form.contains("type=NORMAL"))
        assertEquals("/api/playlist/detail", server.takeRequest().path)
        assertEquals(2, server.requestCount)
    }
    @Test fun playlistRenameDoesNotReportSuccessWhenTheServerNameDidNotChange() = runBlocking {
        val unchanged = """{"code":200,"playlist":{"id":700,"name":"Old","creator":{"userId":42}}}"""
        reply(unchanged)
        reply("""{"code":200}""")
        reply(unchanged)

        val result = runCatching { api.renameOfficialPlaylist(42, 700, "New") }

        assertTrue(result.exceptionOrNull() is PlaylistWriteUnconfirmed)
        assertEquals("/api/playlist/detail", server.takeRequest().path)
        val rename = server.takeRequest()
        assertEquals("/api/playlist/name/update", rename.path)
        assertTrue(rename.body.readUtf8().contains("name=New"))
        assertEquals("/api/playlist/detail", server.takeRequest().path)
        assertEquals(3, server.requestCount)
    }
    @Test fun playlistManagementRejectsForeignAndSystemPlaylistsBeforeWriting() = runBlocking {
        reply("""{"code":200,"playlist":{"id":700,"name":"Foreign","creator":{"userId":90}}}""")
        reply("""{"code":200,"playlist":{"id":701,"name":"Liked","creator":{"userId":42},"specialType":5}}""")

        val foreign = runCatching { api.renameOfficialPlaylist(42, 700, "New") }
        val system = runCatching { api.deleteOfficialPlaylist(42, 701) }

        assertEquals(403, (foreign.exceptionOrNull() as? CloudApiException)?.status)
        assertEquals(403, (system.exceptionOrNull() as? CloudApiException)?.status)
        assertEquals(listOf("/api/playlist/detail", "/api/playlist/detail"), List(2) { server.takeRequest().path })
        assertEquals(2, server.requestCount)
    }
    @Test fun deletingPlaylistConfirmsAbsenceAcrossAccountPages() = runBlocking {
        reply("""{"code":200,"playlist":{"id":700,"name":"Fixture","creator":{"userId":42}}}""")
        reply("""{"code":200}""")
        reply("""{"code":200,"more":true,"playlist":[{"id":701}]}""")
        reply("""{"code":200,"more":false,"playlist":[{"id":702}]}""")

        api.deleteOfficialPlaylist(42, 700)

        assertEquals("/api/playlist/detail", server.takeRequest().path)
        val delete = server.takeRequest()
        assertEquals("/api/playlist/delete", delete.path)
        assertTrue(delete.body.readUtf8().contains("id=700"))
        val pages = List(2) { server.takeRequest() }
        assertTrue(pages.all { it.path == "/api/user/playlist" })
        assertTrue(pages[0].body.readUtf8().contains("offset=0"))
        assertTrue(pages[1].body.readUtf8().contains("offset=1"))
        assertEquals(4, server.requestCount)
    }
    @Test fun deletingLastPlaylistRequiresAnExplicitSuccessfulEmptyList() = runBlocking {
        val detail = """{"code":200,"playlist":{"id":700,"name":"Fixture","creator":{"userId":42}}}"""
        reply(detail)
        reply("""{"code":200}""")
        reply("""{"code":200,"more":false,"playlist":[]}""")
        api.deleteOfficialPlaylist(42, 700)

        reply(detail)
        reply("""{"code":200}""")
        reply("""{"playlist":[],"more":false}""")
        val result = runCatching { api.deleteOfficialPlaylist(42, 700) }

        assertTrue(result.exceptionOrNull() is PlaylistWriteUnconfirmed)
        assertEquals(6, server.requestCount)
    }
    @Test fun deletingPlaylistIsUnconfirmedWhenTheIdStillAppearsOnALaterPage() = runBlocking {
        reply("""{"code":200,"playlist":{"id":700,"name":"Fixture","creator":{"userId":42}}}""")
        reply("""{"code":200}""")
        reply("""{"code":200,"more":true,"playlist":[{"id":701}]}""")
        reply("""{"code":200,"more":false,"playlist":[{"id":700}]}""")

        val result = runCatching { api.deleteOfficialPlaylist(42, 700) }

        assertTrue(result.exceptionOrNull() is PlaylistWriteUnconfirmed)
        assertEquals(4, server.requestCount)
    }
    @Test fun playlistWriteSessionKeepsTheAccountThatStartedIt() = runBlocking {
        var cookie = "MUSIC_U=fixture-account-a"
        val shared = NeteaseApi({ "http://127.0.0.1:${server.port}/api" }, { cookie })
        val writing = shared.playlistWriteSession()
        cookie = "MUSIC_U=fixture-account-b"
        reply("""{"code":200,"playlist":{"id":710}}""")
        reply("""{"code":200,"playlist":{"id":710,"name":"Fixture","privacy":0,"userId":42}}""")

        writing.createOfficialPlaylist(42, "Fixture", isPrivate = false)

        repeat(2) {
            val form = server.takeRequest().body.readUtf8()
            assertTrue(form.contains("fixture-account-a"))
            assertFalse(form.contains("fixture-account-b"))
        }
    }
    @Test fun loadsOnlyOneSongSliceAndDoesNotSkipUnavailableTrackOffsets() = runBlocking {
        reply("""{"code":200,"songs":[{"id":2,"name":"Two"}],"nextOffset":50,"total":120,"more":true}""")
        val page = api.playlistSongs(10)
        assertEquals(listOf(2L), page.items.map { it.id })
        assertEquals(50, page.nextOffset)
        assertEquals(120, page.total)
        assertTrue(page.hasMore)
        assertEquals(1, server.requestCount)
        assertTrue(server.takeRequest().body.readUtf8().contains("limit=50"))
    }
    @Test fun lxAuthorizationDistinguishesFullDowngradeFromTrialAndUnknownTier() {
        reply("""{"code":200,"data":[{"code":200,"url":"https://example.org/full","level":"standard","freeTrialInfo":null}]}""")
        reply("""{"code":200,"data":[{"code":200,"url":"https://example.org/preview","level":"standard","freeTrialInfo":{"start":0,"end":30}}]}""")
        reply("""{"code":200,"data":[{"code":200,"url":"https://example.org/unknown"}]}""")

        val full = api.resolveFullStream(701, "lossless")
        assertEquals(btm.m.auraplayer.playback.StreamQuality.STANDARD, full.confirmedFullQuality)
        assertEquals(full, api.resolveFullStream(701, "lossless"))
        assertNull(api.resolveFullStream(702, "standard").confirmedFullQuality)
        assertNull(api.resolveFullStream(703, "standard").confirmedFullQuality)
        assertEquals(3, server.requestCount)
    }

    @Test fun streamResolutionKeepsRightsRestrictionAndRejectsNullUrl() {
        reply("""{"code":200,"data":[{"id":1,"url":null}]}""")
        try { api.resolveBlocking(1); fail("Expected unavailable song") } catch (expected: java.io.IOException) { assertEquals("UNAVAILABLE_SONG", expected.message) }
        val form = server.takeRequest().body.readUtf8()
        assertTrue(form.contains("unblock=false"))
        assertTrue(form.contains("level=standard"))
    }
    @Test fun doesNotFollowRedirectWithCredentials() {
        val other = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/leak")))
            try { api.requestBlocking("user/playlist"); fail("Expected redirect rejection") } catch (e: CloudApiException) { assertEquals(302, e.status) }
            assertEquals(0, other.requestCount)
        } finally { other.shutdown() }
    }
    @Test fun surfacesLoginExpiryInsteadOfReturningAnEmptyLibrary() = runBlocking {
        reply("""{"code":301,"message":"login required"}""")
        try { api.playlists(42); fail("Expected expired session") } catch (e: CloudApiException) { assertEquals(301, e.status) }
    }
    @Test fun parsesBothSearchAndPlaylistSongShapes() {
        val songs = api.parseSongs(JSONArray("""[
            {"id":1,"name":"One","dt":1000,"ar":[{"id":8,"name":"A"}],"al":{"id":9,"name":"Album","picUrl":"https://example.org/1.jpg"}},
            {"id":2,"name":"Two","duration":2000,"artists":[{"id":8,"name":"A"},{"id":10,"name":"B"}],"album":{"name":"Other"}}
        ]"""))
        assertEquals("aura://netease/1", songs[0].uri)
        assertEquals("A / B", songs[1].artist)
        assertEquals(2000L, songs[1].duration)
        assertTrue(songs.all { it.cloud })
    }
    @Test fun rejectsPublicCleartextAndEmbeddedCredentials() {
        for (url in listOf("http://example.org", "http://10.example.org", "https://user:password@example.org", "https://example.org/?cookie=secret")) {
            try { NeteaseApi.normalizeEndpoint(url); fail(url) } catch (_: IllegalArgumentException) { }
        }
        assertEquals("http://192.168.1.2:3000", NeteaseApi.normalizeEndpoint("http://192.168.1.2:3000/"))
        assertEquals("https://example.org/api", NeteaseApi.normalizeEndpoint("https://example.org/api/"))
    }
    @Test fun qualityDialogContainsOnlyLevelsReturnedByTheSong() = runBlocking {
        reply("""{"code":200,"data":{"l":{"br":128000},"h":{"br":320000},"sq":{"br":797831},"hr":null,"vi":{"br":832042},"jm":{"br":4460284}}}""")
        val levels = api.availableQualities(347230).map { it.level }
        assertEquals(listOf("standard", "exhigh", "lossless", "vivid", "jymaster"), levels)
        assertEquals("/api/song/music/detail", server.takeRequest().path)
    }
    @Test fun qualityRequestPreservesRequestedLevelAndReportsActualFallback() {
        reply("""{"code":200,"data":[{"id":42,"url":"http://example.org/song.mp3","level":"standard","type":"mp3","br":128000,"sr":44100}]}""")
        assertEquals("https://example.org/song.mp3", api.resolveBlocking(42, "hires"))
        assertTrue(server.takeRequest().body.readUtf8().contains("level=hires"))
        val actual = btm.m.auraplayer.playback.PlaybackStreams.records[42]!!
        assertEquals("standard", actual.level)
        assertEquals(128000, actual.bitrate)
    }

}
