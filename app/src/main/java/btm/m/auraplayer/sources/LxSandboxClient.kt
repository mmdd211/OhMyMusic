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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class LxResult(val capabilities: LxCapabilities, val url: String?, val updateNote: String?)

internal data class LxRuntimeKey(
    val sourceId: String,
    val sha256: String,
    val permission: SourceNetworkPermission,
    val independentPlayback: Boolean = false,
)

internal class LxSandboxClient(
    private val context: Context,
    private val network: SourceNetwork,
) {
    private val pool = linkedMapOf<LxRuntimeKey, Session>()
    private val changed = MutableStateFlow(0L)
    private val lifetime = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun evaluate(
        script: () -> String,
        metadata: LxMetadata,
        permission: SourceNetworkPermission,
        request: JSONObject? = null,
        attempt: RouteAttempt? = null,
        key: LxRuntimeKey? = null,
        isCurrent: () -> Boolean = { true },
    ): LxResult = withTimeout(LX_RESOLVE_TIMEOUT_MS) {
        val session = acquire(key ?: LxRuntimeKey(UUID.randomUUID().toString(), "", permission), attempt?.session)
        try {
            session.evaluate(script, metadata, request, attempt, isCurrent)
        } catch (cancelled: CancellationException) {
            session.close()
            throw cancelled
        } finally {
            synchronized(pool) {
                if (pool[session.key] === session) {
                    if (key == null || session.closed) retire(session)
                    else {
                        // Keep insertion order as least recently used among idle sessions.
                        pool.remove(key)
                        pool[key] = session
                        session.busy = false
                        session.playbackId = null
                        session.idleJob = lifetime.launch {
                            delay(60_000)
                            synchronized(pool) {
                                if (!session.busy && pool[key] === session) {
                                    retire(session)
                                    changed.value++
                                }
                            }
                        }
                    }
                    changed.value++
                }
            }
        }
    }

    fun invalidate(sourceId: String, keep: LxRuntimeKey?) = invalidateWhere {
        it.key.sourceId == sourceId && it.key != keep
    }

    fun cancelPlayback(id: Long) = invalidateWhere { it.playbackId == id }

    fun cancelAll() = invalidateWhere { true }

    private fun invalidateWhere(predicate: (Session) -> Boolean) {
        synchronized(pool) {
            val expired = pool.values.filter(predicate)
            expired.forEach(::retire)
            if (expired.isNotEmpty()) changed.value++
        }
    }

    private fun retire(session: Session) {
        pool.remove(session.key)
        session.idleJob?.cancel()
        session.close()
    }

    private suspend fun acquire(key: LxRuntimeKey, playbackId: Long?): Session {
        while (true) {
            val observed = changed.value
            synchronized(pool) {
                val existing = pool[key]
                if (existing != null) {
                    if (!existing.busy && !existing.closed) {
                        existing.idleJob?.cancel()
                        existing.busy = true
                        existing.playbackId = playbackId
                        return existing
                    }
                } else {
                    if (pool.size >= 2) pool.values.firstOrNull { !it.busy }?.let(::retire)
                    if (pool.size < 2) return Session(key).also {
                        it.playbackId = playbackId
                        pool[key] = it
                    }
                }
            }
            changed.first { it != observed }
        }
    }

    private class Operation(
        val id: String,
        val scope: CoroutineScope,
        val attempt: RouteAttempt?,
        val isCurrent: () -> Boolean,
    ) {
        val result = CompletableDeferred<JSONObject>()
        val calls = ConcurrentHashMap<String, Job>()
    }

    private inner class Session(val key: LxRuntimeKey) {
        var busy = true
        var idleJob: Job? = null
        @Volatile var closed = false
            private set
        @Volatile private var operation: Operation? = null
        var playbackId: Long? = null
        private var initialized = false
        private var sequence = 0L
        private var bound = false
        @Volatile private var connected: Messenger? = null
        private val ready = CompletableDeferred<Messenger>()
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                synchronized(this@Session) {
                    if (!closed) {
                        connected = Messenger(service)
                        connected?.let(ready::complete)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = disconnected()
            override fun onBindingDied(name: ComponentName) = disconnected()
            override fun onNullBinding(name: ComponentName) = disconnected()
        }
        private val response = Messenger(Handler(Looper.getMainLooper(), ::receive))

        private fun disconnected() {
            operation?.attempt?.record(RouteStage.JS_EXCEPTION, reason = RouteReason.SANDBOX_DISCONNECTED)
            close()
            synchronized(pool) {
                // A disconnect can arrive while the instance is idle.
                if (pool[key] === this) {
                    retire(this)
                    changed.value++
                }
            }
        }

        suspend fun evaluate(
            script: () -> String,
            metadata: LxMetadata,
            request: JSONObject?,
            attempt: RouteAttempt?,
            isCurrent: () -> Boolean,
        ): LxResult = coroutineScope {
            val call = Operation((++sequence).toString(), this, attempt, isCurrent)
            synchronized(this@Session) {
                checkCurrent(call)
                operation = call
            }
            try {
                val peer = peer()
                checkCurrent(call)
                if (initialized) peer.sendFrame(LxIpc.RESOLVE, operation = call.id, payload = request?.toString().orEmpty())
                else sendScript(peer, response, call.id, script(), metadata, request)
                val result = call.result.await()
                checkCurrent(call)
                initialized = result.optBoolean("initialized")
                if (result.optBoolean("retire")) close()
                if (result.optBoolean(LxIpc.TIMED_OUT)) throw InterruptedIOException("Source execution timed out")
                result.optString("error").takeIf(String::isNotBlank)?.let { error ->
                    if (error.contains("Source did not return an HTTP or HTTPS playback URL")) {
                        throw SourcePolicyException(RouteReason.INVALID_URL, "Source did not return an HTTP or HTTPS playback URL")
                    }
                    throw IOException(error)
                }
                val capabilities = LxCapabilities.fromJson(result.getJSONObject("sources"))
                if (capabilities.qualities.isEmpty()) throw IOException("The script declared no supported playback platform")
                val url = result.optString("url").takeIf(String::isNotBlank)
                    ?.let { network.checkedUrl(it, key.permission).toString() }
                LxResult(capabilities, url, result.optJSONObject("update")?.optString("log")?.takeIf(String::isNotBlank))
            } catch (cancelled: CancellationException) {
                close()
                throw cancelled
            } catch (transport: android.os.RemoteException) {
                close()
                throw IOException("Source sandbox disconnected", transport)
            } finally {
                call.calls.values.forEach { it.cancel() }
                // The session still belongs to this caller until the pool releases it.
                operation = null
            }
        }

        private suspend fun peer(): Messenger {
            synchronized(this) {
                if (closed) throw IOException("Source sandbox disconnected")
                if (!bound) {
                    val intent = Intent(context, LxSandboxService::class.java)
                    val name = UUID.randomUUID().toString().replace("-", "")
                    bound = context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, name, context.mainExecutor, connection)
                    if (!bound) {
                        close()
                        throw IOException("Unable to bind the source sandbox")
                    }
                }
            }
            return ready.await()
        }

        private fun checkCurrent(call: Operation) {
            if (closed || !call.isCurrent()) throw IOException("Source is disabled or was changed")
        }

        private fun receive(message: Message): Boolean {
            val call = operation ?: return true
            if (closed || message.data.getString(LxIpc.OPERATION) != call.id) return true
            val id = message.data.getString(LxIpc.ID).orEmpty()
            val payload = message.data.getString(LxIpc.PAYLOAD).orEmpty()
            when (message.what) {
                LxIpc.RESULT -> runCatching { JSONObject(payload) }.fold(call.result::complete, call.result::completeExceptionally)
                LxIpc.CANCEL_REQUEST -> call.calls.remove(id)?.cancel()
                LxIpc.REQUEST -> if (!call.result.isCompleted && id.isNotBlank() && call.calls.size < 4) {
                    val job = call.scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) { request(call, id, payload) }
                    if (call.calls.putIfAbsent(id, job) == null) job.start() else job.cancel()
                }
            }
            return true
        }

        private suspend fun request(call: Operation, id: String, payload: String) {
            val peer = ready.await()
            try {
                checkCurrent(call)
                val packet = JSONObject(payload)
                val options = packet.optJSONObject("options") ?: JSONObject()
                val response = network.request(packet.getString("url"), options, key.permission)
                checkCurrent(call)
                val status = response.getInt("statusCode")
                call.attempt?.record(
                    if (status in 200..299) RouteStage.HTTP_RESPONSE else RouteStage.HTTP_FAILED,
                    status = status,
                    reason = RouteReason.UPSTREAM_AUTHORIZATION.takeIf { status == 401 || status == 403 },
                )
                peer.sendFrame(LxIpc.RESPONSE, id, JSONObject().put("response", response).toString(), call.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                call.attempt?.record(
                    when {
                        error is SourcePolicyException -> if (error.redirect) RouteStage.SCRIPT_REDIRECT_REJECTED else RouteStage.SCRIPT_URL_REJECTED
                        error is InterruptedIOException -> RouteStage.TIMEOUT
                        else -> RouteStage.HTTP_FAILED
                    },
                    reason = (error as? SourcePolicyException)?.reason,
                )
                runCatching {
                    if (!closed) peer.sendFrame(LxIpc.RESPONSE, id, JSONObject().put("error", sourceMessage(error)).toString(), call.id)
                }
            } finally {
                call.calls.remove(id)
            }
        }

        @Synchronized
        fun close() {
            if (closed) return
            closed = true
            val failure = IOException("Source sandbox disconnected")
            operation?.let { call ->
                call.calls.values.forEach { it.cancel() }
                runCatching { connected?.sendFrame(LxIpc.CANCEL_OPERATION, operation = call.id) }
                call.result.completeExceptionally(failure)
            }
            ready.completeExceptionally(failure)
            if (bound) {
                bound = false
                context.unbindService(connection)
            }
        }
    }

    private fun sendScript(
        peer: Messenger,
        reply: Messenger,
        operation: String,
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
                    putString(LxIpc.OPERATION, operation)
                    if (payload != null) putString(LxIpc.PAYLOAD, payload)
                }
            })
        }
    }
}
