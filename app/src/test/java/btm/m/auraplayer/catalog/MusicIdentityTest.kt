package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.SongArtist
import btm.m.auraplayer.data.CloudPage
import kotlinx.coroutines.runBlocking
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
        assertEquals(RecordingMatch.HIGH, compareRecordings(original, candidate.copy(durationMs = 184_000)))
        assertEquals(RecordingMatch.REVIEW, compareRecordings(original, candidate.copy(durationMs = 186_000)))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(album = "Album Live")))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(durationMs = 199_000)))
        assertEquals(RecordingMatch.NONE, compareRecordings(
            original.copy(isrc = "USABC2400001"), candidate.copy(isrc = "USABC2400002"),
        ))
    }

    @Test fun punctuationAndVerifiedArtistAliasesCanMatchWithoutMaskingVersionConflicts() {
        val original = Recording(TrackRef(MusicPlatform.NETEASE, "1"), "Night — Walk", "Artist",
            "First, Album", 190_000, credits = listOf(SongArtist(1, "Artist", aliases = listOf("藝人"))))
        val candidate = Recording(TrackRef(MusicPlatform.QQ, "mid"), "Ｎｉｇｈｔ Walk", "藝人 / Guest",
            "First Album", 191_000, credits = listOf(SongArtist(7, "藝人"), SongArtist(8, "Guest")))
        assertEquals(RecordingMatch.HIGH, compareRecordings(original, candidate))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(title = "Night Walk (伴奏)")))
        assertEquals(RecordingMatch.NONE, compareRecordings(original, candidate.copy(title = "Night Walk (Remix)")))
        assertEquals(RecordingMatch.REVIEW, compareRecordings(original, candidate.copy(title = "Night Walk Bonus")))
    }

    @Test fun directoryRetriesWithVerifiedAliasAndDeduplicatesPlatformIds() = runBlocking {
        val original = Recording(TrackRef(MusicPlatform.NETEASE, "1"), "Night — Walk", "Artist",
            "Album", 190_000, credits = listOf(SongArtist(1, "Artist", aliases = listOf("藝人"))))
        val queries = mutableListOf<String>()
        val candidate = Song(17, "Night Walk", "藝人", "Album", duration = 190_000,
            uri = "aura://qqmusic/qq17", cloud = true)
        val provider = object : CatalogProvider {
            override val platform = MusicPlatform.QQ
            override suspend fun songs(query: String, offset: Int, pageSize: Int): CloudPage<Song> {
                queries += query
                val tracks = if (queries.size == 1) emptyList() else listOf(candidate, candidate)
                return CloudPage(tracks, 0, false)
            }
        }
        val result = provider.lookupRecording(original, 1_000)
        assertEquals(listOf("Night — Walk Artist", "Night Walk 藝人"), queries)
        assertEquals(CatalogSearchOutcome.MATCHED, result.outcomes[MusicPlatform.QQ])
        assertEquals("qq17", result.matches.automaticAlternates(null).single().recording.ref.id)
    }
}
