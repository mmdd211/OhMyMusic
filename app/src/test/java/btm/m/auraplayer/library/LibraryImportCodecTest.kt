package btm.m.auraplayer.library

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class LibraryImportCodecTest {
    @Test
    fun readsCompressedModernFullBackupAndIgnoresItsSettings() {
        val file = gz("""{"type":"allData_v2","setting":{"account_token":"sensitive"},"playList":[
            {"id":"love","name":"我的收藏","list":[{"source":"wy","name":"Title","singer":"Artist","interval":"04:30",
                "meta":{"songId":123,"albumName":"Album","picUrl":"https://covers.example/cover.jpg?token=sensitive"}}]},
            {"id":"shared","name":"混合歌单","list":[
                {"source":"tx","name":"QQ","meta":{"songId":"QqMID","id":456,"strMediaMid":"MediaMID","albumMid":"AlbumMID"}},
                {"source":"kg","name":"酷狗","meta":{"songId":987,"hash":"abcdef"}},
                {"source":"local","name":"原本地","meta":{"filePath":"D:/private/sensitive.mp3","songId":"D:/private/sensitive.mp3"}},
                {"source":"unknown","name":"未知类型"}]}]}""")
        val result = LibraryImportCodec.decode(file)
        val favorites = result.snapshot.favorites
        val list = result.snapshot.playlists.single()
        assertEquals("allData_v2", result.format)
        assertEquals(270_000L, favorites.single().duration)
        assertEquals(listOf(MusicPlatform.QQ, MusicPlatform.KUGOU, MusicPlatform.LOCAL), list.tracks.map { it.ref.platform })
        assertEquals(456L, list.tracks[0].qqSongId)
        assertEquals("QqMID", list.tracks[0].ref.id)
        assertEquals("MediaMID", list.tracks[0].qqMediaMid)
        assertEquals("987", list.tracks[1].nativeSongId)
        assertNull(list.tracks[2].song())
        assertEquals(1, result.skipped)
        assertEquals(2, result.metadataOnly)
        assertFalse(LibraryBackupCodec.encode(result.snapshot).decodeToString().contains("sensitive"))
    }

    @Test
    fun readsBothSingleListVersionsAndRepeatedImportsUseSameIdentity() {
        val legacy = """{"type":"playListPart","data":{"id":"list1","name":"List","list":[
              {"source":"tx","name":"Old QQ","singer":"A","songmid":"ABC1","songId":239,"strMediaMid":"Media"},
              {"source":"mg","name":"Old MiGu","songmid":"70","copyrightId":"COPY001","interval":"1:02:03"},
              {"source":"tx","name":"Old QQ","songmid":"ABC1"}]}}"""
        val old = LibraryImportCodec.decode(legacy.encodeToByteArray())
        val modern = LibraryImportCodec.decode(gz("""{"type":"playListPart_v2","data":{"id":"list1","name":"List",
            "list":[{"source":"tx","name":"Old QQ","meta":{"songId":"ABC1","id":239,"strMediaMid":"Media"}}]}}"""))
        assertEquals(old.snapshot.playlists.single().id, modern.snapshot.playlists.single().id)
        assertEquals(2, old.snapshot.playlists.single().tracks.size)
        assertEquals(3_723_000L, old.snapshot.playlists.single().tracks.last().duration)
        assertEquals(TrackRef(MusicPlatform.MIGU, "COPY001"), old.snapshot.playlists.single().tracks.last().ref)
        assertEquals(1, old.metadataOnly)
    }

    @Test
    fun readsModernMultiListAndOldDefaultWrappers() {
        val track = """{"source":"wy","name":"Example","songmid":"12"}"""
        val list = """{"id":"default","name":"Default","list":[$track]}"""
        listOf("""{"type":"defautlList","data":$list}""", """{"type":"playList","data":[$list]}""",
            """{"type":"playList_v2","data":[$list]}""", """{"type":"allData","defaultList":$list}""").forEach { data ->
            assertEquals("12", LibraryImportCodec.decode(gz(data)).snapshot.playlists.single().tracks.single().ref.id)
        }
    }

    private fun gz(value: String): ByteArray = ByteArrayOutputStream().also { output ->
        GZIPOutputStream(output).use { it.write(value.encodeToByteArray()) }
    }.toByteArray()
}
