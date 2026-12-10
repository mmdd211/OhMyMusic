package btm.m.auraplayer.catalog

import btm.m.auraplayer.playback.lxTrack
import btm.m.auraplayer.sources.LxQuality
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestRecordingCatalogTest {
    private val original = Recording(TrackRef(MusicPlatform.QQ, "fixtureMid"), "A Song", "Artist", "Album", 180_000)

    @Test fun kuwoFiltersOtherVersionsAndPassesItsOwnRecordingId() = runBlocking {
        val provider = GuestRecordingCatalog(MusicPlatform.KUWO) { url ->
            assertTrue(url.isHttps)
            assertEquals("search.kuwo.cn", url.host)
            assertNull(url.queryParameter("uid"))
            JSONObject("""{
                "TOTAL":"2","abslist":[
                    {"MUSICRID":"MUSIC_103","SONGNAME":"A Song&nbsp;(Live)","ARTIST":"Artist",
                        "ALBUM":"Album","ALBUMID":"20","DURATION":"180"},
                    {"MUSICRID":"MUSIC_104","SONGNAME":"A Song","ARTIST":"Artist","ALBUM":"Album",
                        "ALBUMID":"20","DURATION":"181",
                        "N_MINFO":"level:ff,bitrate:2000,format:flac,size:24.19Mb"}
                ]
            }""")
        }
        val result = provider.lookupRecording(original, 8_000)
        val candidate = result.matches.automaticAlternates(null).single()
        assertEquals(TrackRef(MusicPlatform.KUWO, "104"), candidate.recording.ref)
        assertEquals("104", candidate.lxTrack().request(LxQuality.FLAC).getJSONObject("info")
            .getJSONObject("musicInfo").getString("songmid"))
        assertEquals(setOf("flac"), candidate.qualitySizes?.keys)
    }

    @Test fun kugouKeepsAudioIdAndQualityHashesDistinct() = runBlocking {
        val standard = "a".repeat(32)
        val lossless = "b".repeat(32)
        val provider = GuestRecordingCatalog(MusicPlatform.KUGOU) { url ->
            assertEquals("0", url.queryParameter("userid"))
            JSONObject("""{
                "error_code":0,"data":{"lists":[{
                    "Audioid":813,"FileHash":"$standard","FileSize":20000,
                    "SQFileHash":"$lossless","SQFileSize":120000,
                    "OriSongName":"A Song","Duration":180,"AlbumName":"Album","AlbumID":"42",
                    "Singers":[{"name":"Artist"}],
                    "Grp":[{"OriSongName":"A Song","Audioid":42,"FileHash":"invalid"}]
                }]}
            }""")
        }
        val candidate = provider.lookupRecording(original, 8_000).matches.automaticAlternates(null).single()
        val info = candidate.lxTrack().request(LxQuality.FLAC).getJSONObject("info").getJSONObject("musicInfo")
        assertEquals(813, info.getInt("songmid"))
        assertEquals(standard, info.getString("hash"))
        assertEquals(lossless, info.getJSONObject("_types").getJSONObject("flac").getString("hash"))
    }

    @Test fun miguUsesCopyrightAndSongIdsAndRequiresEvidenceForAutomaticMatching() = runBlocking {
        val provider = GuestRecordingCatalog(MusicPlatform.MIGU) { url ->
            if (url.host == "app.u.nf.migu.cn") {
                JSONObject("""{"code":"000000","resource":[{"contentId":"60091234",
                    "copyrightId":"60054320","length":"00:03:00"}]}""")
            } else {
                assertEquals("app.c.nf.migu.cn", url.host)
                assertFalse(url.queryParameterNames.any { it in setOf("deviceId", "sign", "token") })
                miguSearch()
            }
        }
        val result = provider.lookupRecording(original, 8_000)
        assertTrue(result.matches.automaticAlternates(null).isEmpty())
        val candidate = result.matches.single()
        assertEquals(RecordingMatch.REVIEW, candidate.confidence)
        assertEquals(0L, candidate.recording.durationMs)
        val info = candidate.lxTrack().request(LxQuality.FLAC).getJSONObject("info").getJSONObject("musicInfo")
        assertEquals("60054321", info.getString("copyrightId"))
        assertEquals("317", info.getString("songmid"))
    }

    @Test fun miguVerifiesDurationBeforeAutomaticFallback() = runBlocking {
        val provider = GuestRecordingCatalog(MusicPlatform.MIGU) { url ->
            if (url.host == "app.u.nf.migu.cn") {
                assertEquals("60091234", url.queryParameter("resourceId"))
                JSONObject("""{"code":"000000","resource":[{"contentId":"60091234",
                    "copyrightId":"60054321","length":"00:03:00"}]}""")
            } else miguSearch()
        }
        val candidate = provider.lookupRecording(original, 8_000).matches.automaticAlternates(null).single()
        assertEquals(180_000L, candidate.recording.durationMs)
    }

    private fun miguSearch() = JSONObject("""{
        "code":"000000","songResultData":{"resultList":[[
            {"id":"317","contentId":"60091234","copyrightId":"60054321","name":"A Song",
                "singers":[{"name":"Artist"}],"albums":[{"name":"Album","id":"41"}],
                "newRateFormats":[{"formatType":"SQ","size":"5000000"}]}
        ]]}
    }""")
}
