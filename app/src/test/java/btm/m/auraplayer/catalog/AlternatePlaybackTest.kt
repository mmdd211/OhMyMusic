package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import btm.m.auraplayer.library.LibraryImportCodec
import btm.m.auraplayer.library.LibraryTrack
import btm.m.auraplayer.playback.lxRouteId
import btm.m.auraplayer.playback.lxTrack
import btm.m.auraplayer.playback.storedSourceForPlayback
import btm.m.auraplayer.playback.nextPlaybackRouteExclusions
import btm.m.auraplayer.playback.StreamQuality
import btm.m.auraplayer.catalog.confirmedTrack
import btm.m.auraplayer.sources.LxCapabilities
import btm.m.auraplayer.sources.LxQuality
import btm.m.auraplayer.sources.PlaybackSourceOrder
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
            uri = "aura://$path/$id", cloud = true, qqTrackId = 17, qqMediaMid = "mediaMid", qqAlbumMid = "album-mid")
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
        val target = match(MusicPlatform.QQ, "qqMid")
        val request = target.lxTrack().request(LxQuality.STANDARD)
        val info = request.getJSONObject("info").getJSONObject("musicInfo")

        assertEquals("tx", request.getString("source"))
        assertEquals("qqMid", info.getString("songmid"))
        assertEquals("mediaMid", info.getString("strMediaMid"))
        assertNotEquals(lxRouteId(original.recording.ref, "script"), lxRouteId(target.recording.ref, "script"))
        assertEquals("lx:script:tx:qqMid", lxRouteId(target.recording.ref, "script"))
        assertTrue(listOf(match(MusicPlatform.QQ, "other", RecordingMatch.REVIEW)).automaticAlternates(null).isEmpty())
    }

    @Test fun savedLxKuwoRecordingUsesItsOwnIdWithoutAnOnlineCatalogTrack() {
        val original = match(MusicPlatform.QQ, "qqMid").recording
        val backup = """{"type":"playListPart_v2","data":{"id":"saved","name":"Test","list":[
            {"source":"kw","name":"Track","singer":"Artist","interval":"02:00",
            "meta":{"songId":"41","albumName":"Album","albumId":"37"}}]}}"""
        val saved = LibraryImportCodec.decode(backup.encodeToByteArray()).snapshot.playlists.single().tracks
        val target = saved.matchSavedRecordings(original).automaticAlternates(null).single()
        val request = target.lxTrack().request(LxQuality.STANDARD)
        val info = request.getJSONObject("info").getJSONObject("musicInfo")

        assertNull(target.song)
        assertEquals("alternate:kw:41", target.choice)
        assertEquals("kw", request.getString("source"))
        assertEquals("41", info.getString("songmid"))
        assertEquals("41", info.getJSONObject("meta").getString("songId"))
        assertEquals("37", info.getJSONObject("meta").getString("albumId"))
        assertEquals(TrackRef(MusicPlatform.QQ, "qqMid"), original.ref)
    }

    @Test fun savedKuwoResultsKeepVersionAndConfidenceChecks() {
        val original = match(MusicPlatform.QQ, "qqMid").recording
        val review = LibraryTrack(TrackRef(MusicPlatform.KUWO, "41"), "Track", "Artist", "Compilation", duration = 121_000)
        val live = review.copy(ref = TrackRef(MusicPlatform.KUWO, "42"), recordingVersion = "Live")
        val invalid = review.copy(ref = TrackRef(MusicPlatform.KUWO, "missing"), album = original.album)

        val allowed = listOf(review, live, invalid).matchSavedRecordings(original)
        assertEquals(RecordingMatch.REVIEW, allowed.single().confidence)
        assertTrue(allowed.automaticAlternates(null).isEmpty())
        assertEquals(allowed, allowed.automaticAlternates("alternate:kw:41"))
    }

    @Test fun kugouAlternatePassesItsNativeIdAndQualityHashesToAnLxSource() {
        val original = match(MusicPlatform.QQ, "qqMid").recording
        val baseHash = "a".repeat(32)
        val flacHash = "b".repeat(32)
        val backup = """{"type":"playListPart_v2","data":{"id":"kg","name":"Test","list":[
            {"source":"kg","name":"Track","singer":"Artist","interval":"02:00",
             "meta":{"songId":2048,"hash":"$baseHash","albumName":"Album","albumId":37,
                     "_qualitys":{"flac":{"hash":"$flacHash"},"320k":{"hash":"invalid"}}}}]}}"""
        val imported = LibraryImportCodec.decode(backup.encodeToByteArray()).snapshot.playlists.single().tracks.single()
        val saved = LibraryTrack.decode(imported.toJson())
        val rival = saved.copy(ref = TrackRef(MusicPlatform.KUWO, "41"))
        val choices = listOf(rival, saved).matchSavedRecordings(original).automaticAlternates(null)
        val track = choices.first().lxTrack()
        val capabilities = LxCapabilities(mapOf(MusicPlatform.KUGOU to LxQuality.entries.toSet()))
        val quality = requireNotNull(track.selectQuality(capabilities, StreamQuality.HIRES, strict = false))
        val request = track.request(quality)
        val info = request.getJSONObject("info").getJSONObject("musicInfo")
        val meta = info.getJSONObject("meta")

        assertEquals(listOf(MusicPlatform.KUGOU, MusicPlatform.KUWO), choices.map { it.recording.ref.platform })
        assertEquals("alternate:kg:$baseHash", choices.first().choice)
        assertEquals(LxQuality.FLAC, quality)
        assertEquals("kg", request.getString("source"))
        assertEquals(2048L, info.getLong("songmid"))
        assertEquals(2048L, meta.getLong("songId"))
        assertEquals("37", meta.getString("albumId"))
        assertEquals(baseHash, info.getString("hash"))
        assertEquals(baseHash, meta.getString("hash"))
        assertEquals(baseHash, meta.getJSONObject("_qualitys").getJSONObject("128k").getString("hash"))
        assertEquals(flacHash, meta.getJSONObject("_qualitys").getJSONObject("flac").getString("hash"))
        assertEquals(flacHash, info.getJSONObject("_types").getJSONObject("flac").getString("hash"))
        assertEquals(baseHash, info.getJSONArray("types").getJSONObject(0).getString("hash"))
        assertTrue(!info.getJSONObject("_types").has("320k"))
    }

    @Test fun oldKugouImportsUseKnownHashAndRejectAnIncompleteRecording() {
        val original = match(MusicPlatform.QQ, "qqMid").recording
        val baseHash = "c".repeat(32)
        val backup = """{"type":"playListPart","data":{"id":"kg-old","name":"Test","list":[
            {"source":"kg","name":"Track","singer":"Artist","interval":"02:00",
             "songmid":55,"hash":"$baseHash","albumName":"Album"}]}}"""
        val saved = LibraryImportCodec.decode(backup.encodeToByteArray()).snapshot.playlists.single().tracks.single()
        val track = listOf(saved).matchSavedRecordings(original).single().lxTrack()
        val capabilities = LxCapabilities(mapOf(MusicPlatform.KUGOU to setOf(LxQuality.STANDARD, LxQuality.HIGH)))

        assertEquals(LxQuality.STANDARD, track.selectQuality(capabilities, StreamQuality.HIGH, strict = false))
        assertNull(track.selectQuality(capabilities, StreamQuality.HIGH, strict = true))
        assertTrue(listOf(saved.copy(nativeSongId = ""), saved.copy(ref = TrackRef(MusicPlatform.KUGOU, "invalid")))
            .matchSavedRecordings(original).isEmpty())
        assertTrue(listOf(saved.copy(recordingVersion = "Live")).matchSavedRecordings(original).isEmpty())
    }

    @Test fun newSearchPlaybackUsesCustomPriorityWithoutLosingTheStoredChoiceForOtherEntrances() {
        assertNull(storedSourceForPlayback("original", PlaybackSourceOrder.CUSTOM_FIRST, fromSearch = true))
        assertNull(storedSourceForPlayback("a-previous-source", PlaybackSourceOrder.CUSTOM_FIRST, fromSearch = true))
        assertEquals("a-previous-source",
            storedSourceForPlayback("a-previous-source", PlaybackSourceOrder.CUSTOM_FIRST, fromSearch = false))
        assertEquals("original",
            storedSourceForPlayback("original", PlaybackSourceOrder.MANUAL, fromSearch = true))
    }

    @Test fun matchesEveryKnownOnlinePlatformFromTheSavedCatalog() {
        val original = match(MusicPlatform.QQ, "qqMid").recording
        val hash = "d".repeat(32)
        val backup = """{"type":"playListPart_v2","data":{"name":"Test","list":[
            {"source":"wy","name":"Track","singer":"Artist","interval":"02:00",
             "meta":{"songId":801,"albumName":"Album"}},
            {"source":"kg","name":"Track","singer":"Artist","interval":"02:00",
             "meta":{"songId":802,"hash":"$hash","albumName":"Album"}},
            {"source":"kw","name":"Track","singer":"Artist","interval":"02:00",
             "meta":{"songId":803,"albumName":"Album"}},
            {"source":"mg","name":"Track","singer":"Artist","interval":"02:00","songmid":"804",
             "meta":{"songId":"QA-COPYRIGHT-804","copyrightId":"QA-COPYRIGHT-804","albumName":"Album"}},
            {"source":"tx","name":"Track","singer":"Artist","interval":"02:00",
             "meta":{"songId":"QqMC804","id":805,"strMediaMid":"QqMedia805","albumName":"Album"}}]}}"""
        val saved = LibraryImportCodec.decode(backup.encodeToByteArray()).snapshot.playlists.single().tracks
        val choices = saved.matchSavedRecordings(original).automaticAlternates(null)
        assertEquals(listOf(MusicPlatform.NETEASE, MusicPlatform.KUGOU, MusicPlatform.KUWO, MusicPlatform.MIGU),
            choices.map { it.recording.ref.platform })

        val migu = choices.last().lxTrack().request(LxQuality.STANDARD).getJSONObject("info").getJSONObject("musicInfo")
        assertEquals("804", migu.getString("songmid"))
        assertEquals("QA-COPYRIGHT-804", migu.getString("copyrightId"))
        assertEquals("QA-COPYRIGHT-804", migu.getJSONObject("meta").getString("songId"))

        val qq = saved.matchSavedRecordings(match(MusicPlatform.NETEASE, "801").recording).automaticAlternates(null)
            .first { it.recording.ref.platform == MusicPlatform.QQ }
            .lxTrack().request(LxQuality.STANDARD).getJSONObject("info").getJSONObject("musicInfo")
        assertEquals("QqMC804", qq.getString("songmid"))
        assertEquals("QqMedia805", qq.getString("strMediaMid"))
        assertEquals(805, qq.getInt("songId"))
    }

    @Test fun successiveStreamFailuresKeepEarlierAttemptsExcluded() {
        val qq = lxRouteId(TrackRef(MusicPlatform.QQ, "qqMid"), "chosen")
        val netease = lxRouteId(TrackRef(MusicPlatform.NETEASE, "801"), "chosen")
        val kg = lxRouteId(TrackRef(MusicPlatform.KUGOU, "hash"), "chosen")
        val kw = lxRouteId(TrackRef(MusicPlatform.KUWO, "803"), "chosen")
        val first = requireNotNull(nextPlaybackRouteExclusions(emptyList(), setOf(qq, netease), netease))
        val second = requireNotNull(nextPlaybackRouteExclusions(first.toList(), first + kg + kw, kw))

        assertEquals(listOf(qq, netease, kg, kw), second.toList())
        assertNull(nextPlaybackRouteExclusions(second.toList(), emptySet(), kg))
        assertNull(nextPlaybackRouteExclusions((1..15).map { "route:$it" }, emptySet(), "route:16"))
    }

    @Test fun onlyAWideEnoughScoreGapBreaksACrossPlatformTie() {
        val best = match(MusicPlatform.QQ, "first").copy(score = 110)
        val close = match(MusicPlatform.QQ, "second").copy(score = 105)
        assertTrue(listOf(best, close).automaticAlternates(null).isEmpty())
        assertEquals(listOf(best), listOf(close.copy(score = 100), best).automaticAlternates(null))
        assertEquals(listOf(close), listOf(best, close).automaticAlternates(close.choice))
    }

    @Test fun confirmedAlternateRequiresAKnownNonLocalPlatformAndNativeId() {
        assertEquals(TrackRef(MusicPlatform.KUGOU, "hash"), confirmedTrack("alternate:kg:hash"))
        assertNull(confirmedTrack("alternate:local:content"))
        assertNull(confirmedTrack("alternate:kg:"))
        assertNull(confirmedTrack("alternate:unknown:1"))
        assertNull(confirmedTrack("original"))
    }

    @Test fun everyRoutingOrderKeepsStoredSelectionExceptCustomSearchPoint() {
        assertEquals("original", storedSourceForPlayback("original", PlaybackSourceOrder.ORIGINAL_FIRST, true))
        assertEquals("account", storedSourceForPlayback("account", PlaybackSourceOrder.ACCOUNT_FIRST, true))
        assertEquals("source-a", storedSourceForPlayback("source-a", PlaybackSourceOrder.CUSTOM_FIRST, false))
        assertNull(storedSourceForPlayback("source-a", PlaybackSourceOrder.CUSTOM_FIRST, true))
        assertEquals("source-a", storedSourceForPlayback("source-a", PlaybackSourceOrder.MANUAL, true))
    }

    @Test fun mergedCandidatesDeduplicateByNativeRefAndPreferRemoteMetadata() {
        val remote = match(MusicPlatform.KUGOU, "hash").copy(score = 110)
        val saved = remote.copy(song = null, picture = "", score = 20)
        assertEquals(listOf(remote), mergeCatalogMatches(listOf(saved), listOf(remote)))
    }
}
