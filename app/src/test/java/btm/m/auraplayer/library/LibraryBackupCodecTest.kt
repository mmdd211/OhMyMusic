package btm.m.auraplayer.library

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.data.Song
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryBackupCodecTest {
    @Test
    fun mixedPlaylistKeepsPlatformIdentityOrderAndUnplayableTracks() {
        val qq = LibraryTrack(TrackRef(MusicPlatform.QQ, "abc123"), "同名歌曲", qqSongId = 345)
        val wy = LibraryTrack(TrackRef(MusicPlatform.NETEASE, "345"), "同名歌曲")
        val mg = LibraryTrack(TrackRef(MusicPlatform.MIGU, "xyz"), "待接入歌曲")
        val snapshot = PersonalLibrarySnapshot(
            favorites = listOf(qq, wy, qq),
            playlists = listOf(PersonalPlaylist("demo", "跨平台歌单", listOf(wy, qq, wy, mg))),
            history = listOf(LibraryPlay(qq, 1000, 2)),
            bookmarks = listOf(LibraryBookmark("album", "wy", "21", "收藏专辑")),
        )

        val restored = LibraryBackupCodec.decode(LibraryBackupCodec.encode(snapshot))

        assertEquals(listOf(qq, wy), restored.favorites)
        assertEquals(listOf(wy, qq, mg), restored.playlists.single().tracks)
        assertEquals(snapshot.history, restored.history)
        assertEquals(snapshot.bookmarks, restored.bookmarks)
        assertEquals("aura://qqmusic/abc123", restored.favorites.first().song()?.uri)
        assertNull(restored.playlists.single().tracks.last().song())
    }

    @Test
    fun sensitiveUriParametersAndArtworkUserInfoAreExcluded() {
        val local = LibraryTrack.from(Song(1, "本地", "", "", uri = "content://media/external/audio/media/1?token=secret",
            artwork = "https://p1.music.126.net/cover.jpg?Cookie=secret"))
        val online = LibraryTrack.from(Song(2, "在线", "", "", uri = "aura://netease/2?cookie=secret",
            artwork = "https://username:secret@media.example/cover.jpg", cloud = true))

        requireNotNull(local)
        requireNotNull(online)
        val data = LibraryBackupCodec.encode(PersonalLibrarySnapshot(favorites = listOf(local, online))).decodeToString()

        assertFalse(data.contains("secret"))
        assertEquals("content://media/external/audio/media/1", local.ref.id)
        assertEquals("https://p1.music.126.net/cover.jpg", local.artwork)
        assertEquals("", online.artwork)
        assertNull(safeTrackRef(MusicPlatform.LOCAL, "file:///data/private/secret"))
        assertEquals("", publicArtwork("https://127.0.0.1/artwork"))
        assertEquals("", publicArtwork("https://p1.music.126.net.local/artwork"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesUnknownVersion() {
        LibraryBackupCodec.decode(JSONObject().put("format", LibraryBackupCodec.FORMAT).put("version", 99).toString().encodeToByteArray())
    }
}
