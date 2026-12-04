package btm.m.auraplayer.playback

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.sources.LxQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class RouteStage {
    STARTED, PLATFORM_UNSUPPORTED, SOURCE_UNAVAILABLE, TRACK_DATA_MISSING,
    CATALOG_FAILED, CATALOG_EMPTY, CATALOG_FILTERED, CATALOG_MATCHED,
    AUTHORIZATION_DENIED, QUALITY_UNAVAILABLE, STRICT_QUALITY, REQUEST_QUALITY,
    JS_EXCEPTION, HTTP_FAILED, HTTP_RESPONSE, TIMEOUT, URL_REJECTED, REDIRECT_REJECTED,
    URL_RESOLVED, MEDIA_CONNECTION_FAILED, MEDIA_OPENED, DECODING_FAILED, PLAYER_FAILED, PLAYING,
}

internal enum class RouteReason {
    CLOUD_DISABLED, INVALID_URL, URL_CREDENTIALS, HTTPS_REQUIRED, ADDRESS_BLOCKED, INVALID_REDIRECT,
    REDIRECT_LIMIT, REDIRECT_BODY, UPSTREAM_AUTHORIZATION, CLIENT_RESTRICTED, SANDBOX_DISCONNECTED,
    INDEPENDENT_SOURCE, OFFICIAL_PLAYBACK,
}

internal data class RouteEvent(
    val attempt: Int,
    val source: Int?,
    val platform: MusicPlatform,
    val stage: RouteStage,
    val elapsedMs: Long,
    val quality: LxQuality?,
    val status: Int?,
    val reason: RouteReason?,
)

internal data class PlaybackTrace(val platform: MusicPlatform, val events: List<RouteEvent>) {
    fun summary(session: Long): String = buildString {
        appendLine("Playback $session · ${platform.lxId}")
        for (event in events) {
            append("#${event.attempt} ")
            event.source?.let { append("source#$it ") }
            append("${event.platform.lxId} ${event.stage.name} ${event.elapsedMs}ms")
            event.quality?.let { append(" ${it.code}") }
            event.status?.let { append(" HTTP $it") }
            event.reason?.let { append(" ${it.name}") }
            appendLine()
        }
    }.trimEnd()
}

internal class PlaybackDiagnostics(private val now: () -> Long) {
    private data class Session(
        val startedAt: Long,
        val attempts: MutableMap<AttemptKey, RouteAttempt> = mutableMapOf(),
        val sources: MutableMap<String, Int> = mutableMapOf(),
    )
    private data class AttemptKey(val source: String?, val platform: MusicPlatform, val track: String?)

    private val sessions = linkedMapOf<Long, Session>()
    private val current = MutableStateFlow<Map<Long, PlaybackTrace>>(emptyMap())
    val history = current.asStateFlow()

    @Synchronized
    fun begin(id: Long, platform: MusicPlatform) {
        if (id in sessions) return
        if (sessions.size == 10) sessions.remove(sessions.keys.first())
        sessions[id] = Session(now())
        current.value = current.value.filterKeys(sessions::containsKey) + (id to PlaybackTrace(platform, emptyList()))
    }

    @Synchronized
    fun attempt(session: Long, platform: MusicPlatform, source: String? = null, track: String? = null): RouteAttempt? {
        val entry = sessions[session] ?: return null
        return entry.attempts.getOrPut(AttemptKey(source, platform, track)) {
            val sourceNumber = source?.let { entry.sources.getOrPut(it) { entry.sources.size + 1 } }
            RouteAttempt(session, entry.attempts.size + 1, sourceNumber, platform, this)
        }
    }

    @Synchronized
    fun record(
        attempt: RouteAttempt,
        stage: RouteStage,
        quality: LxQuality?,
        status: Int?,
        reason: RouteReason?,
    ) {
        val session = sessions[attempt.session] ?: return
        val trace = current.value[attempt.session] ?: return
        val event = RouteEvent(attempt.number, attempt.source, attempt.platform, stage,
            (now() - session.startedAt).coerceAtLeast(0), quality, status?.takeIf { it in 100..599 }, reason)
        val last = trace.events.lastOrNull()
        if (last?.copy(elapsedMs = event.elapsedMs) == event) return
        val updated = trace.copy(events = (trace.events + event).takeLast(32))
        current.value = current.value + (attempt.session to updated)
    }
}

internal class RouteAttempt(
    val session: Long,
    val number: Int,
    val source: Int?,
    val platform: MusicPlatform,
    private val diagnostics: PlaybackDiagnostics,
) {
    fun record(stage: RouteStage, quality: LxQuality? = null, status: Int? = null, reason: RouteReason? = null) {
        diagnostics.record(this, stage, quality, status, reason)
    }
}
