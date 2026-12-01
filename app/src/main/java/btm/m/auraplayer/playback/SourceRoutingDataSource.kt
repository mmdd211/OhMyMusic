package btm.m.auraplayer.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.PublicCatalog
import btm.m.auraplayer.catalog.RecordingMatch
import btm.m.auraplayer.catalog.Recording
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.data.NetworkTrafficPolicy
import btm.m.auraplayer.sources.LxSource
import btm.m.auraplayer.sources.LxSources
import btm.m.auraplayer.sources.AccountPlayback
import btm.m.auraplayer.sources.LxTrack
import btm.m.auraplayer.sources.PlaybackSourceOrder
import btm.m.auraplayer.sources.SelectedLxStream
import btm.m.auraplayer.sources.alternateChoice
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

internal const val ORIGINAL_AUDIO = "original"
internal const val ACCOUNT_AUDIO = "account"
internal const val FAILED_AUDIO_ROUTE_PARAM = "ohmyFailedRoute"
private const val NATIVE_AUDIO_ROUTE = "native"

internal class RoutedStreamReadException(
    val original: Uri,
    val route: String,
    cause: IOException,
) : IOException("PLAYBACK_ROUTE_READ_FAILED", cause)

internal fun Uri.revisedPlaybackSource(failedRoute: String? = null): Uri = buildUpon().clearQuery().apply {
    for (name in queryParameterNames) {
        if (name != "sourceRevision" && name != FAILED_AUDIO_ROUTE_PARAM) {
            getQueryParameters(name).forEach { appendQueryParameter(name, it) }
        }
    }
    appendQueryParameter("sourceRevision", android.os.SystemClock.elapsedRealtime().toString())
    if (failedRoute != null) appendQueryParameter(FAILED_AUDIO_ROUTE_PARAM, failedRoute)
}.build()

internal fun LxSources.nativeUsesAccount(uri: Uri): Boolean {
    if (uri.getQueryParameter("ohmyStandalone") != "1") return true
    val option = options.value.accountPlayback
    val forced = uri.getQueryParameter("ohmyCandidateAccount")
    if (forced != null) return forced == "1" && option != AccountPlayback.ANONYMOUS
    val remembered = uri.playbackTrackRef()?.let(::remembered)
    return when (option) {
        AccountPlayback.ANONYMOUS -> false
        AccountPlayback.MANUAL -> remembered == ACCOUNT_AUDIO
        AccountPlayback.AUTO -> remembered != ORIGINAL_AUDIO
    }
}

internal data class PlaybackOrigin(
    val platform: MusicPlatform,
    val sourceName: String?,
    val info: StreamInfo? = null,
    val accountBacked: Boolean = false,
)

internal fun Uri.playbackTrackRef(): TrackRef? {
    if (scheme != "aura") return null
    val platform = when (host) {
        "netease" -> MusicPlatform.NETEASE
        "qqmusic" -> MusicPlatform.QQ
        else -> return null
    }
    return lastPathSegment?.takeIf(String::isNotBlank)?.let { TrackRef(platform, it) }
}

