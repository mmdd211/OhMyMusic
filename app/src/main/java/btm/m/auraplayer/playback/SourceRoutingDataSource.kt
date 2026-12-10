package btm.m.auraplayer.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.catalog.CatalogLookup
import btm.m.auraplayer.catalog.CatalogMatch
import btm.m.auraplayer.catalog.CatalogSearchOutcome
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.PlaybackCatalog
import btm.m.auraplayer.catalog.Recording
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.catalog.automaticAlternates
import btm.m.auraplayer.catalog.confirmedTrack
import btm.m.auraplayer.catalog.mergeCatalogMatches
import btm.m.auraplayer.data.NetworkTrafficPolicy
import btm.m.auraplayer.data.decodeLxQualitySizes
import btm.m.auraplayer.data.decodeSongArtists
import btm.m.auraplayer.library.publicArtwork
import btm.m.auraplayer.sources.LxSource
import btm.m.auraplayer.sources.LxSources
import btm.m.auraplayer.sources.AccountPlayback
import btm.m.auraplayer.sources.LX_RESOLVE_TIMEOUT_MS
import btm.m.auraplayer.sources.LxQuality
import btm.m.auraplayer.sources.LxTrack
import btm.m.auraplayer.sources.PlaybackSourceOrder
import btm.m.auraplayer.sources.SelectedLxStream
import btm.m.auraplayer.sources.SourcePolicyException
import btm.m.auraplayer.sources.alternateChoice
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InterruptedIOException

internal const val ORIGINAL_AUDIO = "original"
internal const val ACCOUNT_AUDIO = "account"
internal const val FAILED_AUDIO_ROUTE_PARAM = "ohmyFailedRoute"
internal const val SEARCH_PLAYBACK_PARAM = "ohmySearchPlayback"
internal const val PLAYBACK_SESSION_PARAM = "ohmyPlaybackSession"
private const val NATIVE_AUDIO_ROUTE = "native"
private const val MAX_CUSTOM_ATTEMPTS = 8
private const val MAX_PLAYBACK_ROUTE_ATTEMPTS = 16
private const val CUSTOM_TIMEOUT_MS = 40_000L

internal class LxResolutionBudget(private val clock: () -> Long) {
    private val deadline = clock() + CUSTOM_TIMEOUT_MS
    private var attempts = 0

    fun remainingMs(): Long = (deadline - clock()).coerceAtLeast(0)

    @Synchronized
    fun canAttempt(): Boolean = attempts < MAX_CUSTOM_ATTEMPTS && remainingMs() > 0

    @Synchronized
    fun tryAttempt(): Boolean {
        if (!canAttempt()) return false
        attempts++
        return true
    }
}
private val sourceRevision = java.util.concurrent.atomic.AtomicLong()
private val playbackSessionSequence = java.util.concurrent.atomic.AtomicLong()

internal fun nextPlaybackSession(): String = playbackSessionSequence.incrementAndGet().toString()

internal fun Uri.playbackSessionId(): Long? = getQueryParameter(PLAYBACK_SESSION_PARAM)?.toLongOrNull()

internal fun lxRouteId(ref: TrackRef, sourceId: String): String = "lx:$sourceId:${ref.platform.lxId}:${ref.id}"

internal fun CatalogMatch.lxTrack(): LxTrack {
    val kugou = trackInfo?.takeIf { it.ref.platform == MusicPlatform.KUGOU }
    val hashes = kugou?.let { mapOf(LxQuality.STANDARD to it.ref.id) + it.kugouQualityHashes }.orEmpty()
    return LxTrack(
        recording, picture, albumId, song?.qqTrackId ?: trackInfo?.qqSongId,
        (song?.qqMediaMid ?: trackInfo?.qqMediaMid).orEmpty(), (song?.qqAlbumMid ?: trackInfo?.qqAlbumMid).orEmpty(),
        kugouHash = kugou?.ref?.id.orEmpty(), qualities = hashes.keys,
        kugouSongId = kugou?.nativeSongId?.toLongOrNull(), kugouQualityHashes = hashes,
        miguSongMid = trackInfo?.takeIf { it.ref.platform == MusicPlatform.MIGU }?.nativeSongId.orEmpty(),
        qualitySizes = qualitySizes,
    ).withDetails(song)
}

