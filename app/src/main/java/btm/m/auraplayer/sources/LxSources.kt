package btm.m.auraplayer.sources

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.playback.PlaybackDiagnostics
import btm.m.auraplayer.playback.PlaybackRoute
import btm.m.auraplayer.playback.LxResolutionBudget
import btm.m.auraplayer.playback.RouteAttempt
import btm.m.auraplayer.playback.StreamQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException

internal fun alternateChoice(option: String): String? = when {
    option.startsWith("alternate:") -> option
    option.startsWith("alternate-account:") -> option.replaceFirst("alternate-account:", "alternate:")
    else -> null
}

internal enum class PlaybackSourceOrder { ORIGINAL_FIRST, ACCOUNT_FIRST, CUSTOM_FIRST, MANUAL }
internal enum class AccountPlayback { ANONYMOUS, MANUAL, AUTO }
internal data class SourceOptions(
    val order: PlaybackSourceOrder = PlaybackSourceOrder.ORIGINAL_FIRST,
    val accountPlayback: AccountPlayback = AccountPlayback.ANONYMOUS,
    val strictQuality: Boolean = false,
)

internal data class SelectedLxStream(val url: String, val quality: LxQuality, val source: LxSource)

internal class LxSources(private val context: Context, private val online: () -> Boolean) {
    val diagnostics = PlaybackDiagnostics(SystemClock::elapsedRealtime)
    private val network = SourceNetwork(online)
    private val sandbox = LxSandboxClient(context, network)
    private val store = LxSourceStore(context)
    private val budgets = linkedMapOf<Long, LxResolutionBudget>()
    private val settings = context.getSharedPreferences("ohmymusic.source-options", Context.MODE_PRIVATE)
    private val sourceOptions = MutableStateFlow(
        SourceOptions(
            PlaybackSourceOrder.entries.firstOrNull { it.name == settings.getString("order", null) }
                ?: PlaybackSourceOrder.ORIGINAL_FIRST,
            AccountPlayback.entries.firstOrNull { it.name == settings.getString("account", null) }
                ?: AccountPlayback.ANONYMOUS,
            settings.getBoolean("strict", false),
        ),
    )
    val sources: StateFlow<List<LxSource>> = store.sources
    val options: StateFlow<SourceOptions> = sourceOptions.asStateFlow()
    val storageError: String? get() = store.storageError
    val onlineEnabled: Boolean get() = online()
    private val recentRoutes = MutableStateFlow<Map<Uri, PlaybackRoute>>(emptyMap())
    val activeRoutes: StateFlow<Map<Uri, PlaybackRoute>> = recentRoutes.asStateFlow()

    internal fun report(uri: Uri, route: PlaybackRoute) {
        recentRoutes.update { ((it - uri) + (uri to route)).entries.toList().takeLast(128).associate { entry -> entry.toPair() } }
    }

    fun playbackBudget(session: Long?): LxResolutionBudget {
        if (session == null) return LxResolutionBudget(SystemClock::elapsedRealtime)
        return synchronized(budgets) {
            budgets[session] ?: LxResolutionBudget(SystemClock::elapsedRealtime).also {
                if (budgets.size >= 128) budgets.remove(budgets.keys.first())
                budgets[session] = it
            }
        }
    }

    fun cancelPlayback(session: Long) = sandbox.cancelPlayback(session)
    fun cancelAll() = sandbox.cancelAll()

    private fun LxSource.runtimeKey() = LxRuntimeKey(id, sha256, permission, independentPlayback)

    private fun refreshRuntime(id: String) {
        sandbox.invalidate(id, sources.value.firstOrNull { it.id == id && it.enabled }?.runtimeKey())
    }

    @Synchronized fun updateOptions(transform: (SourceOptions) -> SourceOptions) {
        val selection = transform(sourceOptions.value)
        settings.edit().putString("order", selection.order.name).putString("account", selection.accountPlayback.name)
            .putBoolean("strict", selection.strictQuality).apply()
        sourceOptions.value = selection
    }

    private fun routeKey(ref: TrackRef) = "${ref.platform.lxId}.${ref.id}"

    fun remembered(ref: TrackRef): String? = settings.getString("last." + routeKey(ref), null)

    fun confirmedAlternate(ref: TrackRef): String? = settings.getString("confirmed." + routeKey(ref), null)

    fun remember(ref: TrackRef, source: String?) {
        settings.edit().putString("last." + routeKey(ref), source).apply {
            source?.let(::alternateChoice)?.let { putString("confirmed." + routeKey(ref), it) }
        }.apply()
    }

    fun revokeAlternate(ref: TrackRef) {
        val old = confirmedAlternate(ref)
        settings.edit().remove("confirmed." + routeKey(ref)).apply {
            if (old != null && remembered(ref)?.let(::alternateChoice) == old) remove("last." + routeKey(ref))
        }.apply()
    }

    suspend fun importFile(uri: Uri, replacing: LxSource? = null): LxSource = withContext(Dispatchers.IO) {
        requireOnline()
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (name != null && !name.endsWith(".js", ignoreCase = true)) throw IOException("Select a .js file")
        val data = context.contentResolver.openInputStream(uri)?.use { it.readLimited(MAX_SOURCE_BYTES) }
            ?: throw IOException("Cannot open the selected script")
        install(data, name?.substringBeforeLast('.') ?: "LX", replacing?.remoteUrl,
            replacing?.permission ?: SourceNetworkPermission(), replacing)
    }

