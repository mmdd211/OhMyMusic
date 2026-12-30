package btm.m.auraplayer.sources

import android.content.Context
import android.util.AtomicFile
import btm.m.auraplayer.playback.StreamQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class LxSource(
    val id: String,
    val metadata: LxMetadata,
    val sha256: String,
    val remoteUrl: String?,
    val enabled: Boolean = false,
    val permission: SourceNetworkPermission = SourceNetworkPermission(),
    val capabilities: LxCapabilities = LxCapabilities(emptyMap()),
    val independentPlayback: Boolean = false,
) {
    fun playbackQuality(requested: StreamQuality, originalQuality: () -> StreamQuality?): StreamQuality? =
        if (independentPlayback) requested else lxQualityCeiling(requested, originalQuality())

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("metadata", metadata.toJson()).put("sha256", sha256)
        .put("remoteUrl", remoteUrl).put("enabled", enabled).put("publicHttp", permission.publicHttp)
        .put("capabilities", capabilities.toJson())
        .put("independentPlayback", independentPlayback)
        .apply {
            permission.privateHttps?.let {
                put("privateHttps", JSONObject().put("host", it.host).put("port", it.port)
                    .put("addresses", JSONArray(it.addresses.toList())))
            }
        }

    companion object {
        fun fromJson(json: JSONObject): LxSource {
            val private = json.optJSONObject("privateHttps")?.let {
                val values = it.getJSONArray("addresses")
                PrivateSourceOrigin(it.getString("host"), it.getInt("port"),
                    (0 until values.length()).map(values::getString).toSet())
            }
            val hash = json.getString("sha256")
            require(hash.matches(Regex("[a-f0-9]{64}"))) { "Invalid source digest" }
            return LxSource(
                id = json.getString("id"), metadata = LxMetadata.fromJson(json.getJSONObject("metadata")),
                sha256 = hash, remoteUrl = json.optString("remoteUrl").ifBlank { null },
                enabled = json.optBoolean("enabled"),
                permission = SourceNetworkPermission(json.optBoolean("publicHttp"), private),
                capabilities = LxCapabilities.fromJson(json.optJSONObject("capabilities") ?: JSONObject()),
                independentPlayback = json.optBoolean("independentPlayback"),
            )
        }
    }
}

internal fun carriedIndependentPlayback(replacing: LxSource?, sha256: String): Boolean =
    replacing?.sha256 == sha256 && replacing.independentPlayback

internal class LxSourceStore(
    private val folder: File,
    private val readFile: (File) -> ByteArray? = ::readAtomicFile,
    private val writeFile: (File, ByteArray) -> Unit = ::writeAtomicFile,
) {
    constructor(context: Context) : this(File(context.filesDir, "lx-sources"))

    private val index = File(folder, "index.json")
    var storageError: String? = null
        private set
    private val mutableSources = MutableStateFlow(readIndex())
    val sources: StateFlow<List<LxSource>> = mutableSources.asStateFlow()

    @Synchronized fun install(
        script: LxScript,
        capabilities: LxCapabilities,
        remoteUrl: String?,
        permission: SourceNetworkPermission,
        replacing: LxSource? = null,
    ): LxSource {
        storageError?.let { throw IOException(it) }
        val old = mutableSources.value
        if (replacing != null && old.none { it == replacing }) throw IOException("The source changed during update")
        if (old.any { it.sha256 == script.sha256 && it.id != replacing?.id }) {
            throw IOException("This source script is already installed")
        }
        if (replacing == null && old.size >= 24) throw IOException("Too many installed sources")
        val replacement = LxSource(replacing?.id ?: UUID.randomUUID().toString(), script.metadata, script.sha256,
            remoteUrl, replacing?.enabled ?: false, permission, capabilities,
            independentPlayback = carriedIndependentPlayback(replacing, script.sha256))
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create source directory")
        val scriptData = scriptFile(script.sha256)
        if (!scriptData.isFile) writeFile(scriptData, script.text.toByteArray(Charsets.UTF_8))
        val next = if (replacing == null) old + replacement else old.map { if (it.id == replacing.id) replacement else it }
        save(next)
        replacing?.sha256?.let { cleanScript(it, next) }
        return replacement
    }

    @Synchronized fun script(source: LxSource): String {
        val file = scriptFile(source.sha256)
        return file.inputStream().use { it.readLimited(MAX_SOURCE_BYTES) }.toString(Charsets.UTF_8)
    }

    @Synchronized fun change(id: String, action: (LxSource) -> LxSource) {
        val old = mutableSources.value
        val next = old.map { if (it.id == id) action(it) else it }
        if (next != old) save(next)
    }

    @Synchronized fun move(id: String, delta: Int) {
        val list = mutableSources.value.toMutableList()
        val index = list.indexOfFirst { it.id == id }
        val destination = index + delta
        if (index !in list.indices || destination !in list.indices) return
        list.add(destination, list.removeAt(index))
        save(list)
    }

    @Synchronized fun delete(id: String) {
        val current = mutableSources.value
        val source = current.firstOrNull { it.id == id } ?: return
        val next = current.filterNot { it.id == id }
        save(next)
        cleanScript(source.sha256, next)
    }

    private fun scriptFile(hash: String): File {
        require(hash.matches(Regex("[a-f0-9]{64}")))
        return File(folder, "$hash.js")
    }

    private fun cleanScript(hash: String, installed: List<LxSource>) {
        if (installed.none { it.sha256 == hash }) scriptFile(hash).delete()
    }

    private fun readIndex(): List<LxSource> {
        val bytes = runCatching { readFile(index) }.getOrElse {
            storageError = "Cannot read installed source metadata"
            return emptyList()
        } ?: return emptyList()
        return runCatching {
            require(bytes.size <= 524_288) { "Source metadata is too large" }
            val rows = JSONArray(bytes.toString(Charsets.UTF_8))
            (0 until rows.length()).map { LxSource.fromJson(rows.getJSONObject(it)) }
        }.getOrElse {
            storageError = "Cannot read installed source metadata"
            emptyList()
        }
    }

    private fun save(next: List<LxSource>) {
        storageError?.let { throw IOException(it) }
        val data = JSONArray(next.map(LxSource::toJson)).toString().toByteArray(Charsets.UTF_8)
        writeFile(index, data)
        mutableSources.value = next
    }
}

private fun readAtomicFile(file: File): ByteArray? {
    val atomic = AtomicFile(file)
    if (!atomic.baseFile.isFile) return null
    return atomic.openRead().use { it.readLimited(524_288) }
}

private fun writeAtomicFile(file: File, bytes: ByteArray) {
    val atomic = AtomicFile(file)
    val stream = atomic.startWrite()
    try {
        stream.write(bytes)
        atomic.finishWrite(stream)
    } catch (failure: IOException) {
        atomic.failWrite(stream)
        throw failure
    }
}
