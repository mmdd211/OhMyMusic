package btm.m.auraplayer.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackFailureSkipsTest {
    private val skips = PlaybackFailureSkips()

    @Test
    fun stopsAfterOneFailedCycleInRepeatAll() {
        val queue = listOf("qq-a", "netease-b", "local-c")
        val next = { index: Int -> (index + 1) % queue.size }

        assertEquals(1, skips.nextUnfailedIndex(queue, 0, next))
        assertEquals(2, skips.nextUnfailedIndex(queue, 1, next))
        assertNull(skips.nextUnfailedIndex(queue, 2, next))
    }

    @Test
    fun respectsShuffleOrderAndKeepsDuplicateItemsDistinct() {
        val queue = listOf("qq-a", "qq-a", "local-b")
        val next = listOf(1, 2, 0)::get

        assertEquals(0, skips.nextUnfailedIndex(queue, 2, next))
        assertEquals(1, skips.nextUnfailedIndex(queue, 0, next))
        assertNull(skips.nextUnfailedIndex(queue, 1, next))
    }

    @Test
    fun stopsAtQueueEndEvenIfEarlierItemsWereNotTried() {
        val queue = listOf("qq-a", "local-b")

        assertNull(skips.nextUnfailedIndex(queue, 1) { -1 })
        assertNull(skips.nextUnfailedIndex(listOf("qq-a"), 0) { 0 })
    }

    @Test
    fun allowsPreviouslyFailedItemsAfterResetOrQueueChange() {
        val queue = listOf("qq-a", "local-b")
        val next = { index: Int -> 1 - index }

        assertEquals(1, skips.nextUnfailedIndex(queue, 0, next))
        skips.reset()
        assertEquals(0, skips.nextUnfailedIndex(queue, 1, next))
        assertEquals(1, skips.nextUnfailedIndex(listOf("netease-c", "local-b"), 0, next))
    }

    @Test
    fun repeatOneIsConvertedToOffWhileOtherRepeatModesRemain() {
        assertEquals(Player.REPEAT_MODE_OFF, failureSkipRepeatMode(Player.REPEAT_MODE_ONE))
        assertEquals(Player.REPEAT_MODE_ALL, failureSkipRepeatMode(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_OFF, failureSkipRepeatMode(Player.REPEAT_MODE_OFF))
    }
}