    suspend fun importUrl(
        raw: String,
        allowPrivateHttps: Boolean = false,
        replacing: LxSource? = null,
    ): LxSource = withContext(Dispatchers.IO) {
        requireOnline()
        val url = raw.trim().toHttpUrlOrNull()?.takeIf { it.isHttps } ?: throw IOException("Enter an HTTPS URL")
        val permission = replacing?.permission ?: SourceNetworkPermission(
            privateHttps = if (allowPrivateHttps) privateOrigin(url.toString()) else null,
        )
        val bytes = network.import(url.toString(), permission)
        install(bytes, url.host, url.toString(), permission, replacing)
    }

    suspend fun check(source: LxSource): LxResult = withContext(Dispatchers.IO) {
        requireOnline()
        sandbox.evaluate({ store.script(source) }, source.metadata, source.permission, isCurrent = { online() })
    }

    suspend fun replacePermission(source: LxSource, publicHttp: Boolean, privateAddress: String?) =
        withContext(Dispatchers.IO) {
            val permission = SourceNetworkPermission(
                publicHttp,
                privateAddress?.trim()?.takeIf(String::isNotEmpty)?.let { privateOrigin(it) },
            )
            store.change(source.id) { it.copy(permission = permission) }
            refreshRuntime(source.id)
        }

    suspend fun enable(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        if (enabled) requireOnline()
        store.change(id) { it.copy(enabled = enabled) }
        refreshRuntime(id)
    }

    suspend fun confirmIndependentPlayback(source: LxSource, confirmed: Boolean) = withContext(Dispatchers.IO) {
        store.change(source.id) {
            if (it.sha256 != source.sha256) throw IOException("The source changed during confirmation")
            it.copy(independentPlayback = confirmed)
        }
        refreshRuntime(source.id)
    }

    suspend fun move(id: String, delta: Int) = withContext(Dispatchers.IO) { store.move(id, delta) }
    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        store.delete(id)
        refreshRuntime(id)
    }

    fun eligible(trackRef: TrackRef, quality: StreamQuality): List<LxSource> {
        if (!online()) return emptyList()
        val strict = options.value.strictQuality
        return sources.value.filter { it.enabled && it.capabilities.select(trackRef.platform, quality, strict) != null }
    }

    suspend fun resolve(
        track: LxTrack,
        quality: StreamQuality,
        source: LxSource,
        attempt: RouteAttempt? = null,
    ): SelectedLxStream = withContext(Dispatchers.IO) {
        requireOnline()
        if (sources.value.none { it == source && it.enabled }) throw IOException("Source is disabled or was changed")
        val lxQuality = track.selectQuality(source.capabilities, quality, options.value.strictQuality)
            ?: throw IOException("Source does not support the requested quality")
        val result = try {
            sandbox.evaluate(
                { store.script(source) }, source.metadata, source.permission, track.request(lxQuality), attempt,
                key = source.runtimeKey(),
                isCurrent = { online() && sources.value.any { it == source && it.enabled } },
            )
        } catch (cancelled: kotlinx.coroutines.TimeoutCancellationException) {
            // Preserve caller cancellation, but report a local sandbox deadline as an ordinary source failure.
            currentCoroutineContext().ensureActive()
            throw IOException("Source timed out", cancelled)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            throw IOException(sourceMessage(failure), failure)
        }
        if (sources.value.none { it == source && it.enabled }) throw IOException("Source changed while resolving")
        val url = result.url ?: throw IOException("Source returned no playback URL")
        SelectedLxStream(url, lxQuality, source)
    }

    fun mediaClient(source: LxSource): OkHttpClient = network.client(source.permission)

    private suspend fun install(
        bytes: ByteArray,
        name: String,
        url: String?,
        permission: SourceNetworkPermission,
        replacing: LxSource?,
    ): LxSource {
        val parsed = LxScript.read(bytes, name)
        val initialized = sandbox.evaluate({ parsed.text }, parsed.metadata, permission, isCurrent = { online() })
        return store.install(parsed, initialized.capabilities, url, permission, replacing).also { refreshRuntime(it.id) }
    }

    private fun privateOrigin(url: String): PrivateSourceOrigin {
        val https = url.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?: throw IOException("The authorized origin must use HTTPS")
        val host = https.host.trimEnd('.')
        val addresses = Dns.SYSTEM.lookup(host).filter { address ->
            val proposed = PrivateSourceOrigin(host, https.port, setOf(address.hostAddress.orEmpty()))
            allowedAddress(host, address, SourceNetworkPermission(privateHttps = proposed)) &&
                !allowedAddress(host, address, SourceNetworkPermission())
        }.mapNotNull { it.hostAddress }.toSet()
        if (addresses.isEmpty()) throw IOException("The HTTPS origin does not resolve to a permitted private address")
        return PrivateSourceOrigin(host, https.port, addresses)
    }

    private fun requireOnline() {
        if (!online()) throw IOException("Cloud functions are disabled")
    }
}