@UnstableApi
internal class SourceRoutingDataSource(
    private val context: Context,
    private val nativeFactory: DataSource.Factory,
    private val sources: LxSources,
    private val catalog: PublicCatalog,
    private val hasAccount: (MusicPlatform) -> Boolean,
    private val authorized: (Uri, StreamQuality) -> Boolean,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private val attempted = mutableSetOf<String>()
    private var delegated: DataSource? = null
    private var pinnedStream: SelectedLxStream? = null
    private var nativePinned = false
    private var nativeAlternative: Pair<Uri, TrackRef>? = null
    private var track: Uri? = null
    private var activeRoute: String? = null

    override fun addTransferListener(transferListener: TransferListener) {
        if (transferListener !in listeners) listeners.add(transferListener)
        delegated?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        check(delegated == null)
        val uri = dataSpec.uri
        if (track != uri) {
            track = uri
            attempted.clear()
            pinnedStream = null
            nativePinned = false
            nativeAlternative = null
            activeRoute = null
        }
        val ref = uri.playbackTrackRef() ?: return openNative(dataSpec, null)
        if (!sources.onlineEnabled) throw IOException("CLOUD_DISABLED")
        pinnedStream?.let { return continueRoute { openCustom(dataSpec, ref, it) } }
        nativeAlternative?.let { (target, played) -> return continueRoute { openNative(dataSpec.withUri(target), ref, played) } }
        if (nativePinned) return continueRoute { openNative(dataSpec, ref) }

        val failedRoute = uri.getQueryParameter(FAILED_AUDIO_ROUTE_PARAM)
        val allowNative = failedRoute != NATIVE_AUDIO_ROUTE
        if (dataSpec.position > 0) {
            if (!allowNative) throw IOException("CANNOT_SWITCH_AT_BYTE_OFFSET")
            return openNative(dataSpec, ref)
        }
        val options = sources.options.value
        if (failedRoute != null) attempted.add(failedRoute)
        val selected = if (failedRoute == null) sources.remembered(ref) else null
        val desired = effectiveQuality(uri, ref.platform)
        val matching = if (options.strictQuality) emptyList() else sources.eligible(ref, desired)
        val candidateSources = when {
            selected == ORIGINAL_AUDIO || selected == ACCOUNT_AUDIO -> emptyList()
            selected != null -> matching.filter { it.id == selected }
            options.order == PlaybackSourceOrder.MANUAL -> emptyList()
            else -> matching
        }.filterNot { it.id in attempted }
        val preferCustom = selected != null && selected !in setOf(ORIGINAL_AUDIO, ACCOUNT_AUDIO) ||
            options.order == PlaybackSourceOrder.CUSTOM_FIRST
        val recording = uri.toLxTrack(ref)
        val manualAlternate = selected?.let(::alternateChoice)
        val requestedAlternateAccount = selected?.startsWith("alternate-account:") == true
        val accountFirst = options.order == PlaybackSourceOrder.ACCOUNT_FIRST &&
            options.accountPlayback == AccountPlayback.AUTO && !hasAccount(ref.platform)
        val explicitNative = selected == ORIGINAL_AUDIO || selected == ACCOUNT_AUDIO
        if (!explicitNative && recording != null && (accountFirst || manualAlternate != null)) {
            openAlternate(dataSpec, recording.recording, desired, manualAlternate, accountFirst, requestedAlternateAccount)?.let { return it }
        }
        var originalError: IOException? = null
        if (allowNative && (!preferCustom || explicitNative)) {
            try { return openNative(dataSpec, ref) }
            catch (failure: IOException) { originalError = failure }
        }
        if (recording != null && candidateSources.isNotEmpty()) {
            val fallback = runBlocking {
                withTimeoutOrNull(24_000) { trySources(dataSpec, recording, desired, candidateSources) }
            }
            if (fallback != null) return fallback
        }
        if (allowNative && originalError == null) {
            try { return openNative(dataSpec, ref) }
            catch (failure: IOException) { originalError = failure }
        }
        if (!explicitNative && manualAlternate == null && recording != null &&
            options.order != PlaybackSourceOrder.MANUAL
        ) openAlternate(dataSpec, recording.recording, desired, null, accountOnly = false)?.let { return it }
        throw originalError ?: IOException("NO_ALTERNATE_PLAYBACK_ROUTE")
    }

    private fun openAlternate(
        spec: DataSpec,
        recording: Recording,
        quality: StreamQuality,
        manualChoice: String?,
        accountOnly: Boolean,
        requestedAccount: Boolean = false,
    ): Long? {
        val matches = runBlocking { withTimeoutOrNull(9_000) { catalog.findOtherPlatforms(recording) } }.orEmpty()
        val confirmed = sources.confirmedAlternate(recording.ref)
        val candidate = if (manualChoice != null) matches.firstOrNull { it.choice == manualChoice }
        else matches.firstOrNull { it.choice == confirmed && it.choice !in attempted }
            ?: matches.filter { it.confidence == RecordingMatch.HIGH && it.choice !in attempted }.singleOrNull()
        if (candidate == null || candidate.choice in attempted) return null
        val eligibleAccount = hasAccount(candidate.recording.ref.platform)
        val login = eligibleAccount && when (sources.options.value.accountPlayback) {
            AccountPlayback.ANONYMOUS -> false
            AccountPlayback.MANUAL -> requestedAccount
            AccountPlayback.AUTO -> true
        }
        if (accountOnly && !login) return null
        attempted += candidate.choice
        val target = candidate.uri(spec.uri, quality.level, login)
        return try {
            openNative(spec.withUri(target), recording.ref, candidate.recording.ref).also {
                nativeAlternative = target to candidate.recording.ref
            }
        } catch (_: IOException) { null }
    }

    private suspend fun trySources(
        spec: DataSpec,
        recording: LxTrack,
        quality: StreamQuality,
        candidates: List<LxSource>,
    ): Long? {
        // Ask the original client for a complete stream before dispatching track metadata to scripts.
        // A preview, rejected or unknown entitlement cannot establish a grant.
        val grant = runCatching { authorized(spec.uri, quality) }.getOrDefault(false)
        if (!grant) return null
        for (source in candidates.take(3)) {
            attempted += source.id
            try {
                val stream = sources.resolve(recording, quality, source)
                val length = openCustom(spec, recording.recording.ref, stream)
                pinnedStream = stream
                return length
            } catch (_: IOException) {
                // Retry only before committing any bytes to Media3.
            }
        }
        return null
    }

    private fun effectiveQuality(uri: Uri, platform: MusicPlatform): StreamQuality {
        val preferences = PlaybackPreferences(context)
        val requested = StreamQuality.entries.firstOrNull { it.level == uri.getQueryParameter("quality") }
            ?: preferences.defaultQualityFor(platform == MusicPlatform.QQ)
        return preferences.effectiveQuality(requested,
            uri.getQueryParameter("manual") != "1" && NetworkTrafficPolicy.isMetered(context))
    }

    private fun openNative(spec: DataSpec, ref: TrackRef?, playbackRef: TrackRef? = ref): Long {
        val length = openWith(nativeFactory.createDataSource(), spec)
        nativePinned = true
        if (ref != null && playbackRef != null) {
            activeRoute = if (playbackRef == ref) NATIVE_AUDIO_ROUTE else "alternate:${playbackRef.platform.lxId}:${playbackRef.id}"
            val info = when (playbackRef.platform) {
                MusicPlatform.NETEASE -> playbackRef.id.toLongOrNull()?.let(PlaybackStreams.records::get)
                MusicPlatform.QQ -> PlaybackStreams.qqRecords[playbackRef.id]
                else -> null
            }
            sources.report(ref, PlaybackOrigin(playbackRef.platform, null, info,
                accountBacked = hasAccount(playbackRef.platform) && sources.nativeUsesAccount(spec.uri)))
        }
        return length
    }

    private fun openCustom(spec: DataSpec, ref: TrackRef, stream: SelectedLxStream): Long {
        val client = sources.mediaClient(stream.source)
        val media = OkHttpDataSource.Factory(client).createDataSource()
        val length = openWith(media, spec.buildUpon().setUri(Uri.parse(stream.url)).setKey(null).build())
        activeRoute = stream.source.id
        sources.report(ref, PlaybackOrigin(ref.platform, stream.source.metadata.name))
        return length
    }

    private fun openWith(source: DataSource, spec: DataSpec): Long {
        listeners.forEach(source::addTransferListener)
        return try {
            source.open(spec).also { delegated = source }
        } catch (failure: Exception) {
            runCatching { source.close() }
            throw failure
        }
    }

    private inline fun <T> continueRoute(read: () -> T): T = try {
        read()
    } catch (error: IOException) {
        val route = activeRoute
        val original = track
        if (route == null || original == null) throw error
        throw RoutedStreamReadException(original, route, error)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        continueRoute { checkNotNull(delegated).read(buffer, offset, length) }

    override fun getUri(): Uri? = delegated?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegated?.responseHeaders.orEmpty()

    override fun close() {
        val source = delegated ?: return
        delegated = null
        source.close()
    }
}

private fun Uri.toLxTrack(ref: TrackRef): LxTrack? {
    val name = getQueryParameter("lxTitle") ?: return null
    return LxTrack(
        Recording(ref, name, getQueryParameter("lxArtist").orEmpty(), getQueryParameter("lxAlbum").orEmpty(),
            getQueryParameter("lxDuration")?.toLongOrNull() ?: 0L,
            getQueryParameter("ohmyIsrc").orEmpty(), getQueryParameter("ohmyVersion").orEmpty()),
        albumId = getQueryParameter("lxAlbumId").orEmpty(),
        qqSongId = getQueryParameter("lxQqSongId")?.toLongOrNull(),
        qqMediaMid = getQueryParameter("lxMediaMid").orEmpty(),
        qqAlbumMid = getQueryParameter("lxAlbumMid").orEmpty(),
    )
}
