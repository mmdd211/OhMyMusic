package btm.m.auraplayer.sources

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SharedMemory
import android.system.OsConstants
import btm.m.auraplayer.playback.RouteAttempt
import btm.m.auraplayer.playback.RouteReason
import btm.m.auraplayer.playback.RouteStage
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class LxResult(
    val capabilities: LxCapabilities,
    val url: String?,
    val updateNote: String?,
)

internal class LxSandboxClient(
    private val context: Context,
    private val network: SourceNetwork,
) {
    private val concurrency = Semaphore(2)

    suspend fun evaluate(
        script: String,
        metadata: LxMetadata,
        permission: SourceNetworkPermission,
        request: JSONObject? = null,
        attempt: RouteAttempt? = null,
    ): LxResult = withTimeout(17_000) {
        concurrency.withPermit { runScript(script, metadata, permission, request, attempt) }
    }

    private suspend fun runScript(
        script: String,
        metadata: LxMetadata,
        permission: SourceNetworkPermission,
        request: JSONObject?,
        attempt: RouteAttempt?,
    ): LxResult = coroutineScope {
        val ready = CompletableDeferred<Messenger>()
        val finished = CompletableDeferred<JSONObject>()
        val calls = ConcurrentHashMap<String, Job>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { ready.complete(Messenger(service)) }
            override fun onServiceDisconnected(name: ComponentName) = disconnected()
            override fun onBindingDied(name: ComponentName) = disconnected()
            override fun onNullBinding(name: ComponentName) = disconnected()

            private fun disconnected() {
                attempt?.record(RouteStage.JS_EXCEPTION, reason = RouteReason.SANDBOX_DISCONNECTED)
                val error = IOException("Source sandbox disconnected")
                ready.completeExceptionally(error)
                finished.completeExceptionally(error)
            }
        }
        val response = Messenger(Handler(Looper.getMainLooper()) { message ->
            val id = message.data.getString(LxIpc.ID).orEmpty()
            val payload = message.data.getString(LxIpc.PAYLOAD).orEmpty()
            when (message.what) {
                LxIpc.RESULT -> {
                    runCatching { JSONObject(payload) }.fold(finished::complete, finished::completeExceptionally)
                }
                LxIpc.CANCEL_REQUEST -> calls.remove(id)?.cancel()
                LxIpc.REQUEST -> {
                    if (!finished.isCompleted && id.isNotBlank() && calls.size < 4) {
                        val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                            val peer = ready.await()
                            try {
                                val packet = JSONObject(payload)
                                val options = packet.optJSONObject("options") ?: JSONObject()
                                val received = network.request(packet.getString("url"), options, permission)
                                val status = received.getInt("statusCode")
                                attempt?.record(
                                    if (status in 200..299) RouteStage.HTTP_RESPONSE else RouteStage.HTTP_FAILED,
                                    status = status,
                                    reason = RouteReason.UPSTREAM_AUTHORIZATION.takeIf { status == 401 || status == 403 },
                                )
                                peer.sendFrame(LxIpc.RESPONSE, id, JSONObject().put("response", received).toString())
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                attempt?.record(
                                    when {
                                        error is SourcePolicyException -> if (error.redirect) RouteStage.REDIRECT_REJECTED else RouteStage.URL_REJECTED
                                        error is InterruptedIOException -> RouteStage.TIMEOUT
                                        else -> RouteStage.HTTP_FAILED
                                    },
                                    reason = (error as? SourcePolicyException)?.reason,
                                )
                                runCatching {
                                    peer.sendFrame(LxIpc.RESPONSE, id, JSONObject().put("error", sourceMessage(error)).toString())
                                }
                            } finally {
                                calls.remove(id)
                            }
                        }
                        if (calls.putIfAbsent(id, job) == null) job.start() else job.cancel()
                    }
                }
            }
            true
        })
        val intent = Intent(context, LxSandboxService::class.java)
        val instanceName = UUID.randomUUID().toString().replace("-", "")
        val bound = context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE,
            instanceName, context.mainExecutor, connection)
        if (!bound) throw IOException("Unable to bind the source sandbox")
        try {
            val peer = ready.await()
            sendScript(peer, response, script, metadata, request)
            val result = finished.await()
            result.optString("error").takeIf(String::isNotBlank)?.let { error ->
                if (error.contains("Source did not return an HTTP or HTTPS playback URL")) {
                    throw SourcePolicyException(RouteReason.INVALID_URL, "Source did not return an HTTP or HTTPS playback URL")
                }
                throw IOException(error)
            }
            val capabilities = LxCapabilities.fromJson(result.getJSONObject("sources"))
            if (capabilities.qualities.isEmpty()) throw IOException("The script declared no supported playback platform")
            val url = result.optString("url").takeIf(String::isNotBlank)
                ?.let { network.checkedUrl(it, permission).toString() }
            LxResult(capabilities, url, result.optJSONObject("update")?.optString("log")?.takeIf(String::isNotBlank))
        } finally {
            calls.values.forEach { it.cancel() }
            context.unbindService(connection)
        }
    }

    private fun sendScript(
        peer: Messenger,
        reply: Messenger,
        script: String,
        metadata: LxMetadata,
        request: JSONObject?,
    ) {
        val bytes = script.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..MAX_SOURCE_BYTES)
        val payload = request?.toString()
        require(payload == null || payload.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES)
        SharedMemory.create("lx-script", bytes.size).use { memory ->
            val buffer = memory.mapReadWrite()
            try { buffer.put(bytes) } finally { SharedMemory.unmap(buffer) }
            check(memory.setProtect(OsConstants.PROT_READ)) { "Unable to protect the source script buffer" }
            peer.send(Message.obtain(null, LxIpc.RUN).apply {
                replyTo = reply
                data = Bundle().apply {
                    putParcelable(LxIpc.SCRIPT, memory)
                    putString(LxIpc.METADATA, metadata.toJson().toString())
                    if (payload != null) putString(LxIpc.PAYLOAD, payload)
                }
            })
        }
    }
}
