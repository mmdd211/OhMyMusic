package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import btm.m.auraplayer.library.LibraryImportCodec
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.playback.lxRouteId
import btm.m.auraplayer.playback.lxTrack
import btm.m.auraplayer.sources.LxQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlternatePlaybackTest {
    private fun match(platform: MusicPlatform, id: String, confidence: RecordingMatch = RecordingMatch.HIGH): CatalogMatch {
        val path = when (platform) {
            MusicPlatform.NETEASE -> "netease"
            MusicPlatform.QQ -> "qqmusic"
            else -> platform.lxId
        }
        val song = Song(17, "Track", "Artist", "Album", albumId = 34, duration = 120_000,
            uri = "aura://$path/$id", cloud = true, qqTrackId = 17, qqMediaMid = "media-mid", qqAlbumMid = "album-mid")
        return CatalogMatch(song, requireNotNull(song.recording()), confidence)
    }

    @Test fun oneHighConfidenceRecordingPerPlatformCanBeTried() {
        val netease = match(MusicPlatform.NETEASE, "17")
        val ambiguousOne = match(MusicPlatform.KUGOU, "one")
        val ambiguousTwo = match(MusicPlatform.KUGOU, "two")
        val kuwo = match(MusicPlatform.KUWO, "41")
        val review = match(MusicPlatform.MIGU, "review", RecordingMatch.REVIEW)
        val candidates = listOf(netease, ambiguousOne, ambiguousTwo, kuwo, review)

        assertEquals(listOf(netease, kuwo), candidates.automaticAlternates(null))
        assertEquals(listOf(ambiguousTwo, netease, kuwo), candidates.automaticAlternates(ambiguousTwo.choice))
        assertEquals(listOf(review, netease, kuwo), candidates.automaticAlternates(review.choice))
    }

    @Test fun theSameScriptGetsTheMatchedPlatformIdAndKeepsDistinctAttempts() {
        val original = match(MusicPlatform.NETEASE, "17")
        val target = match(MusicPlatform.QQ, "qq-mid")
        val request = target.lxTrack().request(LxQuality.STANDARD)
        val info = request.getJSONObject("info").getJSONObject("musicInfo")

        assertEquals("tx", request.getString("source"))
        assertEquals("qq-mid", info.getString("songmid"))
        assertEquals("media-mid", info.getJSONObject("meta").getString("strMediaMid"))
        assertNotEquals(lxRouteId(original.recording.ref, "script"), lxRouteId(target.recording.ref, "script"))
        assertEquals("lx:script:tx:qq-mid", lxRouteId(target.recording.ref, "script"))
        assertTrue(listOf(match(MusicPlatform.QQ, "other", RecordingMatch.REVIEW)).automaticAlternates(null).isEmpty())
    }

    @Test fun savedLxKuwoRecordingUsesItsOwnIdWithoutAnOnlineCatalogTrack() {
        val original = match(MusicPlatform.QQ, "qq-mid").recording
        val backup = """{"type":"playListPart_v2","data":{"id":"saved","name":"Test","list":[
            {"source":"kw","name":"Track","singer":"Artist","interval":"02:00",
            "meta":{"songId":"41","albumName":"Album","albumId":"37"}}]}}"""
        val saved = LibraryImportCodec.decode(backup.encodeToByteArray()).snapshot.playlists.single().tracks
        val target = saved.matchSavedKuwo(original).automaticAlternates(null).single()
        val request = target.lxTrack().request(LxQuality.STANDARD)
        val info = request.getJSONObject("info").getJSONObject("musicInfo")

        assertNull(target.song)
        assertEquals("alternate:kw:41", target.choice)
        assertEquals("kw", request.getString("source"))
        assertEquals("41", info.getString("songmid"))
        assertEquals("41", info.getJSONObject("meta").getString("songId"))
        assertEquals("37", info.getJSONObject("meta").getString("albumId"))
        assertEquals(TrackRef(MusicPlatform.QQ, "qq-mid"), original.ref)
    }

    @Test fun savedKuwoResultsKeepVersionAndConfidenceChecks() {
        val original = match(MusicPlatform.QQ, "qq-mid").recording
        val review = LibraryTrack(TrackRef(MusicPlatform.KUWO, "41"), "Track", "Artist", "Compilation", duration = 121_000)
        val live = review.copy(ref = TrackRef(MusicPlatform.KUWO, "42"), recordingVersion = "Live")
        val invalid = review.copy(ref = TrackRef(MusicPlatform.KUWO, "missing"), album = original.album)

        val allowed = listOf(review, live, invalid).matchSavedKuwo(original)
        assertEquals(RecordingMatch.REVIEW, allowed.single().confidence)
        assertTrue(allowed.automaticAlternates(null).isEmpty())
        assertEquals(allowed, allowed.automaticAlternates("alternate:kw:41"))
    }
}
