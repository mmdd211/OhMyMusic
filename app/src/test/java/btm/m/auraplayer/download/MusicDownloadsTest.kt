package btm.m.auraplayer.download

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicDownloadsTest {
    @Test
    fun recordsWrittenBeforeRebrandingKeepTheirOriginalFolderAndUri() {
        val uri = "content://media/external_primary/audio/media/42"
        val record = JSONObject().put("id", 123).put("uri", uri)
        val song = decodeDownloadedSong(record)

        assertEquals("Music/Aura Player/", song.relativePath)
        assertEquals(uri, song.uri)
    }

    @Test
    fun recordsWrittenAfterRebrandingKeepTheirStoredFolderAndUri() {
        val uri = "content://media/external_primary/audio/media/43"
        val record = JSONObject().put("id", 456).put("uri", uri)
            .put("relativePath", "Music/OhMyMusic/")
        val song = decodeDownloadedSong(record)

        assertEquals("Music/OhMyMusic/", song.relativePath)
        assertEquals(uri, song.uri)
    }
}