internal class RoutedStreamReadException(
    val original: Uri,
    val route: String,
    cause: IOException,
) : IOException("PLAYBACK_ROUTE_READ_FAILED", cause)

internal fun nextPlaybackRouteExclusions(
    previous: List<String>, attempted: Set<String>, failedRoute: String,
): Set<String>? {
    if (failedRoute in previous) return null
    return (previous.toSet() + (attempted - failedRoute) + failedRoute).takeIf { it.size < MAX_PLAYBACK_ROUTE_ATTEMPTS }
}

internal fun Uri.revisedPlaybackSource(failedRoutes: Set<String> = emptySet()): Uri = buildUpon().clearQuery().apply {
    for (name in queryParameterNames) {
        if (name == "sourceRevision" || name == FAILED_AUDIO_ROUTE_PARAM) continue
        if (failedRoutes.isEmpty() && (name == SEARCH_PLAYBACK_PARAM || name == PLAYBACK_SESSION_PARAM)) continue
        getQueryParameters(name).forEach { appendQueryParameter(name, it) }
    }
    appendQueryParameter("sourceRevision", sourceRevision.incrementAndGet().toString())
    if (failedRoutes.isEmpty()) appendQueryParameter(PLAYBACK_SESSION_PARAM, nextPlaybackSession())
    failedRoutes.forEach { appendQueryParameter(FAILED_AUDIO_ROUTE_PARAM, it) }
}.build()

internal fun storedSourceForPlayback(remembered: String?, order: PlaybackSourceOrder, fromSearch: Boolean): String? =
    remembered.takeUnless { fromSearch && order == PlaybackSourceOrder.CUSTOM_FIRST }

private fun String.isScriptChoice(): Boolean = this != ORIGINAL_AUDIO && this != ACCOUNT_AUDIO && alternateChoice(this) == null

private fun LxSources.selectionForPlayback(uri: Uri, ref: TrackRef): String? =
    storedSourceForPlayback(remembered(ref), options.value.order, uri.getQueryParameter(SEARCH_PLAYBACK_PARAM) == "1")
        ?.takeIf { uri.getQueryParameter(FAILED_AUDIO_ROUTE_PARAM) == null || it.isScriptChoice() }

internal fun LxSources.canRecoverRoute(uri: Uri): Boolean =
    options.value.order != PlaybackSourceOrder.MANUAL ||
        uri.playbackTrackRef()?.let { selectionForPlayback(uri, it)?.isScriptChoice() } == true

internal fun LxSources.nativeUsesAccount(uri: Uri): Boolean {
    if (uri.getQueryParameter("ohmyStandalone") != "1") return true
    val option = options.value.accountPlayback
    val forced = uri.getQueryParameter("ohmyCandidateAccount")
    if (forced != null) return forced == "1" && option != AccountPlayback.ANONYMOUS
    val remembered = uri.playbackTrackRef()?.let { selectionForPlayback(uri, it) }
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
    val customRouteId: String? = null,
    val diagnosticAttempt: RouteAttempt? = null,
    val requestedLxQuality: LxQuality? = null,
)

internal enum class SourceRouteIssueKind {
    SOURCE_UNAVAILABLE, STRICT_QUALITY, QUALITY_UNAVAILABLE, AUTHORIZATION, SCRIPT, STREAM, TIMEOUT, BYTE_OFFSET, METADATA,
}

internal data class SourceRouteIssue(
    val kind: SourceRouteIssueKind,
    val sourceName: String? = null,
    val reason: RouteReason? = null,
)

