package btm.m.auraplayer.library

import btm.m.auraplayer.data.CloudPage
import btm.m.auraplayer.data.CloudPlaylist
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialPlaylistCopyTest {
    @Test
    fun previewKeepsOriginalOrderAndCountsOmissionsAndDuplicates() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = collectOfficialPlaylist(CloudPlaylist(1, "test", 6, "")) { offset ->
            offsets += offset
            when (offset) {
                0 -> CloudPage(listOf(song(4), song(9), song(4)), 3, true, 6)
                3 -> CloudPage(listOf(song(2), song(7)), 6, false, 6)
                else -> error("Unexpected page")
            }
        }
        assertEquals(listOf(0, 3), offsets)
        assertEquals(listOf("4", "9", "2", "7"), result.tracks.map { it.ref.id })
        assertEquals(1, result.duplicates)
        assertEquals(1, result.omitted)
        assertTrue(result.incomplete)
    }

    @Test
    fun repeatedPageStopsAndReportsAnIncompletePreview() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = collectOfficialPlaylist(CloudPlaylist(2, "test", 4, "")) { offset ->
            offsets += offset
            CloudPage(listOf(song(11), song(12)), offset + 2, true, 4)
        }
        assertEquals(listOf(0, 2), offsets)
        assertTrue(result.incomplete)
        assertEquals(2, result.omitted)
    }

    @Test
    fun completePlaylistDoesNotReportLoss() = runBlocking {
        val result = collectOfficialPlaylist(CloudPlaylist(3, "test", 1, "")) {
            CloudPage(listOf(song(5)), 1, false, 1)
        }
        assertEquals(0, result.omitted)
        assertFalse(result.incomplete)
    }

    private fun song(id: Long) = Song(id, "Track $id", "artist", "", uri = "aura://netease/$id", cloud = true)
}
