package btm.m.auraplayer.playback

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.sources.LxQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDiagnosticsTest {
    @Test fun alternativesAndDirectLinksHaveSeparateAttemptsAndRetainFailures() {
        var elapsed = 10L
        val diagnostics = PlaybackDiagnostics { elapsed }
        diagnostics.begin(1, MusicPlatform.QQ)
        val direct = checkNotNull(diagnostics.attempt(1, MusicPlatform.QQ, "private-source", "private-mid"))
        val alternate = checkNotNull(diagnostics.attempt(1, MusicPlatform.NETEASE, "private-source", "123"))
        assertEquals(direct.source, alternate.source)
        assertNotEquals(direct.number, alternate.number)

        direct.record(RouteStage.AUTHORIZATION_DENIED, status = 403, reason = RouteReason.CLIENT_RESTRICTED)
        elapsed = 25
        alternate.record(RouteStage.CATALOG_MATCHED)
        alternate.record(RouteStage.REQUEST_QUALITY, LxQuality.FLAC)
        alternate.record(RouteStage.PLAYING)

        val history = diagnostics.history.value.getValue(1)
        assertEquals(RouteStage.AUTHORIZATION_DENIED, history.events.first().stage)
        assertEquals(15L, history.events.last().elapsedMs)
        val summary = history.summary(1)
        assertTrue(summary.contains("HTTP 403 CLIENT_RESTRICTED"))
        assertTrue(summary.contains("REQUEST_QUALITY 15ms flac"))
        assertFalse(summary.contains("private"))
    }

    @Test fun evictedSessionsIgnoreLateEventsAndEachSessionHasABoundedHistory() {
        val diagnostics = PlaybackDiagnostics { 0L }
        diagnostics.begin(1, MusicPlatform.NETEASE)
        val expired = checkNotNull(diagnostics.attempt(1, MusicPlatform.NETEASE))
        for (session in 2L..11L) diagnostics.begin(session, MusicPlatform.QQ)
        expired.record(RouteStage.JS_EXCEPTION)
        assertEquals((2L..11L).toSet(), diagnostics.history.value.keys)
        assertNull(diagnostics.attempt(1, MusicPlatform.QQ))
        val current = checkNotNull(diagnostics.attempt(11, MusicPlatform.QQ))
        repeat(34) { current.record(RouteStage.HTTP_RESPONSE, status = 200 + it) }
        assertEquals(32, diagnostics.history.value.getValue(11).events.size)
        assertEquals(202, diagnostics.history.value.getValue(11).events.first().status)
    }
}