internal data class PlaybackRoute(
    val origin: PlaybackOrigin? = null,
    val issue: SourceRouteIssue? = null,
    val attemptedRoutes: Set<String> = emptySet(),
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

private enum class AlternateRoute { ACCOUNT, CUSTOM, NATIVE }

@UnstableApi
internal class SourceRoutingDataSource(
    private val context: Context,
    private val nativeFactory: DataSource.Factory,
    private val sources: LxSources,
    private val catalog: PlaybackCatalog,
    private val hasAccount: (MusicPlatform) -> Boolean,
    private val authorized: (Uri, StreamQuality) -> StreamQuality?,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private val attempted = mutableSetOf<String>()
    private val verifiedQualities = mutableMapOf<Pair<Uri, StreamQuality>, StreamQuality?>()
    private var delegated: DataSource? = null
    private var pinnedStream: Pair<TrackRef, SelectedLxStream>? = null
    private var nativePinned = false
    private var nativeAlternative: Pair<Uri, TrackRef>? = null
    private var track: Uri? = null
    private var activeRoute: String? = null
    private var diagnosticSession: Long? = null
    private var lxIssue: SourceRouteIssue? = null
    private var customBudget: LxResolutionBudget? = null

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
            verifiedQualities.clear()
            pinnedStream = null
            nativePinned = false
            nativeAlternative = null
            activeRoute = null
            diagnosticSession = uri.playbackSessionId()
            lxIssue = null
            customBudget = null
        }
        val ref = uri.playbackTrackRef() ?: return openNative(dataSpec, null)
        diagnosticSession?.let { sources.diagnostics.begin(it, ref.platform) }
        if (!sources.onlineEnabled) {
            attempt(ref)?.record(RouteStage.SOURCE_UNAVAILABLE, reason = RouteReason.CLOUD_DISABLED)
            throw IOException("CLOUD_DISABLED")
        }
        pinnedStream?.let { (played, stream) -> return continueRoute { openCustom(dataSpec, played, stream) } }
        nativeAlternative?.let { (target, played) -> return continueRoute { openNative(dataSpec.withUri(target), ref, played) } }
        if (nativePinned) return continueRoute { openNative(dataSpec, ref) }

        val failedRoutes = uri.getQueryParameters(FAILED_AUDIO_ROUTE_PARAM)
        attempted.addAll(failedRoutes)
        val allowNative = NATIVE_AUDIO_ROUTE !in attempted
        val options = sources.options.value
        val selected = sources.selectionForPlayback(uri, ref)
        val manualAlternate = selected?.let(::alternateChoice)
        val explicitNative = selected == ORIGINAL_AUDIO || selected == ACCOUNT_AUDIO
        val explicitScript = selected?.takeIf { it.isScriptChoice() }
        val preferCustom = explicitScript != null || options.order == PlaybackSourceOrder.CUSTOM_FIRST
        val configuredSources = sources.sources.value.filter { it.enabled && (explicitScript == null || it.id == explicitScript) }
        val selectedSource = configuredSources.firstOrNull().takeIf { explicitScript != null }
        val lastFailed = failedRoutes.lastOrNull()
        sources.sources.value.firstOrNull { lastFailed?.startsWith("lx:${it.id}:") == true }?.let {
            lxIssue = SourceRouteIssue(SourceRouteIssueKind.STREAM, it.metadata.name)
        }
        if (dataSpec.position > 0) {
            if (!allowNative) throw IOException("CANNOT_SWITCH_AT_BYTE_OFFSET")
            if (explicitScript != null || preferCustom && configuredSources.isNotEmpty()) {
                lxIssue = SourceRouteIssue(SourceRouteIssueKind.BYTE_OFFSET, selectedSource?.metadata?.name)
            }
            return openNative(dataSpec, ref)
        }
        val desired = effectiveQuality(uri, ref.platform)
        val recording = uri.toLxTrack(ref)
        val automatic = !explicitNative && manualAlternate == null && options.order != PlaybackSourceOrder.MANUAL
        val scriptPlatforms = if (!options.strictQuality && (automatic || explicitScript != null)) {
            configuredSources.associateWith { source ->
                source.capabilities.qualities.keys.filterTo(mutableSetOf()) {
                    source.capabilities.select(it, desired, strict = false) != null
                }
            }.filterValues { it.isNotEmpty() }
        } else emptyMap()
        if (lxIssue == null && (explicitScript != null || selected == null && preferCustom && configuredSources.isNotEmpty())) {
            val sourceName = selectedSource?.metadata?.name
            lxIssue = when {
                explicitScript != null && selectedSource == null ->
                    SourceRouteIssue(SourceRouteIssueKind.SOURCE_UNAVAILABLE, sourceName)
                options.strictQuality -> SourceRouteIssue(SourceRouteIssueKind.STRICT_QUALITY, sourceName)
                scriptPlatforms.isEmpty() -> SourceRouteIssue(SourceRouteIssueKind.QUALITY_UNAVAILABLE, sourceName)
                recording == null -> SourceRouteIssue(SourceRouteIssueKind.METADATA, sourceName)
                else -> null
            }
        }
        val savedLookup by lazy {
            if (recording == null) CatalogLookup() else runBlocking {
                if (manualAlternate != null) catalog.findSaved(recording.recording, budgetMs = remainingCustomTime())
                else {
                    val platforms = scriptPlatforms.filterKeys { it.independentPlayback }.values.flatten().toSet()
                    catalog.findSaved(recording.recording, platforms, remainingCustomTime())
                }
            }
        }
        val onlineLookup by lazy {
            if (recording == null) CatalogLookup() else runBlocking {
                val platforms = catalog.nativePlatforms + scriptPlatforms.values.flatten() +
                    listOfNotNull(confirmedTrack(manualAlternate)?.platform)
                catalog.findOnline(recording.recording, remainingCustomTime(), platforms)
            }
        }
        val savedAlternates by lazy { savedLookup.matches }
        val confirmed by lazy { sources.confirmedAlternate(ref) }
        val onlineAlternates by lazy {
            val matches = onlineLookup.matches
            val choice = manualAlternate ?: confirmed
            val target = confirmedTrack(choice)
            if (recording == null || target?.platform !in catalog.onlinePlatforms || matches.any { it.choice == choice }) matches
            else matches + listOfNotNull(runBlocking {
                catalog.recheckConfirmed(recording.recording, choice, remainingCustomTime())
            })
        }
        val automaticOnline by lazy { onlineAlternates.automaticAlternates(confirmed) }
        fun tryScripts(): Long? {
            if (!automatic && explicitScript == null) return null
            if (explicitScript != null && selectedSource == null) {
                attempt(ref, explicitScript)?.record(RouteStage.SOURCE_UNAVAILABLE)
            }
            for (source in configuredSources) {
                val originalAttempt = attempt(ref, source.id)
                val stage = when {
                    options.strictQuality -> RouteStage.STRICT_QUALITY
                    recording == null -> RouteStage.TRACK_DATA_MISSING
                    ref.platform !in source.capabilities.qualities -> RouteStage.PLATFORM_UNSUPPORTED
                    ref.platform !in scriptPlatforms[source].orEmpty() -> RouteStage.QUALITY_UNAVAILABLE
                    else -> null
                }
                if (stage != null) originalAttempt?.record(stage)
            }
            if (recording == null || scriptPlatforms.isEmpty()) return null
            startCustomBudget()
            for ((source, platforms) in scriptPlatforms) {
                if (!sources.onlineEnabled || attempted.size >= MAX_PLAYBACK_ROUTE_ATTEMPTS) break
                if (customBudget?.canAttempt() != true) {
                    attempt(ref, source.id)?.record(RouteStage.TIMEOUT)
                    break
                }
                if (ref.platform in platforms) {
                    tryCustomSources(dataSpec, uri, recording, desired, listOf(source))?.let { return it }
                }
                val otherPlatforms = platforms - ref.platform
                if (otherPlatforms.isEmpty()) continue
                val saved = if (source.independentPlayback) {
                    savedAlternates.filter { it.recording.ref.platform in otherPlatforms }
                } else emptyList()
                val onlinePlatforms = otherPlatforms.intersect(catalog.onlinePlatforms)
                val online = if (onlinePlatforms.isEmpty()) emptyList()
                    else onlineAlternates.filter { it.recording.ref.platform in onlinePlatforms }
                val candidates = mergeCatalogMatches(saved, online).automaticAlternates(confirmed)
                openAlternates(dataSpec, ref, desired, candidates, AlternateRoute.CUSTOM, source.id)?.let { return it }
                val selectedPlatforms = candidates.mapTo(mutableSetOf()) { it.recording.ref.platform }
                for (platform in otherPlatforms - selectedPlatforms) {
                    val outcome = when {
                        platform in onlinePlatforms -> onlineLookup.outcomes[platform]
                        source.independentPlayback -> savedLookup.outcomes[platform]
                        else -> null
                    }
                    val stage = when (outcome) {
                        CatalogSearchOutcome.MATCHED, CatalogSearchOutcome.FILTERED -> RouteStage.CATALOG_FILTERED
                        CatalogSearchOutcome.UNAVAILABLE -> RouteStage.CATALOG_UNAVAILABLE
                        CatalogSearchOutcome.FAILED -> RouteStage.CATALOG_FAILED
                        CatalogSearchOutcome.TIMEOUT -> RouteStage.TIMEOUT
                        else -> if (saved.any { it.recording.ref.platform == platform })
                            RouteStage.CATALOG_FILTERED else RouteStage.CATALOG_EMPTY
                    }
                    diagnosticSession?.let { sources.diagnostics.attempt(it, platform, source.id)?.record(stage) }
                }
            }
            return null
        }
        val requestedAlternateAccount = selected?.startsWith("alternate-account:") == true
        val accountFirst = selected == null && options.order == PlaybackSourceOrder.ACCOUNT_FIRST &&
            options.accountPlayback == AccountPlayback.AUTO && !hasAccount(ref.platform)
        if (manualAlternate != null) {
            if (!requestedAlternateAccount && !options.strictQuality && configuredSources.isNotEmpty()) startCustomBudget()
            val saved = savedAlternates.firstOrNull { it.choice == manualAlternate }
            val match = if (saved == null || saved.recording.ref.platform in catalog.onlinePlatforms) {
                onlineAlternates.firstOrNull { it.choice == manualAlternate } ?: saved
            } else saved
            val chosen = listOfNotNull(match)
            val route = if (requestedAlternateAccount) AlternateRoute.ACCOUNT else AlternateRoute.NATIVE
            openAlternates(dataSpec, ref, desired, chosen, route, manual = true)?.let { return it }
            if (!requestedAlternateAccount) {
                openAlternates(dataSpec, ref, desired, chosen, AlternateRoute.CUSTOM)?.let { return it }
            }
        } else if (accountFirst) {
            openAlternates(dataSpec, ref, desired, automaticOnline, AlternateRoute.ACCOUNT)?.let { return it }
        }
        var originalError: IOException? = null
        var originalPreview = false
        fun tryOriginal(): Long? =
            try {
                attempted.add(NATIVE_AUDIO_ROUTE)
                attempt(ref)?.record(RouteStage.STARTED)
                val allowPreview = recording == null || (!automatic && scriptPlatforms.keys.none(LxSource::independentPlayback))
                openCompleteNative(dataSpec, ref, ref, allowPreview).also { originalPreview = it == null }
            } catch (failure: IOException) {
                attempt(ref)?.recordMediaFailure(failure)
                originalError = failure
                null
            }
        if (allowNative && ((!preferCustom && manualAlternate == null) || explicitNative)) {
            tryOriginal()?.let { return it }
        }
        tryScripts()?.let { return it }
        if (allowNative && originalError == null && !originalPreview) tryOriginal()?.let { return it }
        if (automatic) {
            openAlternates(dataSpec, ref, desired, automaticOnline, AlternateRoute.NATIVE)?.let { return it }
        }
        if (originalPreview) {
            try { return openNative(dataSpec, ref) }
            catch (failure: IOException) { originalError = failure }
        }
        lxIssue?.let { sources.report(uri, PlaybackRoute(issue = it)) }
        throw originalError ?: IOException("NO_ALTERNATE_PLAYBACK_ROUTE")
    }

    private fun openAlternates(
        spec: DataSpec,
        original: TrackRef,
        quality: StreamQuality,
        candidates: List<CatalogMatch>,
        route: AlternateRoute,
        selectedSource: String? = null,
        manual: Boolean = false,
    ): Long? {
        for (candidate in candidates) {
            if (!sources.onlineEnabled || attempted.size >= MAX_PLAYBACK_ROUTE_ATTEMPTS) return null
            val ref = candidate.recording.ref
            val login = hasAccount(ref.platform) && when (sources.options.value.accountPlayback) {
                AccountPlayback.ANONYMOUS -> false
                AccountPlayback.MANUAL -> manual && route == AlternateRoute.ACCOUNT
                AccountPlayback.AUTO -> true
            }
            val target = candidate.uri(spec.uri, quality.level, login)
            if (route == AlternateRoute.CUSTOM) {
                if (sources.options.value.strictQuality) return null
                val eligible = sources.eligible(ref, quality)
                    .filter { (selectedSource == null || it.id == selectedSource) && lxRouteId(ref, it.id) !in attempted }
                tryCustomSources(spec, target, candidate.lxTrack(), quality, eligible)?.let { return it }
            } else {
                if (target == null || route == AlternateRoute.ACCOUNT && !login) continue
                if (target.playbackTrackRef() != ref || !attempted.add(candidate.choice)) continue
                attempt(ref)?.record(RouteStage.CATALOG_MATCHED)
                try {
                    openCompleteNative(spec.withUri(target), original, ref, allowPreview = manual)?.let {
                        nativeAlternative = target to ref
                        return it
                    }
                } catch (failure: IOException) {
                    attempt(ref)?.recordMediaFailure(failure)
                }
            }
        }
        return null
    }

    private fun tryCustomSources(
        spec: DataSpec,
        authorizationUri: Uri?,
        recording: LxTrack,
        quality: StreamQuality,
        candidates: List<LxSource>,
    ): Long? {
        if (candidates.isEmpty()) return null
        val budget = startCustomBudget()
        return runBlocking { trySources(spec, authorizationUri, recording, quality, candidates, budget) }
    }

    private suspend fun trySources(
        spec: DataSpec,
        authorizationUri: Uri?,
        recording: LxTrack,
        quality: StreamQuality,
        candidates: List<LxSource>,
        budget: LxResolutionBudget,
    ): Long? {
        val originalQuality by lazy {
            authorizationUri?.let { uri ->
                val key = uri to quality
                if (key !in verifiedQualities) verifiedQualities[key] = runCatching { authorized(uri, quality) }.getOrNull()
                verifiedQualities[key]
            }
        }
        val ref = recording.recording.ref
        var hydrated = recording
        var checkedDetails = false
        for (source in candidates) {
            if (attempted.size >= MAX_PLAYBACK_ROUTE_ATTEMPTS) break
            val routeId = lxRouteId(ref, source.id)
            if (routeId in attempted) continue
            if (!budget.tryAttempt()) {
                if (lxIssue == null) lxIssue = SourceRouteIssue(SourceRouteIssueKind.TIMEOUT, source.metadata.name)
                attempt(ref, source.id)?.record(RouteStage.TIMEOUT)
                break
            }
            attempted.add(routeId)
            val diagnostic = attempt(ref, source.id)
            if (ref != spec.uri.playbackTrackRef()) diagnostic?.record(RouteStage.CATALOG_MATCHED)
            diagnostic?.record(RouteStage.STARTED)
            val grantedQuality = source.playbackQuality(quality) { originalQuality }
            if (grantedQuality == null) {
                diagnostic?.record(RouteStage.AUTHORIZATION_DENIED, reason = RouteReason.OFFICIAL_PLAYBACK)
                if (lxIssue == null) lxIssue = SourceRouteIssue(SourceRouteIssueKind.AUTHORIZATION, source.metadata.name)
                continue
            }
            if (!checkedDetails && hydrated.needsMobileDetails) {
                checkedDetails = true
                val remaining = budget.remainingMs()
                hydrated = hydrated.withDetails(catalog.trackDetails(ref, remaining))
            }
            if (!hydrated.hasRequiredMetadata) {
                diagnostic?.record(RouteStage.TRACK_DATA_MISSING)
                lxIssue = SourceRouteIssue(SourceRouteIssueKind.METADATA, source.metadata.name)
                continue
            }
            val requestedQuality = hydrated.selectQuality(source.capabilities, grantedQuality, strict = false)
            if (requestedQuality == null) {
                diagnostic?.record(RouteStage.QUALITY_UNAVAILABLE)
                lxIssue = SourceRouteIssue(SourceRouteIssueKind.QUALITY_UNAVAILABLE, source.metadata.name)
                continue
            }
            if (requestedQuality.aura < quality) {
                diagnostic?.record(RouteStage.QUALITY_DOWNGRADED, requestedQuality,
                    reason = RouteReason.HIGHER_HAS_NO_LX_TIER.takeIf { quality == StreamQuality.HIGHER })
            }
            diagnostic?.record(RouteStage.REQUEST_QUALITY, requestedQuality,
                reason = if (source.independentPlayback) RouteReason.INDEPENDENT_SOURCE else RouteReason.OFFICIAL_PLAYBACK)
            val stream = try {
                val remaining = minOf(LX_RESOLVE_TIMEOUT_MS, budget.remainingMs())
                withTimeoutOrNull(remaining) { sources.resolve(hydrated, grantedQuality, source, diagnostic) }
            } catch (failure: IOException) {
                val causes = generateSequence<Throwable>(failure) { it.cause }.take(8).toList()
                val blocked = causes.filterIsInstance<SourcePolicyException>().firstOrNull()
                val restricted = causes.any { it.message.orEmpty().contains("仅支持当前已授权的客户端") }
                val reason = blocked?.reason ?: RouteReason.CLIENT_RESTRICTED.takeIf { restricted }
                val stage = when {
                    restricted -> RouteStage.AUTHORIZATION_DENIED
                    blocked != null -> RouteStage.RETURNED_URL_REJECTED
                    causes.any { it is InterruptedIOException || it is kotlinx.coroutines.TimeoutCancellationException } -> RouteStage.TIMEOUT
                    else -> RouteStage.JS_EXCEPTION
                }
                diagnostic?.record(stage, requestedQuality, reason = reason)
                val kind = if (stage == RouteStage.TIMEOUT) SourceRouteIssueKind.TIMEOUT else SourceRouteIssueKind.SCRIPT
                lxIssue = SourceRouteIssue(kind, source.metadata.name, reason)
                continue
            }
            if (stream == null) {
                diagnostic?.record(RouteStage.TIMEOUT, requestedQuality)
                lxIssue = SourceRouteIssue(SourceRouteIssueKind.TIMEOUT, source.metadata.name)
                continue
            }
            diagnostic?.record(RouteStage.URL_RESOLVED, stream.quality)
            try {
                val length = openCustom(spec, ref, stream)
                pinnedStream = ref to stream
                lxIssue = null
                return length
            } catch (failure: IOException) {
                diagnostic?.recordMediaFailure(failure)
                lxIssue = SourceRouteIssue(SourceRouteIssueKind.STREAM, source.metadata.name)
            }
        }
        return null
    }

    private fun startCustomBudget(): LxResolutionBudget =
        customBudget ?: sources.playbackBudget(diagnosticSession).also { customBudget = it }

    private fun remainingCustomTime(): Long = customBudget?.remainingMs() ?: CUSTOM_TIMEOUT_MS

    private fun attempt(ref: TrackRef, source: String? = null): RouteAttempt? =
        diagnosticSession?.let { sources.diagnostics.attempt(it, ref.platform, source, ref.id) }

    private fun effectiveQuality(uri: Uri, platform: MusicPlatform): StreamQuality {
        val preferences = PlaybackPreferences(context)
        val requested = StreamQuality.entries.firstOrNull { it.level == uri.getQueryParameter("quality") }
            ?: preferences.defaultQualityFor(platform == MusicPlatform.QQ)
        return preferences.effectiveQuality(requested,
            uri.getQueryParameter("manual") != "1" && NetworkTrafficPolicy.isMetered(context))
    }

    private fun openNative(spec: DataSpec, ref: TrackRef?, playbackRef: TrackRef? = ref): Long {
        val length = openWith(nativeFactory.createDataSource(), spec)
        pinNative(spec, ref, playbackRef, playbackRef?.let(::nativeStreamInfo))
        return length
    }

    private fun openCompleteNative(spec: DataSpec, original: TrackRef, played: TrackRef, allowPreview: Boolean): Long? {
        val length = openWith(nativeFactory.createDataSource(), spec)
        val info = nativeStreamInfo(played)
        if (!allowPreview && info?.isTrial == true) {
            attempt(played)?.record(RouteStage.AUTHORIZATION_DENIED, reason = RouteReason.OFFICIAL_PLAYBACK)
            close()
            return null
        }
        pinNative(spec, original, played, info)
        return length
    }

    private fun nativeStreamInfo(ref: TrackRef): StreamInfo? = when (ref.platform) {
        MusicPlatform.NETEASE -> ref.id.toLongOrNull()?.let(PlaybackStreams.records::get)
        MusicPlatform.QQ -> PlaybackStreams.qqRecords[ref.id]
        else -> null
    }

    private fun pinNative(spec: DataSpec, ref: TrackRef?, playbackRef: TrackRef?, info: StreamInfo?) {
        nativePinned = true
        if (ref != null && playbackRef != null) {
            val routeId = if (playbackRef == ref) NATIVE_AUDIO_ROUTE else "alternate:${playbackRef.platform.lxId}:${playbackRef.id}"
            activeRoute = routeId
            attempted.add(routeId)
            val diagnostic = attempt(playbackRef)
            diagnostic?.record(RouteStage.MEDIA_OPENED)
            val origin = PlaybackOrigin(playbackRef.platform, null, info,
                accountBacked = hasAccount(playbackRef.platform) && sources.nativeUsesAccount(spec.uri),
                diagnosticAttempt = diagnostic)
            track?.let { sources.report(it, PlaybackRoute(origin, lxIssue, attempted.toSet())) }
        }
    }

    private fun openCustom(spec: DataSpec, ref: TrackRef, stream: SelectedLxStream): Long {
        val client = sources.mediaClient(stream.source)
        val version = BuildConfig.VERSION_NAME.substringBefore(' ')
        val media = OkHttpDataSource.Factory(client)
            .setUserAgent("OhMyMusic/$version (https://github.com/mmdd211/OhMyMusic)")
            .createDataSource()
        val length = openWith(media, spec.buildUpon().setUri(Uri.parse(stream.url)).setKey(null).build())
        val routeId = lxRouteId(ref, stream.source.id)
        activeRoute = routeId
        val diagnostic = attempt(ref, stream.source.id)
        diagnostic?.record(RouteStage.MEDIA_OPENED, stream.quality)
        sources.report(spec.uri, PlaybackRoute(PlaybackOrigin(
            ref.platform, stream.source.metadata.name, customRouteId = routeId, diagnosticAttempt = diagnostic,
            requestedLxQuality = stream.quality,
        ), attemptedRoutes = attempted.toSet()))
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

internal fun RouteAttempt.recordMediaFailure(failure: Throwable) {
    val causes = generateSequence(failure) { it.cause }.take(8).toList()
    val blocked = causes.filterIsInstance<SourcePolicyException>().firstOrNull()
    val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
    val stage = when {
        blocked?.redirect == true -> RouteStage.MEDIA_REDIRECT_REJECTED
        blocked != null -> RouteStage.MEDIA_URL_REJECTED
        causes.any { it is InterruptedIOException } -> RouteStage.TIMEOUT
        else -> RouteStage.MEDIA_CONNECTION_FAILED
    }
    record(stage, status = status, reason = blocked?.reason)
}

private fun Uri.toLxTrack(ref: TrackRef): LxTrack? {
    val name = getQueryParameter("lxTitle") ?: return null
    return LxTrack(
        Recording(ref, name, getQueryParameter("lxArtist").orEmpty(), getQueryParameter("lxAlbum").orEmpty(),
            getQueryParameter("lxDuration")?.toLongOrNull() ?: 0L,
            getQueryParameter("ohmyIsrc").orEmpty(), getQueryParameter("ohmyVersion").orEmpty(),
            decodeSongArtists(getQueryParameter("lxCredits")?.takeIf { it.length <= 450 })),
        picture = publicArtwork(getQueryParameter("lxPicture").orEmpty()),
        albumId = getQueryParameter("lxAlbumId").orEmpty(),
        qqSongId = getQueryParameter("lxQqSongId")?.toLongOrNull(),
        qqMediaMid = getQueryParameter("lxMediaMid").orEmpty(),
        qqAlbumMid = getQueryParameter("lxAlbumMid").orEmpty(),
        qualitySizes = decodeLxQualitySizes(getQueryParameter("lxFileSizes")),
    )
}
