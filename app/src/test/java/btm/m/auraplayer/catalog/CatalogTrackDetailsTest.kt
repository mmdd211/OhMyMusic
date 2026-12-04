package btm.m.auraplayer.catalog

import btm.m.auraplayer.data.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CatalogTrackDetailsTest {
    @Test fun callersShareOneDetailFetchAndReuseItsVerifiedTrack() = runBlocking {
        val count = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val ref = TrackRef(MusicPlatform.NETEASE, "700")
        val song = Song(700, "Test", "Artist", "Album", uri = "aura://netease/700", cloud = true)
        val details = CatalogTrackDetails({ 0L }) {
            count.incrementAndGet()
            release.await()
            song
        }
        val first = async { details.get(ref) }
        val second = async { details.get(ref) }
        release.complete(Unit)
        assertEquals(song, first.await())
        assertEquals(song, second.await())
        assertEquals(song, details.get(ref))
        assertEquals(1, count.get())
    }

    @Test fun detailForADifferentIdIsNeverUsedOrCached() = runBlocking {
        val count = AtomicInteger()
        val details = CatalogTrackDetails({ 0L }) {
            count.incrementAndGet()
            Song(701, "Other", "Artist", "Album", uri = "aura://netease/701", cloud = true)
        }
        val ref = TrackRef(MusicPlatform.NETEASE, "700")
        assertNull(details.get(ref))
        assertNull(details.get(ref))
        assertEquals(2, count.get())
    }
}
