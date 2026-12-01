package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicIdentityTest {
    @Test fun usesProviderIdInsteadOfQqFallbackInteger() {
        val song = Song(73L, "Song", "Artist", "Album", uri = "aura://qqmusic/00abc", cloud = true, provider = "qq")
        assertEquals(TrackRef(MusicPlatform.QQ, "00abc"), song.trackRef())
    }

    @Test fun isrcConfirmsTheSameRecordingInDifferentAlbumReleases() {
        val original = Recording(TrackRef(MusicPlatform.NETEASE, "1"), "Track", "Singer", "Release", 180_000, "US-ABC-24-00001")
        val candidate = Recording(TrackRef(MusicPlatform.QQ, "mid"), "track", "Singer", "Compilation", 180_400, "usabc2400001")
        assertEquals(RecordingMatch.HIGH, compareRecordings(original, candidate))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(version = "Radio Edit")))
    }

    @Test fun distinguishesExactAndManualMatches() {
        val original = Recording(TrackRef(MusicPlatform.NETEASE, "1"), "Ｎａｍｅ", "A / B", "Album", 180_000)
        val candidate = Recording(TrackRef(MusicPlatform.QQ, "mid"), "name", "B / A", "ALBUM", 181_000)
        assertEquals(RecordingMatch.HIGH, compareRecordings(original, candidate))
        assertEquals(RecordingMatch.REVIEW, compareRecordings(original, candidate.copy(album = "Another edition")))
        assertEquals(RecordingMatch.REVIEW, compareRecordings(original, candidate.copy(durationMs = 184_000)))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(album = "Album Live")))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(durationMs = 199_000)))
        assertEquals(RecordingMatch.NONE, compareRecordings(
            original.copy(isrc = "USABC2400001"), candidate.copy(isrc = "USABC2400002"),
        ))
    }
}
