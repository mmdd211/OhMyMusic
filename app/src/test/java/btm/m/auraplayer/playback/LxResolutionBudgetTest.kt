package btm.m.auraplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LxResolutionBudgetTest {
    @Test fun usesOneDeadlineAndCapsAttempts() {
        var time = 500L
        val budget = LxResolutionBudget { time }
        time += 12_000
        assertEquals(28_000L, budget.remainingMs())
        repeat(8) { assertTrue(budget.tryAttempt()) }
        assertFalse(budget.tryAttempt())
        time += 40_000
        assertEquals(0L, budget.remainingMs())
    }
}
