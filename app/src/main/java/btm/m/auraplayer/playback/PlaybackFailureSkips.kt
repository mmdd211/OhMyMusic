package btm.m.auraplayer.playback

import androidx.media3.common.Player

internal fun failureSkipRepeatMode(repeatMode: Int): Int =
    if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else repeatMode

internal class PlaybackFailureSkips {
    private var queue = emptyList<String>()
    private val failed = mutableSetOf<Int>()

    fun reset() {
        queue = emptyList()
        failed.clear()
    }

    fun nextUnfailedIndex(playlist: List<String>, failedIndex: Int, nextIndex: (Int) -> Int): Int? {
        if (failedIndex !in playlist.indices) return null
        if (queue != playlist) {
            failed.clear()
            queue = playlist
        }
        failed.add(failedIndex)
        var candidate = nextIndex(failedIndex)
        repeat(playlist.size) {
            if (candidate !in playlist.indices || candidate == failedIndex) return null
            if (candidate !in failed) return candidate
            candidate = nextIndex(candidate)
        }
        return null
    }
}
